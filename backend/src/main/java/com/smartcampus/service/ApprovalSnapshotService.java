package com.smartcampus.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcampus.ai.RevocabilityLevel;
import com.smartcampus.entity.ApprovalRequest;
import com.smartcampus.entity.Attendance;
import com.smartcampus.entity.Course;
import com.smartcampus.entity.LeaveRecord;
import com.smartcampus.entity.Selection;
import com.smartcampus.entity.Student;
import com.smartcampus.mapper.AttendanceMapper;
import com.smartcampus.mapper.CourseMapper;
import com.smartcampus.mapper.LeaveRecordMapper;
import com.smartcampus.mapper.SelectionMapper;
import com.smartcampus.mapper.StudentMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 写操作执行前/后快照审计（功能B）。
 *
 * <p>接入点：{@code ApprovalService#approve} 在调用 {@code ApprovalHandler#execute} 之前取
 * before 快照、之后取 after 快照，然后写一行 {@code ai_chat_log}：
 * <ul>
 *   <li>username = 学号；provider = {@code system}；model = {@code approval-executor}；</li>
 *   <li>tool_used = 对应的 prepare_* 工具名；question = 申请编号 + 标题；</li>
 *   <li>before_snapshot / after_snapshot = 实体状态 JSON。</li>
 * </ul>
 *
 * <p>按 {@link RevocabilityLevel} 区分采集内容：
 * <ul>
 *   <li>L1（COURSE_DROP / COURSE_ADD）：{@code courseId, courseName, studentId, selectionStatus,
 *       courseCapacity, selectedCount, semester}；</li>
 *   <li>L2（LEAVE）：{@code leaveId, date, startDate, endDate, days, currentAttendance[]}。</li>
 * </ul>
 *
 * <p>失败审计使用 {@code REQUIRES_NEW}：业务回滚时审计行仍然保留，避免"操作失败却查不到痕迹"。
 */
@Slf4j
@Service
public class ApprovalSnapshotService {

    /** 审批类型 → 触发它的 AI 工具名（与 AiToolService 注册表保持一致的命名） */
    private static final Map<String, String> TYPE_TO_TOOL = Map.of(
            "COURSE_DROP", "prepare_drop_request",
            "COURSE_ADD", "prepare_add_request",
            "DEFER", "prepare_defer_request", "LEAVE", "prepare_leave_request");

    /** 审批类型 → 可撤销性级别 */
    private static final Map<String, RevocabilityLevel> TYPE_TO_LEVEL = Map.of(
            "COURSE_DROP", RevocabilityLevel.L1,
            "COURSE_ADD", RevocabilityLevel.L1,
            "DEFER", RevocabilityLevel.L2, "LEAVE", RevocabilityLevel.L2);

    private final org.springframework.jdbc.core.JdbcTemplate db;
    private final SelectionMapper selectionMapper;
    private final CourseMapper courseMapper;
    private final LeaveRecordMapper leaveRecordMapper;
    private final AttendanceMapper attendanceMapper;
    private final StudentMapper studentMapper;
    private final AiChatLogService aiChatLogService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ApprovalSnapshotService(SelectionMapper selectionMapper, CourseMapper courseMapper,
                                  LeaveRecordMapper leaveRecordMapper, AttendanceMapper attendanceMapper,
                                  StudentMapper studentMapper, AiChatLogService aiChatLogService, org.springframework.jdbc.core.JdbcTemplate db) {
        this.db = db;
        this.selectionMapper = selectionMapper;
        this.courseMapper = courseMapper;
        this.leaveRecordMapper = leaveRecordMapper;
        this.attendanceMapper = attendanceMapper;
        this.studentMapper = studentMapper;
        this.aiChatLogService = aiChatLogService;
    }

    // ---------------- 对外：快照采集 ----------------

    /** handler 执行前采集：反映"即将被改动"的实体当前状态 */
    public Map<String, Object> captureBefore(ApprovalRequest request) {
        return capture(request, true);
    }

    /** handler 执行后采集：同一实体的新状态（同一事务内可读到未提交修改） */
    public Map<String, Object> captureAfter(ApprovalRequest request) {
        return capture(request, false);
    }

    private Map<String, Object> capture(ApprovalRequest request, boolean before) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("type", request.getType());
        snapshot.put("level", levelOf(request.getType()).code());
        snapshot.put("requestNo", request.getRequestNo());
        snapshot.put("capturedAt", java.time.LocalDateTime.now().toString());
        try {
            switch (String.valueOf(request.getType())) {
                case "COURSE_DROP", "COURSE_ADD" -> snapshot.putAll(courseSnapshot(request, before));
                case "LEAVE" -> snapshot.putAll(leaveSnapshot(request, before));
                case "DEFER" -> {
                    snapshot.put("examId", parsePayload(request.getPayloadJson()).path("examId").asLong());
                    snapshot.put("deferred", db.queryForObject(
                            "select defer_request_id is not null from exam_candidate where exam_id=? and student_id=?",
                            Boolean.class, snapshot.get("examId"), request.getStudentId()));
                }
                default -> throw new IllegalArgumentException("未知审批类型");
            }
        } catch (Exception e) {
            // 快照采集失败不能阻断审批执行，但要在快照里留痕
            log.warn("执行快照采集失败 request={} type={}: {}", request.getRequestNo(), request.getType(), e.getMessage());
            snapshot.put("captureError", e.getClass().getSimpleName());
        }
        return snapshot;
    }

    // ---------------- 退课 / 补选（L1） ----------------

    private Map<String, Object> courseSnapshot(ApprovalRequest request, boolean before) {
        Map<String, Object> m = new LinkedHashMap<>();
        JsonNode payload = parsePayload(request.getPayloadJson());
        long courseId = payload.path("courseId").asLong(0L);
        Long studentId = request.getStudentId();

        Course course = courseId > 0 ? courseMapper.selectById(courseId) : null;
        Selection selection = selectSelection(studentId, courseId, before);

        m.put("courseId", courseId > 0 ? courseId : null);
        m.put("courseName", course != null ? course.getName() : textOrNull(payload, "courseName"));

        m.put("selectionStatus", selectionStatusText(selection));
        m.put("selectionStatusValue", selection == null ? null : selection.getStatus());
        m.put("selectionId", selection == null ? null : selection.getId());

        m.put("semester", course == null ? null : course.getSemester());
        m.put("courseCapacity", course == null ? null : course.getCapacity());
        m.put("selectedCount", course == null ? null : course.getSelectedCount());
        return m;
    }

    /**
     * before 阶段优先取 ACTIVE 记录（即即将被撤销的那条）；
     * after 阶段取最新一条（软删后 status 已变 0，仍是同一行）。
     */
    private Selection selectSelection(Long studentId, long courseId, boolean preferActive) {
        if (studentId == null || courseId <= 0) {
            return null;
        }
        LambdaQueryWrapper<Selection> q = new LambdaQueryWrapper<Selection>()
                .eq(Selection::getStudentId, studentId)
                .eq(Selection::getCourseId, courseId);
        if (preferActive) {
            q.eq(Selection::getStatus, Selection.STATUS_ACTIVE);
        }
        q.orderByDesc(Selection::getId).last("LIMIT 1");
        return selectionMapper.selectOne(q);
    }

    private String selectionStatusText(Selection selection) {
        if (selection == null) {
            return "NOT_SELECTED";
        }
        Integer status = selection.getStatus();
        if (status == null) {
            return "UNKNOWN";
        }
        return status == Selection.STATUS_ACTIVE ? "ACTIVE" : "DROPPED";
    }

    // ---------------- 请假（L2） ----------------

    private Map<String, Object> leaveSnapshot(ApprovalRequest request, boolean before) {
        Map<String, Object> m = new LinkedHashMap<>();
        JsonNode payload = parsePayload(request.getPayloadJson());
        LocalDate start = parseDate(textOrNull(payload, "startDate"));
        LocalDate end = parseDate(textOrNull(payload, "endDate"));
        long courseId = payload.path("courseId").asLong(0L);

        LeaveRecord existing = request.getId() == null ? null
                : leaveRecordMapper.selectOne(new LambdaQueryWrapper<LeaveRecord>()
                        .eq(LeaveRecord::getRequestId, request.getId())
                        .orderByDesc(LeaveRecord::getId)
                        .last("LIMIT 1"));

        m.put("leaveId", existing == null ? null : existing.getId());
        m.put("date", formatRange(start, end));
        m.put("startDate", start == null ? null : start.toString());
        m.put("endDate", end == null ? null : end.toString());
        m.put("days", existing != null ? existing.getDays()
                : (start == null || end == null ? null : (int) (end.toEpochDay() - start.toEpochDay()) + 1));
        m.put("leaveStatus", existing == null ? (before ? "NOT_CREATED" : "NOT_CREATED") : existing.getStatus());
        m.put("courseId", courseId > 0 ? courseId : null);
        m.put("currentAttendance", attendanceSnapshot(request.getStudentId(), courseId, start, end));

        return m;
    }

    /** 请假区间内该生（可限定课程）的考勤现状，逐条列出，便于判断请假会覆盖哪些记录 */
    private List<Map<String, Object>> attendanceSnapshot(Long studentId, long courseId,
                                                         LocalDate start, LocalDate end) {
        List<Map<String, Object>> rows = new ArrayList<>();
        if (studentId == null || start == null || end == null) {
            return rows;
        }
        LambdaQueryWrapper<Attendance> q = new LambdaQueryWrapper<Attendance>()
                .eq(Attendance::getStudentId, studentId)
                .between(Attendance::getAttendDate, start, end);
        if (courseId > 0) {
            q.eq(Attendance::getCourseId, courseId);
        }
        q.orderByAsc(Attendance::getAttendDate).orderByAsc(Attendance::getSection);
        for (Attendance a : attendanceMapper.selectList(q)) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("attendanceId", a.getId());
            row.put("courseId", a.getCourseId());
            row.put("date", a.getAttendDate() == null ? null : a.getAttendDate().toString());
            row.put("section", a.getSection());
            row.put("attendanceStatus", a.getStatus());

            rows.add(row);
        }
        return rows;
    }

    // ---------------- 审计落库 ----------------

    /**
     * 写一条执行审计到 ai_chat_log（before/after_snapshot）。
     *
     * @param outcome SUCCESS / FAILED
     * @param error   失败原因，成功时为 null
     */
    // 成功与业务同事务，失败才另开事务。内部直接调用不经过代理。
    @Transactional(propagation = Propagation.MANDATORY)
    public void success(ApprovalRequest request, Map<String, Object> before, Map<String, Object> after, long ms) {
        audit(request, before, after, ms, "SUCCESS", null);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void audit(ApprovalRequest request, Map<String, Object> before, Map<String, Object> after,
                      long durationMs, String outcome, String error) {
        try {
            String tool = TYPE_TO_TOOL.getOrDefault(String.valueOf(request.getType()), request.getType());
            String username = studentNoOf(request.getStudentId());

            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("outcome", outcome);
            summary.put("level", levelOf(request.getType()).code());
            summary.put("type", request.getType());
            summary.put("requestId", request.getId());
            summary.put("durationMs", durationMs);
            summary.put("handler", tool);
            if (error != null) {
                summary.put("error", error);
            }

            aiChatLogService.saveExecutionAudit(username, tool,
                    "执行审批 " + request.getRequestNo() + "：" + request.getTitle(),
                    toJson(summary), toJson(before), toJson(after), durationMs);
            log.info("执行快照已落库: request={} type={} level={} outcome={}",
                    request.getRequestNo(), request.getType(), levelOf(request.getType()).code(), outcome);
        } catch (Exception e) {
            log.warn("执行快照落库失败 request={}: {}", request.getRequestNo(), e.getMessage());
        }
    }

    public RevocabilityLevel levelOf(String approvalType) {
        return TYPE_TO_LEVEL.getOrDefault(String.valueOf(approvalType), RevocabilityLevel.L1);
    }

    public String toolOf(String approvalType) {
        return TYPE_TO_TOOL.getOrDefault(String.valueOf(approvalType), approvalType);
    }

    // ---------------- 小工具 ----------------

    private String studentNoOf(Long studentId) {
        if (studentId == null) {
            return "unknown";
        }
        Student student = studentMapper.selectById(studentId);
        return student == null || student.getStudentNo() == null
                ? "student#" + studentId : student.getStudentNo();
    }

    private JsonNode parsePayload(String payloadJson) {
        try {
            return objectMapper.readTree(payloadJson == null || payloadJson.isBlank() ? "{}" : payloadJson);
        } catch (Exception e) {
            return objectMapper.createObjectNode();
        }
    }

    private String textOrNull(JsonNode payload, String field) {
        JsonNode n = payload.get(field);
        return n == null || n.isNull() ? null : n.asText();
    }

    private LocalDate parseDate(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value.trim());
        } catch (Exception e) {
            return null;
        }
    }

    private String formatRange(LocalDate start, LocalDate end) {
        if (start == null && end == null) {
            return null;
        }
        return (start == null ? "?" : start.toString()) + "~" + (end == null ? "?" : end.toString());
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return "{\"serializeError\":\"" + e.getMessage() + "\"}";
        }
    }
}
