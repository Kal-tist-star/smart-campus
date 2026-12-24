package com.smartcampus.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcampus.common.ForbiddenException;
import com.smartcampus.dto.ApprovalDraft;
import com.smartcampus.dto.ApprovalSubmitRequest;
import com.smartcampus.dto.ApprovalView;
import com.smartcampus.entity.ApprovalRequest;
import com.smartcampus.entity.ApprovalStep;
import com.smartcampus.entity.LeaveRecord;
import com.smartcampus.entity.Student;
import com.smartcampus.entity.User;
import com.smartcampus.mapper.ApprovalRequestMapper;
import com.smartcampus.mapper.ApprovalStepMapper;
import com.smartcampus.mapper.LeaveRecordMapper;
import com.smartcampus.mapper.StudentMapper;
import com.smartcampus.mapper.UserMapper;
import com.smartcampus.service.approval.ApprovalHandler;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

/**
 * 审批申请：提交、通过、拒绝、撤回、查询。
 * 最后一步通过后在同一事务内调用 handler 执行退课/选课/请假记录；
 * 执行失败回滚，申请保持 PENDING，审批人看到错误。
 */
@Slf4j
@Service
public class ApprovalService {

    private final ApprovalRequestMapper requestMapper;
    private final ApprovalStepMapper stepMapper;
    private final StudentMapper studentMapper;
    private final UserMapper userMapper;
    private final LeaveRecordMapper leaveRecordMapper;
    private final ApprovalRoutingService routing;
    private final ApprovalOutbox outbox;
    private final ApprovalSnapshotService snapshotService;
    private final Map<String, ApprovalHandler> handlers;
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules()
            .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final ApprovalConfirmation confirmation;

    public ApprovalService(ApprovalRequestMapper requestMapper, ApprovalStepMapper stepMapper,
                           StudentMapper studentMapper, UserMapper userMapper,
                           LeaveRecordMapper leaveRecordMapper,
                           ApprovalRoutingService routing, ApprovalOutbox outbox,
                           ApprovalSnapshotService snapshotService,
                           List<ApprovalHandler> handlers, ApprovalConfirmation confirmation) {
        this.confirmation = confirmation;
        this.requestMapper = requestMapper;
        this.stepMapper = stepMapper;
        this.studentMapper = studentMapper;
        this.userMapper = userMapper;
        this.leaveRecordMapper = leaveRecordMapper;
        this.routing = routing;
        this.outbox = outbox;
        this.snapshotService = snapshotService;
        this.handlers = handlers.stream()
                .collect(Collectors.toMap(ApprovalHandler::type, h -> h));
    }

    /** 学生提交申请：生成申请单 + 审批步骤，通知第一审批人 */
    @Transactional(rollbackFor = Exception.class, isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public ApprovalView submit(String username, ApprovalSubmitRequest req) {
        Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, username));
        if (student == null) {
            // T-1.9 越权语义收口：已登录但身份不是学生（无发起资格）→ 403，不再 200/500
            throw new ForbiddenException("仅学生账号可发起教务申请");
        }
        if (req.getType() == null || req.getType().isBlank()) {
            throw new RuntimeException("请指定申请类型");
        }
        Long previous = confirmation.replay(student.getId(), req);
        if (previous != null) return detail(previous, username);
        ApprovalRoutingService.ResolvedDraft resolved = confirmation.confirm(username, student.getId(), req);
        if (resolved.steps().isEmpty()) {
            throw new RuntimeException("没有可用的审批链");
        }
        assertNoLeaveOverlap(student.getId(), req);
        Long duplicate = requestMapper.selectCount(new LambdaQueryWrapper<ApprovalRequest>()
                .eq(ApprovalRequest::getStudentId, student.getId())
                .eq(ApprovalRequest::getType, req.getType())
                .eq(ApprovalRequest::getStatus, "PENDING")
                .eq(ApprovalRequest::getTitle, resolved.draft().getTitle()));
        if (duplicate != null && duplicate > 0) {
            throw new RuntimeException("已有相同的待审批申请，请勿重复提交");
        }
        ApprovalRequest request = new ApprovalRequest();
        request.setRequestNo(generateRequestNo());
        request.setType(req.getType());
        request.setStudentId(student.getId());
        request.setTitle(resolved.draft().getTitle());
        request.setReason(req.getReason());
        try {
            request.setPayloadJson(objectMapper.writeValueAsString(resolved.draft().getPayload()));
        } catch (Exception e) {
            throw new RuntimeException("申请参数序列化失败：" + e.getMessage(), e);
        }
        request.setStatus("PENDING");
        request.setCurrentStep(resolved.steps().get(0).stepNo());
        request.setCurrentApproverId(resolved.steps().get(0).approverUserId());
        request.setSubmittedAt(LocalDateTime.now());
        // 演示规则：普通申请 7 天未审批自动关闭；请假必须在开始当天结束前审批，
        // 避免请假已经结束才被批准、生成一条追溯的请假记录。
        LocalDateTime expiresAt = LocalDateTime.now().plusDays(7);
        if ("LEAVE".equals(req.getType()) && req.getStartDate() != null) {
            LocalDateTime leaveDeadline = req.getStartDate().atTime(23, 59, 59);
            if (leaveDeadline.isBefore(expiresAt)) {
                expiresAt = leaveDeadline;
            }
        }
        if ("DEFER".equals(req.getType())) {
            var deadline = LocalDateTime.parse((String) resolved.draft().getPayload().get("deadline"));
            if (deadline.isBefore(expiresAt)) expiresAt = deadline;
        }
        request.setExpiresAt(expiresAt);
        requestMapper.insert(request);
        confirmation.bind(req, request.getId());

        for (int i = 0; i < resolved.steps().size(); i++) {
            ApprovalRoutingService.StepPlan plan = resolved.steps().get(i);
            ApprovalStep step = new ApprovalStep();
            step.setRequestId(request.getId());
            step.setStepNo(plan.stepNo());
            step.setApproverType(plan.approverType());
            step.setApproverId(plan.approverUserId());
            step.setStatus(i == 0 ? "PENDING" : "WAITING");
            stepMapper.insert(step);
        }

        outbox.enqueue(resolved.steps().get(0).approverUserId(),
                "APPROVAL_SUBMITTED", "新的审批申请",
                student.getName() + " 提交了「" + request.getTitle() + "」，请审批", request.getId());
        return view(request, requireUser(username));
    }

    /** 只保存短期校验信息，不生成正式申请。 */
    public ApprovalDraft preview(String username, ApprovalSubmitRequest req) {
        if (req.getType() == null || req.getType().isBlank()) {
            throw new RuntimeException("请指定申请类型");
        }
        Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, username));
        if (student != null) {
            assertNoLeaveOverlap(student.getId(), req);
        }
        if (student == null) throw new ForbiddenException("仅学生账号可发起教务申请");
        return confirmation.preview(username, student.getId(), req);
    }

    /** 审批人通过当前步骤；最后一步执行 handler */
    @Transactional(rollbackFor = Exception.class, isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public ApprovalView approve(Long id, String username, String comment) {
        confirmation.lockRequest(id);
        User user = requireUser(username);
        ApprovalRequest request = requireRequest(id);
        assertNotExpired(request);
        ApprovalStep current = currentStep(request);
        assertCurrentApprover(current, user);

        current.setStatus("APPROVED");
        current.setComment(comment);
        current.setDecidedAt(LocalDateTime.now());
        // 步骤级 CAS：两人同时点"通过"时只有一个能更新成功，另一个直接失败，
        // 避免同一笔申请被 handler 执行两次(补选/请假会重复写入)
        int stepUpdated = stepMapper.update(null, new LambdaUpdateWrapper<ApprovalStep>()
                .eq(ApprovalStep::getId, current.getId())
                .eq(ApprovalStep::getStatus, "PENDING")
                .set(ApprovalStep::getStatus, "APPROVED")
                .set(ApprovalStep::getComment, comment)
                .set(ApprovalStep::getDecidedAt, current.getDecidedAt()));
        if (stepUpdated == 0) {
            throw new RuntimeException("该申请已被处理，请刷新后查看");
        }

        ApprovalStep next = stepMapper.selectOne(new LambdaQueryWrapper<ApprovalStep>()
                .eq(ApprovalStep::getRequestId, id)
                .eq(ApprovalStep::getStepNo, request.getCurrentStep() + 1));
        if (next != null) {
            confirmation.recheck(request);
            next.setStatus("PENDING");
            stepMapper.updateById(next);
            request.setCurrentStep(next.getStepNo());
            request.setCurrentApproverId(next.getApproverId());
            requestMapper.updateById(request);
            outbox.enqueue(next.getApproverId(), "APPROVAL_SUBMITTED",
                    "新的审批申请", "有一笔「" + request.getTitle() + "」需要你审批", request.getId());
            return view(request, user);
        }

        ApprovalHandler handler = handlers.get(request.getType());
        if (handler == null) {
            throw new RuntimeException("未实现该申请类型的执行器：" + request.getType());
        }
        // ---------- 功能B：执行前快照（L1 退课/补选、L2 请假）----------
        long snapshotStart = System.currentTimeMillis();
        Map<String, Object> beforeSnapshot = snapshotService.captureBefore(request);
        // 同一事务：执行失败会回滚上面的步骤通过，申请保持 PENDING
        try {
            confirmation.recheck(request);
            handler.execute(request);
        } catch (RuntimeException e) {
            // 失败也要留痕：审计方法用 REQUIRES_NEW，主事务回滚不会带走这条记录
            Map<String, Object> failedAfter = new LinkedHashMap<>();
            failedAfter.put("outcome", "FAILED");
            failedAfter.put("error", e.getClass().getSimpleName());
            snapshotService.audit(request, beforeSnapshot, failedAfter,
                    System.currentTimeMillis() - snapshotStart, "FAILED", e.getClass().getSimpleName());
            throw e;
        }
        // ---------- 功能B：执行后快照 + 审计落库 ----------
        Map<String, Object> afterSnapshot = snapshotService.captureAfter(request);
        snapshotService.success(request, beforeSnapshot, afterSnapshot,
                System.currentTimeMillis() - snapshotStart);
        Map<String, Object> execution = parsePayload(request.getPayloadJson());
        execution.put("executedAt", LocalDateTime.now().toString());
        execution.put("effect", switch (request.getType()) {
            case "DEFER" -> "缓考已登记，后续场次以教务处安排为准";
            case "LEAVE" -> "请假已生效，已标记 " + execution.get("marked") + " 次考勤";
            case "COURSE_DROP" -> "已退课，原名额无法保证恢复";
            default -> "补选已生效";
        });
        if (beforeSnapshot.containsKey("selectedCount")) {
            execution.put("selectedBefore", beforeSnapshot.get("selectedCount"));
            execution.put("selectedAfter", afterSnapshot.get("selectedCount"));
        }
        try { request.setPayloadJson(objectMapper.writeValueAsString(execution)); }
        catch (Exception ex) { throw new IllegalStateException("生成回执失败", ex); }
        if ("COURSE_DROP".equals(request.getType())) {
            Map<String, Object> receipt = parsePayload(request.getPayloadJson());
            if (receipt.get("semester") instanceof String semester) {
                receipt.put("creditsAtApproval", routing.semesterCredits(request.getStudentId(), semester));
                try {
                    request.setPayloadJson(objectMapper.writeValueAsString(receipt));
                } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                    throw new IllegalStateException("保存退课回执失败", e);
                }
            }
        }

        request.setStatus("APPROVED");
        request.setDecidedAt(LocalDateTime.now());
        request.setDecisionComment(comment);
        request.setCurrentApproverId(null);
        // updateById 会忽略 null 字段，current_approver_id 需显式置空
        requestMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ApprovalRequest>()
                .eq(ApprovalRequest::getId, request.getId())
                .set(ApprovalRequest::getStatus, request.getStatus())
                .set(ApprovalRequest::getDecidedAt, request.getDecidedAt())
                .set(ApprovalRequest::getDecisionComment, request.getDecisionComment())
                .set(ApprovalRequest::getPayloadJson, request.getPayloadJson())
                .set(ApprovalRequest::getCurrentApproverId, null));
        notifyStudent(request, "APPROVAL_APPROVED", "申请已通过",
                "你的「" + request.getTitle() + "」已通过");
        return view(request, user);
    }

    /** 审批人拒绝当前步骤 */
    @Transactional(rollbackFor = Exception.class, isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public ApprovalView reject(Long id, String username, String comment) {
        if (comment == null || comment.isBlank()) {
            throw new RuntimeException("拒绝时必须填写审批意见");
        }
        confirmation.lockRequest(id);
        User user = requireUser(username);
        ApprovalRequest request = requireRequest(id);
        assertNotExpired(request);
        ApprovalStep current = currentStep(request);
        assertCurrentApprover(current, user);

        current.setStatus("REJECTED");
        current.setComment(comment);
        current.setDecidedAt(LocalDateTime.now());
        stepMapper.updateById(current);

        skipWaiting(id);
        request.setStatus("REJECTED");
        request.setDecidedAt(LocalDateTime.now());
        request.setDecisionComment(comment);
        request.setCurrentApproverId(null);
        requestMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ApprovalRequest>()
                .eq(ApprovalRequest::getId, request.getId())
                .set(ApprovalRequest::getStatus, request.getStatus())
                .set(ApprovalRequest::getDecidedAt, request.getDecidedAt())
                .set(ApprovalRequest::getDecisionComment, request.getDecisionComment())
                .set(ApprovalRequest::getCurrentApproverId, null));
        notifyStudent(request, "APPROVAL_REJECTED", "申请被拒绝",
                "你的「" + request.getTitle() + "」被拒绝，请查看回执");
        return view(request, user);
    }

    /** 学生撤回申请（仅 PENDING） */
    @Transactional(rollbackFor = Exception.class, isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public ApprovalView cancel(Long id, String username) {
        confirmation.lockRequest(id);
        User user = requireUser(username);
        ApprovalRequest request = requireRequest(id);
        if (!"PENDING".equals(request.getStatus())) {
            throw new RuntimeException("只有待审批的申请可以撤回");
        }
        Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, username));
        if (student == null || !student.getId().equals(request.getStudentId())) {
            // T-1.9 越权语义收口：本人才能撤回，动他人申请 → 403
            throw new ForbiddenException("无权撤回他人的申请");
        }
        Long approvedSteps = stepMapper.selectCount(new LambdaQueryWrapper<ApprovalStep>()
                .eq(ApprovalStep::getRequestId, id)
                .eq(ApprovalStep::getStatus, "APPROVED"));
        if (approvedSteps != null && approvedSteps > 0) {
            throw new RuntimeException("已有审批通过的步骤，不能直接撤回，请联系审批老师处理");
        }
        ApprovalStep current = currentStep(request);
        Long previousApprover = request.getCurrentApproverId();
        if (current != null) {
            current.setStatus("SKIPPED");
            current.setComment("学生撤回");
            current.setDecidedAt(LocalDateTime.now());
            stepMapper.updateById(current);
        }
        skipWaiting(id);
        request.setStatus("CANCELLED");
        request.setDecidedAt(LocalDateTime.now());
        request.setDecisionComment("学生撤回");
        request.setCurrentApproverId(null);
        requestMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ApprovalRequest>()
                .eq(ApprovalRequest::getId, request.getId())
                .set(ApprovalRequest::getStatus, request.getStatus())
                .set(ApprovalRequest::getDecidedAt, request.getDecidedAt())
                .set(ApprovalRequest::getDecisionComment, request.getDecisionComment())
                .set(ApprovalRequest::getCurrentApproverId, null));
        if (previousApprover != null) {
            outbox.enqueue(previousApprover, "APPROVAL_CANCELLED",
                    "申请已撤回", "学生撤回了「" + request.getTitle() + "」", request.getId());
        }
        return view(request, user);
    }

    /** 学生自己的申请 */
    public List<ApprovalView> listMine(String username, String status) {
        Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, username));
        if (student == null) {
            return List.of();
        }
        LambdaQueryWrapper<ApprovalRequest> q = new LambdaQueryWrapper<ApprovalRequest>()
                .eq(ApprovalRequest::getStudentId, student.getId())
                .orderByDesc(ApprovalRequest::getId);
        if (status != null && !status.isBlank()) {
            q.eq(ApprovalRequest::getStatus, status);
        }
        User user = requireUser(username);
        return requestMapper.selectList(q).stream().map(r -> view(r, user)).toList();
    }

    /** 当前审批人的待审批 */
    public List<ApprovalView> pending(String username) {
        User user = requireUser(username);
        return requestMapper.selectList(new LambdaQueryWrapper<ApprovalRequest>()
                        .eq(ApprovalRequest::getCurrentApproverId, user.getId())
                        .eq(ApprovalRequest::getStatus, "PENDING")
                        .orderByDesc(ApprovalRequest::getId))
                .stream().map(r -> view(r, user)).toList();
    }

    /** 当前审批人的已处理 */
    public List<ApprovalView> history(String username) {
        User user = requireUser(username);
        List<ApprovalStep> steps = stepMapper.selectList(new LambdaQueryWrapper<ApprovalStep>()
                .eq(ApprovalStep::getApproverId, user.getId())
                .in(ApprovalStep::getStatus, List.of("APPROVED", "REJECTED"))
                .orderByDesc(ApprovalStep::getId));
        List<Long> ids = steps.stream().map(ApprovalStep::getRequestId).distinct().toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        return requestMapper.selectBatchIds(ids).stream()
                .sorted((a, b) -> Long.compare(b.getId(), a.getId()))
                .map(r -> view(r, user)).toList();
    }

    /** 管理员查看全部 */
    public List<ApprovalView> all(String username) {
        User user = requireUser(username);
        return requestMapper.selectList(new LambdaQueryWrapper<ApprovalRequest>()
                        .orderByDesc(ApprovalRequest::getId))
                .stream().map(r -> view(r, user)).toList();
    }

    /** 详情：学生本人/任一审批人/ADMIN */
    public ApprovalView detail(Long id, String username) {
        User user = requireUser(username);
        ApprovalRequest request = requireRequest(id);
        boolean admin = "ADMIN".equals(user.getRole());
        Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, username));
        boolean owner = student != null && student.getId().equals(request.getStudentId());
        boolean approver = stepMapper.selectCount(new LambdaQueryWrapper<ApprovalStep>()
                .eq(ApprovalStep::getRequestId, id)
                .eq(ApprovalStep::getApproverId, user.getId())) > 0;
        if (!admin && !owner && !approver) {
            // T-1.9 越权语义收口：仅本人/审批人/ADMIN 可看 → 403
            throw new ForbiddenException("无权查看该申请");
        }
        return view(request, user);
    }

    /** 按申请编号查详情（助手工具用） */
    public ApprovalView detailByNo(String requestNo, String username) {
        if (requestNo == null || requestNo.isBlank()) {
            throw new RuntimeException("请提供申请编号");
        }
        ApprovalRequest request = requestMapper.selectOne(new LambdaQueryWrapper<ApprovalRequest>()
                .eq(ApprovalRequest::getRequestNo, requestNo));
        if (request == null) {
            throw new RuntimeException("申请不存在：" + requestNo);
        }
        return detail(request.getId(), username);
    }

    /** 每小时扫描一次：超过 expiresAt 的待审批申请自动关闭并通知双方 */
    @Scheduled(fixedDelay = 600_000)
    @Transactional(rollbackFor = Exception.class)
    public void expirePending() {
        LocalDateTime now = LocalDateTime.now();
        List<ApprovalRequest> expired = requestMapper.selectList(new LambdaQueryWrapper<ApprovalRequest>()
                .eq(ApprovalRequest::getStatus, "PENDING")
                .isNotNull(ApprovalRequest::getExpiresAt)
                .lt(ApprovalRequest::getExpiresAt, now).last("FOR UPDATE"));
        for (ApprovalRequest request : expired) {
            Long approver = request.getCurrentApproverId();
            // 当前步骤和后续未激活步骤一起关闭，避免留下永久 WAITING 的步骤
            stepMapper.update(null, new LambdaUpdateWrapper<ApprovalStep>()
                    .eq(ApprovalStep::getRequestId, request.getId())
                    .in(ApprovalStep::getStatus, List.of("PENDING", "WAITING"))
                    .set(ApprovalStep::getStatus, "SKIPPED")
                    .set(ApprovalStep::getComment, "审批超时自动关闭")
                    .set(ApprovalStep::getDecidedAt, now));
            request.setStatus("EXPIRED");
            request.setDecidedAt(now);
            request.setDecisionComment("审批超时自动关闭");
            request.setCurrentApproverId(null);
            requestMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ApprovalRequest>()
                    .eq(ApprovalRequest::getId, request.getId())
                    .set(ApprovalRequest::getStatus, "EXPIRED")
                    .set(ApprovalRequest::getDecidedAt, now)
                    .set(ApprovalRequest::getDecisionComment, "审批超时自动关闭")
                    .set(ApprovalRequest::getCurrentApproverId, null));
            notifyStudent(request, "APPROVAL_EXPIRED", "申请已过期",
                    "你的「" + request.getTitle() + "」已超过审批期限，已自动关闭；如仍需办理请重新提交。");
            if (approver != null) {
                outbox.enqueue(approver, "APPROVAL_EXPIRED", "申请已过期",
                        "「" + request.getTitle() + "」已超过审批期限，已自动关闭。", request.getId());
            }
        }
    }

    // ---------- 内部 ----------

    private void skipWaiting(Long id) {
        stepMapper.update(null, new LambdaUpdateWrapper<ApprovalStep>()
                .eq(ApprovalStep::getRequestId, id)
                .eq(ApprovalStep::getStatus, "WAITING")
                .set(ApprovalStep::getStatus, "SKIPPED"));
    }

    private void assertNotExpired(ApprovalRequest request) {
        if (request.getExpiresAt() != null && LocalDateTime.now().isAfter(request.getExpiresAt())) {
            throw new RuntimeException("申请已过期，不能继续审批，请让学生重新提交");
        }
    }

    /** 请假不允许与已批准记录或待审批申请重叠 */
    private void assertNoLeaveOverlap(Long studentId, ApprovalSubmitRequest req) {
        if (!"LEAVE".equals(req.getType()) || req.getStartDate() == null || req.getEndDate() == null) {
            return;
        }
        Long approved = leaveRecordMapper.selectCount(new LambdaQueryWrapper<LeaveRecord>()
                .eq(LeaveRecord::getStudentId, studentId)
                .le(LeaveRecord::getStartDate, req.getEndDate())
                .ge(LeaveRecord::getEndDate, req.getStartDate()));
        if (approved != null && approved > 0) {
            throw new RuntimeException("与已批准的请假时间重叠，请调整日期");
        }
        List<ApprovalRequest> pending = requestMapper.selectList(new LambdaQueryWrapper<ApprovalRequest>()
                .eq(ApprovalRequest::getStudentId, studentId)
                .eq(ApprovalRequest::getType, "LEAVE")
                .eq(ApprovalRequest::getStatus, "PENDING"));
        for (ApprovalRequest p : pending) {
            Map<String, Object> payload = parsePayload(p.getPayloadJson());
            LocalDate start = parseDate(payload.get("startDate"));
            LocalDate end = parseDate(payload.get("endDate"));
            if (start != null && end != null
                    && !end.isBefore(req.getStartDate()) && !start.isAfter(req.getEndDate())) {
                throw new RuntimeException("与待审批的请假「" + p.getTitle() + "」时间重叠");
            }
        }
    }

    private LocalDate parseDate(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value.toString());
        } catch (Exception e) {
            return null;
        }
    }

    private ApprovalRequest requireRequest(Long id) {
        ApprovalRequest request = requestMapper.selectById(id);
        if (request == null) {
            throw new RuntimeException("申请不存在");
        }
        return request;
    }

    private User requireUser(String username) {
        User user = userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getUsername, username));
        if (user == null) {
            throw new RuntimeException("用户不存在");
        }
        return user;
    }

    private ApprovalStep currentStep(ApprovalRequest request) {
        if (!"PENDING".equals(request.getStatus())) {
            throw new RuntimeException("申请状态不是待审批");
        }
        ApprovalStep step = stepMapper.selectOne(new LambdaQueryWrapper<ApprovalStep>()
                .eq(ApprovalStep::getRequestId, request.getId())
                .eq(ApprovalStep::getStepNo, request.getCurrentStep())
                .eq(ApprovalStep::getStatus, "PENDING"));
        if (step == null) {
            throw new RuntimeException("当前审批步骤不存在");
        }
        return step;
    }

    private void assertCurrentApprover(ApprovalStep step, User user) {
        if (step.getApproverId() == null || !step.getApproverId().equals(user.getId())) {
            // T-1.9 越权语义收口：只有当前审批人能批，其余（含学生）→ 403，不再 200/500
            throw new ForbiddenException("无权审批该申请");
        }
    }

    private void notifyStudent(ApprovalRequest request, String type, String title, String content) {
        Student student = studentMapper.selectById(request.getStudentId());
        if (student == null) {
            return;
        }
        User user = userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getUsername, student.getStudentNo()));
        if (user != null) {
            outbox.enqueue(user.getId(), type, title, content, request.getId());
        }
    }

    private ApprovalView view(ApprovalRequest request, User currentUser) {
        Student student = studentMapper.selectById(request.getStudentId());
        List<ApprovalStep> steps = stepMapper.selectList(new LambdaQueryWrapper<ApprovalStep>()
                .eq(ApprovalStep::getRequestId, request.getId())
                .orderByAsc(ApprovalStep::getStepNo));
        ApprovalView v = new ApprovalView();
        v.setId(request.getId());
        v.setRequestNo(request.getRequestNo());
        v.setType(request.getType());
        v.setTypeLabel(typeLabel(request.getType()));
        v.setStudentName(student == null ? "" : student.getName());
        v.setStudentNo(student == null ? "" : student.getStudentNo());
        v.setTitle(request.getTitle());
        v.setReason(request.getReason());
        Map<String, Object> visible = new LinkedHashMap<>(parsePayload(request.getPayloadJson()));
        visible.remove("previewId");
        if ("PENDING".equals(request.getStatus()) && confirmation.failed(request.getId()))
            visible.put("executionIssue", "上次执行校验或写入失败，尚未生效。请联系审批人核查最新安排后重试或驳回重办。");
        v.setPayload(visible);
        v.setStatus(request.getStatus());
        v.setStatusLabel(statusLabel(request.getStatus()));
        v.setCurrentStep(request.getCurrentStep());
        v.setSubmittedAt(request.getSubmittedAt());
        v.setDecidedAt(request.getDecidedAt());
        v.setDecisionComment(request.getDecisionComment());

        List<ApprovalView.StepView> stepViews = new ArrayList<>();
        String currentApproverName = null;
        boolean canApprove = false;
        boolean hasApproved = steps.stream().anyMatch(s -> "APPROVED".equals(s.getStatus()));
        for (ApprovalStep step : steps) {
            ApprovalView.StepView sv = new ApprovalView.StepView();
            sv.setStepNo(step.getStepNo());
            sv.setApproverType(step.getApproverType());
            sv.setRoleLabel(roleLabel(step.getApproverType()));
            sv.setApproverId(step.getApproverId());
            User approver = step.getApproverId() == null ? null : userMapper.selectById(step.getApproverId());
            sv.setApproverName(approver == null ? "" : approver.getRealName());
            sv.setStatus(step.getStatus());
            sv.setComment(step.getComment());
            sv.setDecidedAt(step.getDecidedAt());
            stepViews.add(sv);
            if ("PENDING".equals(step.getStatus())) {
                currentApproverName = sv.getApproverName();
                if (step.getApproverId() != null && step.getApproverId().equals(currentUser.getId())
                        && "PENDING".equals(request.getStatus())) {
                    canApprove = true;
                }
            }
        }
        v.setSteps(stepViews);
        v.setCurrentApproverName(currentApproverName);
        v.setCanApprove(canApprove);

        Student currentStudent = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, currentUser.getUsername()));
        v.setCanCancel("PENDING".equals(request.getStatus()) && !hasApproved
                && currentStudent != null && currentStudent.getId().equals(request.getStudentId()));
        return v;
    }

    private Map<String, Object> parsePayload(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (Exception e) {
            log.warn("审批 payload 解析失败: {}", e.getMessage());
            return Map.of();
        }
    }

    private String generateRequestNo() {
        for (int i = 0; i < 5; i++) {
            String no = "AP" + LocalDateTime.now()
                    .format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
                    + String.format("%03d", ThreadLocalRandom.current().nextInt(1000));
            Long count = requestMapper.selectCount(new LambdaQueryWrapper<ApprovalRequest>()
                    .eq(ApprovalRequest::getRequestNo, no));
            if (count == null || count == 0) {
                return no;
            }
        }
        throw new RuntimeException("生成申请编号失败，请重试");
    }

    private String typeLabel(String type) {
        return switch (type) {
            case "COURSE_DROP" -> "退课";
            case "COURSE_ADD" -> "补选";
            case "LEAVE" -> "请假";
            case "DEFER" -> "缓考";
            default -> type;
        };
    }

    private String statusLabel(String status) {
        return switch (status) {
            case "PENDING" -> "待审批";
            case "APPROVED" -> "已通过";
            case "REJECTED" -> "已拒绝";
            case "CANCELLED" -> "已撤回";
            case "EXPIRED" -> "已过期";
            case "FAILED" -> "执行失败";
            default -> status;
        };
    }

    private String roleLabel(String approverType) {
        return switch (approverType) {
            case "COURSE_TEACHER" -> "任课教师";
            case "CLASS_COUNSELOR" -> "辅导员";
            case "ADMIN" -> "教务处";
            case "COURSE_COLLEGE" -> "课程所在学院";
            default -> approverType;
        };
    }
}
