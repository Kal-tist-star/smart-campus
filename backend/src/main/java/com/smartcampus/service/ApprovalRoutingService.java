package com.smartcampus.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartcampus.common.ForbiddenException;
import com.smartcampus.dto.ApprovalDraft;
import com.smartcampus.dto.ApproverInfo;
import com.smartcampus.entity.ApprovalRule;
import com.smartcampus.entity.Clazz;
import com.smartcampus.entity.Course;
import com.smartcampus.entity.Selection;
import com.smartcampus.entity.Student;
import com.smartcampus.entity.Teacher;
import com.smartcampus.config.CurrentSemester;
import com.smartcampus.entity.User;
import com.smartcampus.mapper.ApprovalRuleMapper;
import com.smartcampus.mapper.ClazzMapper;
import com.smartcampus.mapper.CourseMapper;
import com.smartcampus.mapper.SelectionMapper;
import com.smartcampus.mapper.StudentMapper;
import com.smartcampus.mapper.TeacherMapper;
import com.smartcampus.mapper.UserMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 审批规则匹配与审批人解析。
 *
 * 规则表只存“链”（type + condition_code + step_no + approver_type），
 * 条件由本类判定；审批人按业务关系解析：
 * - 退课/补选 -> course.teacher_id -> teacher.teacher_no -> sys_user
 * - 请假     -> student.class_id -> clazz.counselor_id -> teacher -> sys_user
 * - 解析失败统一回退 admin（教务处）。
 */
@Service
public class ApprovalRoutingService {

    private final ApprovalRuleMapper ruleMapper;
    private final StudentMapper studentMapper;
    private final ClazzMapper clazzMapper;
    private final TeacherMapper teacherMapper;
    private final UserMapper userMapper;
    private final CourseMapper courseMapper;
    private final SelectionMapper selectionMapper;
    private final CurrentSemester currentSemester;

    @Value("${approval.drop-window.start:}")
    private String dropStart;

    @Value("${approval.drop-window.end:}")
    private String dropEnd;

    @Autowired
    public ApprovalRoutingService(ApprovalRuleMapper ruleMapper, StudentMapper studentMapper,
                                  ClazzMapper clazzMapper, TeacherMapper teacherMapper,
                                  UserMapper userMapper, CourseMapper courseMapper,
                                  SelectionMapper selectionMapper, CurrentSemester currentSemester) {
        this.ruleMapper = ruleMapper;
        this.studentMapper = studentMapper;
        this.clazzMapper = clazzMapper;
        this.teacherMapper = teacherMapper;
        this.userMapper = userMapper;
        this.courseMapper = courseMapper;
        this.selectionMapper = selectionMapper;
        this.currentSemester = currentSemester;
    }

    /** 仅供单元测试构造；生产用上面的 @Autowired 构造器 */
    ApprovalRoutingService() {
        this.ruleMapper = null;
        this.studentMapper = null;
        this.clazzMapper = null;
        this.teacherMapper = null;
        this.userMapper = null;
        this.courseMapper = null;
        this.selectionMapper = null;
        this.currentSemester = null;
    }

    public record Ctx(Long studentId, Long courseId, Long classId, Double credit,
                      LocalDate startDate, LocalDate endDate, int days,
                      boolean dropWindowClosed, boolean full) {
    }

    public record StepPlan(int stepNo, String approverType, Long approverUserId,
                           String approverName, String roleLabel) {
    }

    /** 预览草稿 + 解析后的审批步骤（步骤含 userId，只给后端用，不返回前端） */
    public record ResolvedDraft(ApprovalDraft draft, List<StepPlan> steps) {
    }

    private record ResolvedApprover(Long userId, String name) {
    }

    /** 单元测试用：不查库，按种子规则返回审批链 */
    List<StepPlan> resolveForTest(String type, Ctx ctx) {
        List<String> chain = switch (type) {
            case "LEAVE" -> ctx.days() > 3
                    ? List.of("CLASS_COUNSELOR", "ADMIN")
                    : List.of("CLASS_COUNSELOR");
            case "COURSE_DROP" -> ctx.dropWindowClosed()
                    ? List.of("COURSE_TEACHER", "ADMIN")
                    : List.of("COURSE_TEACHER");
            case "COURSE_ADD" -> ctx.full()
                    ? List.of("COURSE_TEACHER", "ADMIN")
                    : List.of("COURSE_TEACHER");
            default -> List.of();
        };
        List<StepPlan> plans = new ArrayList<>();
        for (int i = 0; i < chain.size(); i++) {
            String approverType = chain.get(i);
            plans.add(new StepPlan(i + 1, approverType, null,
                    roleLabel(approverType), roleLabel(approverType)));
        }
        return plans;
    }

    /** 生产用：查 approval_rule，按 priority 找第一条条件成立的链，再解析审批人 */
    public List<StepPlan> resolveSteps(String type, Ctx ctx) {
        List<ApprovalRule> rules = ruleMapper.selectList(new LambdaQueryWrapper<ApprovalRule>()
                .eq(ApprovalRule::getType, type)
                .eq(ApprovalRule::getEnabled, 1)
                .orderByDesc(ApprovalRule::getPriority)
                .orderByAsc(ApprovalRule::getStepNo));
        if (rules.isEmpty()) {
            throw new RuntimeException("未配置审批规则：" + type);
        }
        // 按条件分组，保持 priority 顺序；同一条件的多行是一条链
        Map<String, List<ApprovalRule>> groups = new LinkedHashMap<>();
        for (ApprovalRule r : rules) {
            groups.computeIfAbsent(r.getConditionCode(), k -> new ArrayList<>()).add(r);
        }
        List<ApprovalRule> chain = null;
        for (Map.Entry<String, List<ApprovalRule>> e : groups.entrySet()) {
            if (matches(e.getKey(), ctx)) {
                chain = e.getValue();
                break;
            }
        }
        if (chain == null) {
            throw new RuntimeException("没有匹配的审批规则：" + type);
        }
        List<StepPlan> plans = new ArrayList<>();
        // 同一审批人只出现一次：例如班级未配置辅导员时，辅导员会回退到 admin，
        // 若不合并，管理员会对同一张请假单连续审批两次。
        Set<Long> seenApprovers = new HashSet<>();
        int stepNo = 0;
        for (ApprovalRule r : chain) {
            ResolvedApprover approver = resolveApprover(r.getApproverType(), ctx);
            if (approver.userId() != null && !seenApprovers.add(approver.userId())) {
                continue;
            }
            plans.add(new StepPlan(++stepNo, r.getApproverType(), approver.userId(),
                    approver.name(), roleLabel(r.getApproverType())));
        }
        return plans;
    }

    private boolean matches(String conditionCode, Ctx ctx) {
        return switch (conditionCode) {
            case "ALWAYS" -> true;
            case "DROP_WINDOW_CLOSED" -> ctx.dropWindowClosed();
            case "COURSE_FULL" -> ctx.full();
            case "LEAVE_DAYS_GT_3" -> ctx.days() > 3;
            default -> false;
        };
    }

    private ResolvedApprover resolveApprover(String approverType, Ctx ctx) {
        return switch (approverType) {
            case "COURSE_TEACHER" -> resolveCourseTeacher(ctx.courseId());
            case "CLASS_COUNSELOR" -> resolveClassCounselor(ctx.classId());
            case "ADMIN" -> resolveAdmin();
            default -> resolveAdmin();
        };
    }

    private ResolvedApprover resolveCourseTeacher(Long courseId) {
        if (courseId == null) {
            return resolveAdmin();
        }
        Course course = courseMapper.selectById(courseId);
        if (course == null || course.getTeacherId() == null) {
            return resolveAdmin();
        }
        Teacher teacher = teacherMapper.selectById(course.getTeacherId());
        if (teacher == null) {
            return resolveAdmin();
        }
        User user = userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getUsername, teacher.getTeacherNo()));
        if (user == null) {
            return resolveAdmin();
        }
        return new ResolvedApprover(user.getId(), teacher.getName());
    }

    private ResolvedApprover resolveClassCounselor(Long classId) {
        if (classId == null) {
            return resolveAdmin();
        }
        Clazz clazz = clazzMapper.selectById(classId);
        if (clazz == null || clazz.getCounselorId() == null) {
            return resolveAdmin();
        }
        Teacher teacher = teacherMapper.selectById(clazz.getCounselorId());
        if (teacher == null) {
            return resolveAdmin();
        }
        User user = userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getUsername, teacher.getTeacherNo()));
        if (user == null) {
            return resolveAdmin();
        }
        return new ResolvedApprover(user.getId(), teacher.getName());
    }

    private ResolvedApprover resolveAdmin() {
        User admin = userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getUsername, "admin"));
        if (admin == null) {
            throw new RuntimeException("系统未配置 admin 账号，无法回退教务处审批");
        }
        return new ResolvedApprover(admin.getId(), admin.getRealName());
    }

    /** 生成申请预览（不写库）。reason 必填；日期/课程按类型校验。 */
    public ApprovalDraft buildDraft(String username, String type, Map<String, Object> payload,
                                    String reason) {
        return buildResolved(username, type, payload, reason).draft();
    }

    /** 生成预览 + 审批步骤，供提交审批时使用 */
    public ResolvedDraft buildResolved(String username, String type, Map<String, Object> payload,
                                       String reason) {
        Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, username));
        if (student == null) {
            // 角色语义收口（T-1.9）：登录身份不是学生 → 403，而不是 HTTP 200 + code=500
            throw new ForbiddenException("仅学生账号可发起教务申请");
        }
        if (reason == null || reason.isBlank()) {
            throw new RuntimeException("请说明申请原因");
        }
        Long courseId = toLong(payload == null ? null : payload.get("courseId"));
        String courseName = payload == null ? null : String.valueOf(payload.getOrDefault("courseName", ""));
        Course course = null;
        if (courseId != null) {
            course = courseMapper.selectById(courseId);
        }
        if (courseId == null && courseName != null && !courseName.isBlank()) {
            List<Course> matches = courseMapper.selectList(new LambdaQueryWrapper<Course>()
                    .eq(Course::getSemester, currentSemester.value())
                    .like(Course::getName, courseName)
                    .last("LIMIT 2"));
            if (matches.size() > 1) {
                throw new IllegalArgumentException("有多门课程符合名称，请在课程页选择对应教学班");
            }
            course = matches.isEmpty() ? null : matches.get(0);
        }
        LocalDate start = parseDate(payload == null ? null : payload.get("startDate"));
        LocalDate end = parseDate(payload == null ? null : payload.get("endDate"));
        int days = 0;
        if (start != null && end != null) {
            days = (int) (end.toEpochDay() - start.toEpochDay()) + 1;
        }
        boolean full = course != null && course.getCapacity() != null
                && (course.getSelectedCount() == null ? 0 : course.getSelectedCount()) >= course.getCapacity();
        boolean dropClosed = isDropWindowClosed();
        Ctx ctx = new Ctx(student.getId(), course == null ? null : course.getId(),
                student.getClassId(), course == null ? null : course.getCredit(),
                start, end, days, dropClosed, full);

        switch (type) {
            case "COURSE_DROP" -> {
                if (course == null) {
                    throw new RuntimeException("请指定要退的课程");
                }
                if (!currentSemester.isCurrent(course.getSemester())) {
                    throw new RuntimeException("只能退当前学期（" + currentSemester.value() + "）的课程");
                }
                Selection selected = selectionMapper.selectOne(new LambdaQueryWrapper<Selection>()
                        .eq(Selection::getStudentId, student.getId())
                        .eq(Selection::getCourseId, course.getId())
                        .eq(Selection::getStatus, Selection.STATUS_ACTIVE));
                if (selected == null) {
                    throw new RuntimeException("你当前没有在修《" + course.getName() + "》(已退课的课程不能再申请退课)");
                }
                if (selected.getScore() != null) {
                    throw new RuntimeException("《" + course.getName() + "》已录入成绩，不能申请退课");
                }
            }
            case "COURSE_ADD" -> {
                if (course == null) {
                    throw new RuntimeException("请指定要补选的课程");
                }
                if (!currentSemester.isCurrent(course.getSemester())) {
                    throw new RuntimeException("只能补选当前学期（" + currentSemester.value() + "）的课程");
                }
                Long cnt = selectionMapper.selectCount(new LambdaQueryWrapper<Selection>()
                        .eq(Selection::getStudentId, student.getId())
                        .eq(Selection::getCourseId, course.getId())
                        .eq(Selection::getStatus, Selection.STATUS_ACTIVE));
                if (cnt != null && cnt > 0) {
                    throw new RuntimeException("你已经选过《" + course.getName() + "》");
                }
                if (course.getCapacity() == null) throw new IllegalArgumentException("容量待核实，暂不可补选");
                if (!full) {
                    throw new RuntimeException("《" + course.getName() + "》还有名额，请直接在课程页选课，无需补选申请");
                }
            }
            case "LEAVE" -> {
                if (start == null || end == null) {
                    throw new RuntimeException("请提供请假起止日期（yyyy-MM-dd）");
                }
                if (start.isBefore(LocalDate.now(ExamService.SCHOOL))) {
                    throw new RuntimeException("请假开始日期不能早于今天");
                }
                if (end.isBefore(start)) {
                    throw new RuntimeException("结束日期不能早于开始日期");
                }
                if (days > 30) {
                    throw new RuntimeException("单次请假不能超过 30 天（演示规则）");
                }
            }
            default -> throw new RuntimeException("不支持的申请类型：" + type);
        }

        List<StepPlan> steps = resolveSteps(type, ctx);
        ApprovalDraft draft = new ApprovalDraft();
        draft.setType(type);
        draft.setTitle(title(type, course, start, end));
        draft.setReason(reason);
        draft.setPolicy(policy(type, ctx));
        draft.setApprovers(steps.stream()
                .map(s -> new ApproverInfo(s.roleLabel(), s.approverName()))
                .toList());
        Map<String, Object> p = new LinkedHashMap<>();
        if (course != null) {
            p.put("courseId", course.getId());
            p.put("courseName", course.getName());
            p.put("semester", course.getSemester());
            p.put("scheduleTime", course.getScheduleTime());
        }
        if ("COURSE_DROP".equals(type)) {
            double before = semesterCredits(student.getId(), course.getSemester());
            double after = before - (course.getCredit() == null ? 0 : course.getCredit());
            p.put("creditsBefore", before);
            p.put("creditsExpected", after);
            draft.setImpact("审批通过后退课，本学期学分为 " + trim(after) + " 学分");
        } else if ("COURSE_ADD".equals(type)) {
            draft.setImpact("审批通过后选课；当前容量 " + (course.getSelectedCount() == null ? 0 : course.getSelectedCount())
                    + "/" + (course.getCapacity() == null ? 0 : course.getCapacity()));
        } else {
            draft.setImpact("请假 " + days + " 天；审批通过后生成请假记录");
        }
        if (start != null) {
            p.put("startDate", start.toString());
        }
        if (end != null) {
            p.put("endDate", end.toString());
        }
        if (type.equals("LEAVE")) {
            p.put("days", days);
        }
        p.put("reason", reason);
        draft.setPayload(p);
        return new ResolvedDraft(draft, steps);
    }

    private String title(String type, Course course, LocalDate start, LocalDate end) {
        return switch (type) {
            case "COURSE_DROP" -> "退课申请：" + (course == null ? "" : course.getName());
            case "COURSE_ADD" -> "补选申请：" + (course == null ? "" : course.getName());
            case "LEAVE" -> "请假申请：" + start + " 至 " + end;
            default -> "教务申请";
        };
    }

    double semesterCredits(Long studentId, String semester) {
        List<Selection> mine = selectionMapper.selectList(new LambdaQueryWrapper<Selection>()
                .eq(Selection::getStudentId, studentId)
                .eq(Selection::getStatus, Selection.STATUS_ACTIVE));
        double total = 0;
        for (Selection selection : mine) {
            Course course = courseMapper.selectById(selection.getCourseId());
            if (course != null && semester.equals(course.getSemester()) && course.getCredit() != null) {
                total += course.getCredit();
            }
        }
        return total;
    }

    private String policy(String type, Ctx ctx) {
        return switch (type) {
            case "COURSE_DROP" -> ctx.dropWindowClosed()
                    ? "选课窗口外：任课教师 → 教务处（演示规则）"
                    : "选课窗口内：任课教师审批（演示规则）";
            case "COURSE_ADD" -> ctx.full()
                    ? "课程已满：任课教师 → 教务处（演示规则）"
                    : "任课教师审批（演示规则）";
            case "LEAVE" -> ctx.days() > 3
                    ? "请假超过 3 天：辅导员 → 教务处（演示规则）"
                    : "3 天以内：辅导员审批（演示规则）";
            default -> "";
        };
    }

    private boolean isDropWindowClosed() {
        try {
            LocalDate start = parseDate(dropStart);
            LocalDate end = parseDate(dropEnd);
            if (start == null && end == null) {
                return false;
            }
            LocalDate now = LocalDate.now();
            if (start != null && now.isBefore(start)) {
                return true;
            }
            return end != null && now.isAfter(end);
        } catch (Exception e) {
            return false;
        }
    }

    private LocalDate parseDate(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof LocalDate d) {
            return d;
        }
        String s = value.toString().trim();
        if (s.isEmpty()) {
            return null;
        }
        try {
            return LocalDate.parse(s);
        } catch (Exception e) {
            return null;
        }
    }

    private Long toLong(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.parseLong(value.toString());
        } catch (Exception e) {
            return null;
        }
    }

    private String roleLabel(String approverType) {
        return switch (approverType) {
            case "COURSE_TEACHER" -> "任课教师";
            case "CLASS_COUNSELOR" -> "辅导员";
            case "ADMIN" -> "教务处";
            default -> approverType;
        };
    }

    private String trim(double d) {
        return BigDecimal.valueOf(d).setScale(2, RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString();
    }
}
