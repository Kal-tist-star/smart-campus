package com.smartcampus.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcampus.ai.RevocabilityLevel;
import com.smartcampus.ai.ToolDef;
import com.smartcampus.util.GradePoints;
import com.smartcampus.common.ForbiddenException;
import com.smartcampus.config.CurrentSemester;
import com.smartcampus.dto.ApprovalDraft;
import com.smartcampus.dto.ApprovalView;
import com.smartcampus.entity.Course;
import com.smartcampus.entity.Notice;
import com.smartcampus.entity.Selection;
import com.smartcampus.entity.Student;
import com.smartcampus.entity.User;
import com.smartcampus.mapper.NoticeMapper;
import com.smartcampus.mapper.SelectionMapper;
import com.smartcampus.mapper.StudentMapper;
import com.smartcampus.mapper.UserMapper;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Function Calling 工具注册与执行。
 *
 * v2 的写操作不再直接执行：prepare_* 工具只生成 ApprovalDraft（申请预览），
 * 用户在前端确认后调用 POST /api/approvals，审批通过后才由 handler 执行。
 */
@Slf4j
@Service
public class AiToolService {

    /** L3 拦截时返回给前端的固定文案（前端与单测按此串断言，勿随意改） */
    public static final String MANUAL_REVIEW_REQUIRED = "该操作需人工审核，AI 不可直接执行";

    @org.springframework.beans.factory.annotation.Autowired
    private LeaveAssistant leaveAssistant;
    @org.springframework.beans.factory.annotation.Autowired
    private CampusEvents events;
    @org.springframework.beans.factory.annotation.Autowired
    private CalendarService calendar;
    /** 阶段 D：毕业进度、挂科补救、通识补选。字段注入以便既有单测直接构造本类。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private AcademicProgressService progress;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private RemedyService remedy;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private GeneralElectiveService general;
    private final StudentMapper studentMapper;
    private final SelectionMapper selectionMapper;
    private final SelectionService selectionService;
    private final CourseService courseService;
    private final ApprovalRoutingService approvalRouting;
    private final ApprovalService approvalService;
    private final CourseRecommendationService recommendationService;
    private final NoticeMapper noticeMapper;
    private final UserMapper userMapper;
    private final CurrentSemester currentSemester;
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules().disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    public AiToolService(StudentMapper studentMapper, SelectionMapper selectionMapper,
                         SelectionService selectionService, CourseService courseService,
                         ApprovalRoutingService approvalRouting, ApprovalService approvalService,
                         CourseRecommendationService recommendationService,
                         NoticeMapper noticeMapper, UserMapper userMapper,
                         CurrentSemester currentSemester) {
        this.studentMapper = studentMapper;
        this.selectionMapper = selectionMapper;
        this.selectionService = selectionService;
        this.courseService = courseService;
        this.approvalRouting = approvalRouting;
        this.approvalService = approvalService;
        this.recommendationService = recommendationService;
        this.noticeMapper = noticeMapper;
        this.userMapper = userMapper;
        this.currentSemester = currentSemester;
        initRevocabilityRegistry();
    }

    // ---------- 工具定义 ----------

    /**
     * 工具注册表。每个工具显式声明 {@link RevocabilityLevel}：
     * 只读查询 L0；退课/补选/选课 L1；请假/调课 L2；改成绩/发通知等不可撤销操作 L3。
     *
     * <p>注意：prepare_* 工具本身只生成申请预览、不写库，但其代表的业务操作是写操作，
     * 因此按被代表的业务动作定级（退课/补选 L1、请假 L2）；真实的写库发生在审批通过后的
     * {@code ApprovalHandler}。L1/L2 的准入与快照由 {@link ApprovalSnapshotService} 负责，
     * L3 在本类 {@link #execute} 入口就被拦截，不进入任何写链路。
     */
    public final List<ToolDef> getTools() {
        List<ToolDef> tools = new ArrayList<>();

        // ================= L0 只读查询 =================
        tools.add(new ToolDef("get_my_scores",
                "查询当前学生本人的课程成绩明细(课程名、学分、成绩、对应绩点),可按学期或课程名过滤。只查当前登录学生自己的成绩,不接收他人身份参数。",
                RevocabilityLevel.L0,
                List.of(new ToolDef.Param("semester", "string", "学期,格式必须为 xxxx-xxxx-x(如 2026-2027-1);不确定时不要传", false),
                        new ToolDef.Param("courseName", "string", "课程名称关键词,如 高等数学、大学英语;用户问题提到课程名时填入此处", false))));
        tools.add(new ToolDef("get_my_gpa",
                "查询当前学生本人的平均绩点(GPA,按学分加权)。只查当前登录学生自己,不接收他人身份参数。",
                RevocabilityLevel.L0,
                List.of()));
        tools.add(new ToolDef("get_course_info",
                "按关键词查询课程信息(名称、学分、学期、上课时间、容量与当前已选人数),回答如某课程是否还有名额。",
                RevocabilityLevel.L0,
                List.of(new ToolDef.Param("keyword", "string", "课程名称关键词,如 高等数学;用户问题中提到课程名时应直接填入,无需向用户确认", true))));
        tools.add(new ToolDef("list_my_courses",
                "查询当前学生本人已选的全部课程(课程名、学分、上课时间、成绩状态)。只查本人数据。",
                RevocabilityLevel.L0,
                List.of()));
        tools.add(new ToolDef("recommend_courses",
                "根据时间偏好、学分偏好和课程关键词推荐可选课程。必须排除本人已选、满员、与已选课程时间冲突、超过30学分的课程，并给出推荐理由。",
                RevocabilityLevel.L0,
                List.of(new ToolDef.Param("day", "string", "星期偏好,如 周三;不确定时不要传", false),
                        new ToolDef.Param("time", "string", "时段偏好,如 下午、5-6节;不确定时不要传", false),
                        new ToolDef.Param("credits", "number", "期望学分,如 2;不确定时不要传", false),
                        new ToolDef.Param("keyword", "string", "课程名称关键词;不确定时不要传", false))));
        tools.add(new ToolDef("list_selectable_courses",
                "查询当前学期还有哪些课程可以选,排除本人已选、已满员、与已选课程时间冲突、超过30学分的课程。"
                + "学生问「还有什么可以选的课」「有哪些课可选」「可选课程」时必须调用。"
                + "结果会以课程卡片展示,并附带「去选课」按钮。",
                RevocabilityLevel.L0,
                List.of()));
        tools.add(new ToolDef("list_my_requests",
                "查询当前学生本人的审批申请列表(退课/补选/请假),可按状态过滤。回答“我的申请到哪了”时调用。",
                RevocabilityLevel.L0,
                List.of(new ToolDef.Param("status", "string", "状态:PENDING/APPROVED/REJECTED/CANCELLED;不确定时不要传", false))));
        tools.add(new ToolDef("get_request_detail",
                "按申请编号查询当前学生本人或本人参与审批的申请详情(状态、审批人、审批意见、步骤)。",
                RevocabilityLevel.L0,
                List.of(new ToolDef.Param("requestNo", "string", "申请编号,如 AP20261027120000001", true))));
        tools.add(new ToolDef("list_notices",
                "查询教务公告通知,可按关键词过滤。",
                RevocabilityLevel.L0,
                List.of(new ToolDef.Param("keyword", "string", "标题/内容关键词;不确定时不要传", false))));
        tools.add(new ToolDef("get_my_schedule",
                "查询当前学生本人或教师本人的课表(上课时间、教室、节次)。"
                + "学生问'我明天几节课''这周有没有课''周三上什么课'时调用。",
                RevocabilityLevel.L0,
                List.of(new ToolDef.Param("weekday", "integer",
                        "星期几(1=周一,2=周二,...,7=周日);用户说'明天/后天'时推算对应数字;不确定时不要传", false),
                        new ToolDef.Param("semester", "string",
                        "学期,格式 xxxx-xxxx-x;不确定时不要传", false))));

        // ================= L1 可撤销写操作（仅生成申请预览） =================
        tools.add(new ToolDef("prepare_drop_request",
                "学生提出退课、取消选课意图时调用。本工具只生成退课申请预览,不写库、不执行退课。"
                + "调用前必须先拿到退课原因；reason 为空时返回错误，由模型继续追问。",
                RevocabilityLevel.L1,
                List.of(new ToolDef.Param("courseName", "string", "要退的课程名称关键词,如 数据结构;用户提到课程名时必须填入", true),
                        new ToolDef.Param("reason", "string", "退课原因,必须来自学生原话或确认过的表述", true))));
        tools.add(new ToolDef("prepare_add_request",
                "学生提出补选/申请选课时调用。本工具只生成补选申请预览,不写库。"
                + "调用前必须先拿到补选原因；reason 为空时返回错误，由模型继续追问。",
                RevocabilityLevel.L1,
                List.of(new ToolDef.Param("courseName", "string", "要补选的课程名称关键词", true),
                        new ToolDef.Param("reason", "string", "补选原因,必须来自学生原话或确认过的表述", true))));

        // ================= L2 需流程确认的写操作 =================
        tools.add(new ToolDef("prepare_leave_request",
                "学生提出请假时调用。本工具只生成请假申请预览,不写库。"
                + "调用前必须先拿到起止日期和原因；缺少时返回错误，由模型继续追问。",
                RevocabilityLevel.L2,
                List.of(new ToolDef.Param("startDate", "string", "开始日期,格式 yyyy-MM-dd", true),
                        new ToolDef.Param("endDate", "string", "结束日期,格式 yyyy-MM-dd", true),
                        new ToolDef.Param("reason", "string", "请假原因,必须来自学生原话或确认过的表述", true))));

        tools.add(new ToolDef("get_my_events","查看本人当前校园待办",RevocabilityLevel.L0,List.of()));
        tools.add(new ToolDef("get_leave_impact", "核对本人实际课次、考试与适用制度，必须传入学生原话",
                RevocabilityLevel.L0, List.of(new ToolDef.Param("question","string","原问题",true))));
        tools.add(new ToolDef("prepare_defer_request", "预览本人缓考，需学生在表单中确认材料",
                RevocabilityLevel.L2, List.of(new ToolDef.Param("examId","integer","本人场次编号",true))));
        // ================= 阶段 D：学业核算只读工具 =================
        tools.add(new ToolDef("get_my_graduation_progress",
                "查询本人毕业进度：按培养方案核算已获、在修、待认定与剩余学分，列出必修缺口和课程先修关系。"
                + "学生问「毕业还差什么」「总学分够了为什么还有缺口」「我能不能毕业」「还差多少学分」「哪门课是先修」时调用。"
                + "结果只反映已登记事实，不判断毕业资格。",
                RevocabilityLevel.L0, List.of()));
        tools.add(new ToolDef("get_my_remedy_plan",
                "诊断本人未通过课程并给出逐门补救建议：区分补考、重修、补修，按毕业届匹配重修门数限制，"
                + "说明课程类别是否组织重修、是否有正式补考资格。学生问「挂科了怎么办」「这些课都要重修吗」「能不能补考」时调用。",
                RevocabilityLevel.L0, List.of()));
        tools.add(new ToolDef("get_my_general_elective",
                "查询本人通识选修课进度：分别显示阶段检查与在校总要求、已获与在修学分、停开课程，"
                + "并给出补选路径（线上停开补选、错过首轮补选、到教务处办理或满员审批）与可补选课程。"
                + "学生问「通识学分够了吗」「我已经修了 8 分为什么还要选课」「停开的课怎么补」时调用。",
                RevocabilityLevel.L0, List.of()));
        tools.add(new ToolDef("publish_notice", "正式发布须由授权人员操作", RevocabilityLevel.L3, List.of()));

        // ================= L3 不可撤销 / 高风险（AI 不可直接执行） =================
        tools.add(new ToolDef("update_student_score",
                "修改学生某门课程的成绩(不可撤销的高风险操作)。"
                + "AI 不直接执行改分:调用本工具一律返回「该操作需人工审核,AI 不可直接执行」,"
                + "并把成绩更正需求转交教务人工处理。",
                RevocabilityLevel.L3,
                List.of(new ToolDef.Param("studentNo", "string", "学号,如 2023001", true),
                        new ToolDef.Param("courseName", "string", "课程名称关键词,如 高等数学", true),
                        new ToolDef.Param("score", "number", "更正后的成绩(0-100)", true))));
        return tools;
    }

    /** 注册表快照：工具名 → 可撤销性级别（构造时从 {@link #getTools()} 构建一次） */
    private final Map<String, RevocabilityLevel> revocabilityRegistry = new LinkedHashMap<>();

    final void initRevocabilityRegistry() {
        revocabilityRegistry.clear();
        for (ToolDef tool : getTools()) {
            revocabilityRegistry.put(tool.getName(), tool.getRevocability());
        }
        long l3 = revocabilityRegistry.values().stream()
                .filter(level -> !level.aiExecutable()).count();
        log.info("工具可撤销性注册表初始化: 共 {} 个工具, 其中 L3(仅人工) {} 个", revocabilityRegistry.size(), l3);
    }

    /**
     * 查询某工具的可撤销性级别。未注册的工具返回 null（执行时按未知工具抛错）。
     */
    public RevocabilityLevel revocabilityOf(String toolName) {
        return toolName == null ? null : revocabilityRegistry.get(toolName);
    }

    /** 只读视图：工具名 → 级别，供审计/调试/前端展示 */
    public Map<String, RevocabilityLevel> getRevocabilityRegistry() {
        return java.util.Collections.unmodifiableMap(revocabilityRegistry);
    }

    // ---------- 工具执行 ----------

    public String execute(String toolName, String argsJson, String username) {
        // ---- 可撤销性准入拦截（功能A）：L3 在参数解析之前就拒绝，不触碰任何写接口 ----
        RevocabilityLevel level = revocabilityOf(toolName);
        if (level == null) throw new RuntimeException("未知工具: " + toolName);
        if (!level.aiExecutable()) {
            log.warn("L3 工具拦截: tool={}", toolName);
            return errorJson(MANUAL_REVIEW_REQUIRED);
        }
        JsonNode args;
        try {
            args = objectMapper.readTree(argsJson == null || argsJson.isBlank() ? "{}" : argsJson);
        } catch (Exception e) {
            throw new RuntimeException("工具参数解析失败: " + e.getMessage());
        }
        return switch (toolName) {
            case "get_my_events" -> {
                long pending=events.mine(username).stream().filter(x -> x.get("entryPath")!=null
                        && !Boolean.TRUE.equals(x.get("handled"))).count();
                yield cardJson(Map.of("cardType","campus_events","summary","本次核对有 "+pending+" 项待办，办理前请查看最新安排。"));
            }
            case "get_leave_impact" -> cardJson(leaveAssistant.card(username, args.path("question").asText("")));
            case "prepare_defer_request" -> {
                var req = new com.smartcampus.dto.ApprovalSubmitRequest();
                req.setType("DEFER");
                req.setExamId(args.path("examId").asLong());
                yield cardJson(objectMapper.convertValue(approvalService.preview(username,req),new com.fasterxml.jackson.core.type.TypeReference<Map<String,Object>>() {}));
            }
            case "get_my_graduation_progress" -> phaseDCard("graduation_progress", "毕业进度", progress == null ? null : progress.progress(username),
                    "查看毕业进度", "/academic", "progress");
            case "get_my_remedy_plan" -> phaseDCard("remedy_plan", "挂科补救", remedy == null ? null : remedy.plan(username),
                    "查看补救方案", "/academic", "remedy");
            case "get_my_general_elective" -> phaseDCard("general_elective", "通识选修", general == null ? null : general.status(username),
                    "查看通识补选", "/academic", "general");
            case "get_my_scores" -> queryMyScores(username, text(args, "semester"),
                    text(args, "courseName"));
            case "get_my_gpa" -> queryMyGpa(username);
            case "get_course_info" -> queryCourseInfo(username, text(args, "keyword"));
            case "list_my_courses" -> listMyCourses(username);
            case "recommend_courses" -> recommendCourses(username, text(args, "day"),
                    text(args, "time"), number(args, "credits"), text(args, "keyword"));
            case "list_selectable_courses" -> listSelectableCourses(username);
            case "list_my_requests" -> listMyRequests(username, text(args, "status"));
            case "get_request_detail" -> getRequestDetail(username, text(args, "requestNo"));
            case "list_notices" -> listNotices(username, text(args, "keyword"));
            case "prepare_drop_request" -> prepareDropRequest(username, text(args, "courseName"),
                    text(args, "reason"));
            case "prepare_leave_request" -> prepareLeaveRequest(username, text(args, "startDate"),
                    text(args, "endDate"), text(args, "reason"));
            case "prepare_add_request" -> prepareAddRequest(username, text(args, "courseName"),
                    text(args, "reason"));
            case "get_my_schedule" -> getMySchedule(username, number(args, "weekday"),
                    text(args, "semester"));
            // L3 双保险：即便注册表未初始化/被绕过，改分类工具也不会进入任何写链路
            case "update_student_score" -> errorJson(MANUAL_REVIEW_REQUIRED);
            default -> throw new RuntimeException("未知工具: " + toolName);
        };
    }

    private String text(JsonNode args, String field) {
        JsonNode n = args.get(field);
        return n == null || n.isNull() ? null : n.asText();
    }

    /** 阶段 D 结果卡：页面与助手共用同一份服务端计算结果，summary 供模型组织解释，数字不交给模型生成。 */
    private String phaseDCard(String cardType, String kicker, Map<String, Object> data, String label, String path, String tab) {
        if (data == null) return errorJson("该功能未启用");
        Map<String, Object> card = new LinkedHashMap<>();
        card.put("cardType", cardType);
        card.put("kicker", kicker);
        card.put("title", kicker + "核对结果");
        card.put("data", data);
        card.put("actions", List.of(action(label, path, null, "primary", null, tab)));
        card.put("summary", phaseDSummary(cardType, data));
        return cardJson(card);
    }

    @SuppressWarnings("unchecked")
    static String phaseDSummary(String cardType, Map<String, Object> data) {
        StringBuilder sb = new StringBuilder();
        if ("graduation_progress".equals(cardType)) {
            Map<String, Object> summary = (Map<String, Object>) data.get("summary");
            if (!"OK".equals(data.get("planStatus"))) {
                sb.append("未能匹配正式培养方案（").append(data.get("planStatus")).append("），只展示已有修读事实，不推断毕业资格。");
            } else {
                sb.append("已获 ").append(AcademicRules.trim(((Number) summary.get("earned")).doubleValue()))
                        .append(" 学分，在修 ").append(AcademicRules.trim(((Number) summary.get("inProgress")).doubleValue()))
                        .append(" 学分，待认定 ").append(AcademicRules.trim(((Number) summary.get("pendingRecognition")).doubleValue()))
                        .append(" 学分，剩余要求 ").append(AcademicRules.trim(((Number) summary.get("remaining")).doubleValue())).append(" 学分。");
                List<Map<String, Object>> gaps = (List<Map<String, Object>>) data.get("gaps");
                var required = gaps.stream().filter(g -> Boolean.TRUE.equals(g.get("required"))).toList();
                sb.append("需核对的指定必修 ").append(required.size()).append(" 门。");
                for (String status : List.of("MISSING", "FAILED", "UNVERIFIED", "PENDING_RECOGNITION")) {
                    var names = required.stream().filter(g -> status.equals(g.getOrDefault("status", "UNVERIFIED")))
                            .map(g -> String.valueOf(g.get("name"))).sorted().toList();
                    if (names.isEmpty()) continue;
                    String label = switch (status) {
                        case "MISSING" -> "未修";
                        case "FAILED" -> "未通过";
                        case "UNVERIFIED" -> "待核实";
                        default -> "待认定";
                    };
                    sb.append(label).append(names.size()).append("门：").append(String.join("、", names)).append("。");
                }
            }
            sb.append("毕业资格由授权人员认定。可打开课程依赖地图查看依据。");
        } else if ("remedy_plan".equals(cardType)) {
            List<Map<String, Object>> items = (List<Map<String, Object>>) data.get("items");
            Map<String, Object> rule = (Map<String, Object>) data.get("rule");
            sb.append("待处理课程 ").append(items.size()).append(" 门");
            if (rule != null) sb.append("，适用「").append(rule.get("audience")).append("」，本学期可登记重修 ")
                    .append(data.get("retakeCount")).append(" 门").append(data.get("overQuota") instanceof List<?> over && !over.isEmpty()
                            ? "，另有 " + over.size() + " 门超出上限" : "").append("；补修 ").append(data.get("makeupCount")).append(" 门另算。");
            else sb.append("，但未匹配到适用制度，门数限制待教务处核实。");
            for (Map<String, Object> item : items.stream().limit(5).toList())
                sb.append(item.get("name")).append("：").append(item.get("advice")).append("；");
            sb.append("名单或门数有疑问，请到教务处核实。");
        } else if ("general_elective".equals(cardType)) {
            Map<String, Object> n = (Map<String, Object>) data.get("numbers");
            sb.append("通识选修已获 ").append(AcademicRules.trim(((Number) n.get("earned")).doubleValue())).append(" 学分，在修 ")
                    .append(AcademicRules.trim(((Number) n.get("inProgress")).doubleValue())).append(" 学分");
            if (n.get("stageRequired") != null) sb.append("；阶段检查应修 ").append(AcademicRules.trim(((Number) n.get("stageRequired")).doubleValue()))
                    .append(" 学分，按截止学期核算尚缺 ").append(AcademicRules.trim(((Number) n.get("stageShortfall")).doubleValue())).append(" 学分");
            if (n.get("totalRequired") != null) sb.append("；在校总要求 ").append(AcademicRules.trim(((Number) n.get("totalRequired")).doubleValue()))
                    .append(" 学分，尚缺 ").append(AcademicRules.trim(((Number) n.get("totalShortfall")).doubleValue())).append(" 学分");
            sb.append("。");
            List<Map<String, Object>> routes = (List<Map<String, Object>>) data.get("routes");
            if (routes.isEmpty()) sb.append("当前没有已核实的线上补选资格。");
            else sb.append("可办理路径：").append(routes.stream().map(r -> String.valueOf(r.get("label"))).collect(java.util.stream.Collectors.joining("、"))).append("。");
            List<Map<String, Object>> recs = (List<Map<String, Object>>) data.get("recommendations");
            sb.append("当期候选课程 ").append(recs.size()).append(" 门");
            if (!recs.isEmpty()) sb.append("（").append(recs.stream().limit(3).map(r -> String.valueOf(r.get("name"))).collect(java.util.stream.Collectors.joining("、"))).append("）");
            sb.append("。补选须在适用窗口内由本人确认。");
        }
        return sb.toString();
    }

    private Map<String, Object> action(String label, String path, String focus, String type, String action, String tab) {
        Map<String, Object> m = action(label, path, focus, type, action);
        if (tab != null) {
            Map<String, Object> query = new LinkedHashMap<>();
            query.put("tab", tab);
            m.put("query", query);
        }
        return m;
    }

    private Double number(JsonNode args, String field) {
        JsonNode n = args.get(field);
        if (n == null || n.isNull()) {
            return null;
        }
        try {
            return n.asDouble();
        } catch (Exception e) {
            return null;
        }
    }

    // ---------- 查询工具 ----------

    /** 查本人成绩明细(参数化:学号→学生档案→选课记录→课程信息;含参数容错) */
    private String queryMyScores(String username, String semester, String courseName) {
        Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, username));
        if (student == null) {
            return "未找到学号 " + username + " 对应的学生档案,无法查询成绩(该功能仅限学生账号使用)";
        }
        List<Selection> records = selectionMapper.selectList(new LambdaQueryWrapper<Selection>()
                .eq(Selection::getStudentId, student.getId())
                .eq(Selection::getStatus, Selection.STATUS_ACTIVE)
                .isNotNull(Selection::getScore)
                .orderByDesc(Selection::getId));
        if (records.isEmpty()) {
            return "你目前还没有已公布的成绩记录。";
        }
        List<Course> courses = courseService.listByIds(
                records.stream().map(Selection::getCourseId).toList());
        List<Map<String, Object>> items = new ArrayList<>();
        StringBuilder summary = new StringBuilder();
        int shown = 0;
        boolean semValid = semester != null && semester.matches("\\d{4}-\\d{4}-\\d");
        boolean hasCourse = courseName != null && !courseName.isBlank();
        for (Selection s : records) {
            Course c = courses.stream().filter(x -> x.getId().equals(s.getCourseId()))
                    .findFirst().orElse(null);
            if (c == null) {
                continue;
            }
            if (semValid && !semester.equals(c.getSemester())) {
                continue;
            }
            if (hasCourse && (c.getName() == null || !c.getName().contains(courseName))) {
                continue;
            }
            double score = s.getScore().doubleValue();
            double point = GradePoints.fromScore(score);
            items.add(item(c.getName(),
                    c.getSemester() + " · " + creditText(c.getCredit()) + " 学分",
                    trim(score) + " 分",
                    score >= 60 ? "success" : "danger",
                    "绩点 " + trim(point)));
            summary.append(c.getName()).append("：").append(trim(score)).append(" 分（绩点 ")
                    .append(trim(point)).append("，").append(creditText(c.getCredit())).append(" 学分）；");
            shown++;
        }
        if (shown == 0) {
            if (semValid) {
                return "该学期(" + semester + ")暂无已公布成绩。";
            }
            if (hasCourse) {
                return "没有找到课程名包含「" + courseName + "」的已公布成绩。";
            }
            return "你目前还没有已公布的成绩记录。";
        }
        String title = semValid ? semester + " 已公布成绩"
                : hasCourse ? "「" + courseName + "」相关成绩" : "已公布成绩";
        String prefix = semValid ? "该学期已公布成绩："
                : hasCourse ? "相关课程成绩：" : "你全部已公布成绩：";
        return cardJson(pageCard("成绩", title, "共 " + shown + " 门课程", items,
                List.of(action("查看成绩单", "/scores", null, "primary")),
                prefix + summary));
    }

    /** 查本人平均绩点(与选课模块同一算法:各科绩点×学分 加权平均) */
    private String queryMyGpa(String username) {
        Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, username));
        if (student == null) {
            return "未找到学号 " + username + " 对应的学生档案(该功能仅限学生账号使用)";
        }
        return cardJson(academicCard(student, null));
    }

    Map<String, Object> academicCard(String username, AcademicQuery query) {
        return academicCard(requireStudent(username), query.resolveSemester(currentSemester.value()));
    }

    private Map<String, Object> academicCard(Student student, String semester) {
        List<Selection> rows = selectionService.list(new LambdaQueryWrapper<Selection>()
                .eq(Selection::getStudentId, student.getId())
                .and(q -> q.eq(Selection::getStatus, Selection.STATUS_ACTIVE).or().isNull(Selection::getStatus))
                .orderByAsc(Selection::getCourseId));
        Map<Long, Course> courses = new HashMap<>();
        if (!rows.isEmpty()) {
            courseService.listByIds(rows.stream().map(Selection::getCourseId).toList())
                    .forEach(c -> courses.put(c.getId(), c));
        }
        List<Map<String, Object>> items = new ArrayList<>();
        List<String> terms = new ArrayList<>();
        double selectedCredits = 0, gradedCredits = 0, pendingCredits = 0, weighted = 0;
        int graded = 0;
        for (Selection row : rows) {
            Course c = courses.get(row.getCourseId());
            if (c == null) throw new IllegalStateException("选课明细缺少课程资料，暂无法核对");
            if (semester != null && !semester.equals(c.getSemester())) continue;
            if (c.getCredit() == null) throw new IllegalStateException("课程学分待补全，暂无法核对");
            double credit = c.getCredit();
            selectedCredits += credit;
            String meta = c.getSemester() + " · " + trim(credit) + " 学分";
            if (row.getScore() == null) {
                pendingCredits += credit;
                items.add(item(c.getName(), meta, "未出分", "info", "尚未计入绩点"));
                continue;
            }
            graded++;
            gradedCredits += credit;
            double point = GradePoints.fromScore(row.getScore().doubleValue());
            weighted += credit * point;
            String term = trim(credit) + " × " + trim(point);
            terms.add(term);
            items.add(item(c.getName(), meta, trim(row.getScore().doubleValue()) + " 分", "success",
                    "学分 × 课程绩点：" + term + " = " + trim(credit * point)));
        }
        String scope = semester == null ? "全部学期" : semester;
        String formula = gradedCredits > 0
                ? "平均绩点 = (" + String.join(" + ", terms) + ") ÷ " + trim(gradedCredits) + " ≈ " + trim(weighted / gradedCredits) + "。"
                : "暂无可计入的学分，平均绩点尚无法计算。";
        String summary = "仅按有效选课记录统计，不含独立历史考核记录。本人" + scope + "共选 " + items.size() + " 门课、" + trim(selectedCredits)
                + " 学分。其中已出成绩 " + graded + " 门、" + trim(gradedCredits) + " 学分，未出成绩 "
                + (items.size() - graded) + " 门、" + trim(pendingCredits) + " 学分。" + formula;
        Map<String, Object> card = pageCard("本人学业记录", scope + " · 学分与绩点",
                "按有效选课记录汇总，未出成绩的课程仅计入已选学分。", items,
                List.of(action("查看成绩单", "/scores", null, "primary")), summary);
        card.put("detailLabel", "核对计算明细（" + items.size() + " 门）");
        return card;
    }

    /** 按关键词查课程(实时容量,like 参数化) */
    private String queryCourseInfo(String username, String keyword) {
        if (keyword == null || keyword.isBlank()) {
            throw new RuntimeException("请提供课程名称关键词");
        }
        return cardJson(buildCourseLookupCard(username, keyword));
    }

    private String listMyCourses(String username) {
        Student student = requireStudent(username);
        List<Selection> mine = selectionMapper.selectList(new LambdaQueryWrapper<Selection>()
                .eq(Selection::getStudentId, student.getId())
                .eq(Selection::getStatus, Selection.STATUS_ACTIVE));
        double total = 0;
        int shown = 0;
        List<Map<String, Object>> items = new ArrayList<>();
        StringBuilder summary = new StringBuilder();
        for (Selection s : mine) {
            Course c = courseService.getById(s.getCourseId());
            if (c == null || !currentSemester.isCurrent(c.getSemester())) {
                continue;
            }
            if (c.getCredit() != null) {
                total += c.getCredit();
            }
            String schedule = c.getScheduleTime() == null ? "未排课" : c.getScheduleTime();
            String tag = s.getScore() == null ? "未出成绩" : "成绩 " + trim(s.getScore().doubleValue());
            items.add(item(c.getName(), creditText(c.getCredit()) + " 学分 · " + schedule, tag,
                    s.getScore() == null ? "info" : "success", null));
            summary.append(c.getName()).append(s.getScore() == null ? "（本教学班未出成绩）"
                    : "（" + trim(s.getScore().doubleValue()) + " 分）").append("；");
            shown++;
        }
        if (shown == 0) {
            return cardJson(pageCard("我的课程", "本学期", "暂无选课", items, List.of(), "你本学期还没有选课。"));
        }
        return cardJson(pageCard("我的课程", "本学期已选 " + shown + " 门课程",
                "合计 " + trim(total) + " 学分", items,
                List.of(action("打开课程页", "/courses", null, "primary")),
                "本学期（" + currentSemester.value() + "）已选课程，仅列本教学班成绩，历史考核另计：" + summary + "合计 " + trim(total) + " 学分。"));
    }

    private String recommendCourses(String username, String day, String time,
                                    Double credits, String keyword) {
        List<Map<String, Object>> list = recommendationService.recommend(
                username, day, time, credits, keyword, 6);
        if (list.isEmpty()) {
            return "没有找到符合条件的课程（可能都已选、满员、时间冲突或超过学分上限）。";
        }
        List<Map<String, Object>> items = new ArrayList<>();
        StringBuilder summary = new StringBuilder();
        for (Map<String, Object> c : list) {
            int remaining = (int) c.get("capacity") - (int) c.get("selectedCount");
            items.add(item(String.valueOf(c.get("name")),
                    creditText(c.get("credit")) + " 学分 · " + c.get("scheduleTime"),
                    "余 " + remaining + " 名额",
                    remaining <= 2 ? "warning" : "success",
                    String.valueOf(c.get("reason"))));
            summary.append(c.get("name")).append("（").append(creditText(c.get("credit"))).append(" 学分，")
                    .append(c.get("scheduleTime")).append("，余 ").append(remaining)
                    .append(" 名额）；");
        }
        return cardJson(pageCard("推荐课程", "为你推荐 " + list.size() + " 门课程",
                "已排除已选、满员和与课表冲突的课程。", items,
                List.of(action("去选课", "/courses", keyword, "primary")),
                "推荐课程：" + summary));
    }

    private String listMyRequests(String username, String status) {
        List<ApprovalView> list = approvalService.listMine(username, status);
        if (list.isEmpty()) {
            return "你还没有符合条件的申请记录。";
        }
        List<Map<String, Object>> items = new ArrayList<>();
        StringBuilder summary = new StringBuilder();
        for (ApprovalView v : list) {
            String meta = "提交于 " + (v.getSubmittedAt() == null ? "-" : v.getSubmittedAt().format(DATE_FORMAT));
            if (v.getCurrentApproverName() != null && !v.getCurrentApproverName().isBlank()) {
                meta += " · 当前审批人 " + v.getCurrentApproverName();
            }
            items.add(item(v.getTypeLabel() + " · " + v.getTitle(), meta,
                    v.getStatusLabel(), statusTone(v.getStatus()), v.getDecisionComment()));
            summary.append("编号").append(v.getRequestNo()).append("，")
                    .append(v.getTypeLabel()).append("「").append(v.getTitle()).append("」，")
                    .append(v.getStatusLabel());
            if (v.getCurrentApproverName() != null && !v.getCurrentApproverName().isBlank()) {
                summary.append("，当前审批人：").append(v.getCurrentApproverName());
            }
            if (v.getDecisionComment() != null && !v.getDecisionComment().isBlank()) {
                summary.append("，意见：").append(v.getDecisionComment());
            }
            summary.append("；");
        }
        return cardJson(pageCard("审批申请", "你有 " + list.size() + " 条申请",
                "点击「查看我的申请」可查看进度、撤回或修改后重提。", items,
                List.of(action("查看我的申请", null, null, "primary", "openRequests")),
                "你的申请：" + summary));
    }

    private String getRequestDetail(String username, String requestNo) {
        ApprovalView v = approvalService.detailByNo(requestNo, username);
        StringBuilder sb = new StringBuilder();
        sb.append("申请编号：").append(v.getRequestNo()).append("；类型：").append(v.getTypeLabel())
                .append("；标题：").append(v.getTitle()).append("；状态：").append(v.getStatusLabel())
                .append("；原因：").append(v.getReason());
        if (v.getCurrentApproverName() != null) {
            sb.append("；当前审批人：").append(v.getCurrentApproverName());
        }
        if (v.getDecisionComment() != null && !v.getDecisionComment().isBlank()) {
            sb.append("；审批意见：").append(v.getDecisionComment());
        }
        sb.append("；审批步骤：");
        for (ApprovalView.StepView s : v.getSteps()) {
            sb.append(s.getStepNo()).append(".").append(s.getRoleLabel()).append(" ")
                    .append(s.getApproverName()).append(" ").append(s.getStatus());
            if (s.getComment() != null && !s.getComment().isBlank()) {
                sb.append("(").append(s.getComment()).append(")");
            }
            sb.append("；");
        }
        return sb.toString();
    }

    private String listNotices(String username, String keyword) {
        LambdaQueryWrapper<Notice> q = new LambdaQueryWrapper<Notice>()
                .orderByDesc(Notice::getId)
                .last("LIMIT 5");
        User user = userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getUsername, username));
        String role = user == null ? "STUDENT" : user.getRole();
        if (!"ADMIN".equals(role)) {
            String target = "TEACHER".equals(role) ? "TEACHER" : "STUDENT";
            q.and(w -> w.isNull(Notice::getTargetType)
                    .or().eq(Notice::getTargetType, "")
                    .or().eq(Notice::getTargetType, "ALL")
                    .or().eq(Notice::getTargetType, target));
        }
        if (keyword != null && !keyword.isBlank()) {
            q.and(w -> w.like(Notice::getTitle, keyword).or().like(Notice::getContent, keyword));
        }
        List<Notice> list = noticeMapper.selectList(q);
        if (list.isEmpty()) {
            return "暂无相关公告。";
        }
        List<Map<String, Object>> items = new ArrayList<>();
        StringBuilder summary = new StringBuilder();
        for (Notice n : list) {
            String date = n.getCreateTime() == null ? "" : n.getCreateTime().format(DATE_FORMAT);
            String target = targetLabel(n.getTargetType());
            String content = n.getContent() == null ? ""
                    : n.getContent().replaceAll("\\s+", " ").trim();
            if (content.length() > 60) {
                content = content.substring(0, 60) + "…";
            }
            items.add(item(n.getTitle(), date + (date.isBlank() ? "" : " · ") + target,
                    target, "info", content));
            summary.append("「").append(n.getTitle()).append("」（").append(date)
                    .append("，").append(target).append("）；");
        }
        String title = keyword == null || keyword.isBlank()
                ? "最新 " + list.size() + " 条公告"
                : "相关公告 " + list.size() + " 条";
        return cardJson(pageCard("公告通知", title, "点击按钮进入公告页查看完整内容。", items,
                List.of(action("查看全部公告", "/notices", null, "primary")),
                "公告：" + summary));
    }

    // ---------- 查询结果卡（聊天窗口内展示 + 跳转按钮） ----------

    private String listSelectableCourses(String username) {
        return cardJson(buildCourseOptionsCard(username, null));
    }

    /**
     * 生成“可选课程”卡：供确定性选课入口和 list_selectable_courses 工具共用。
     * 传 courseName 时只查相关课程；不传时列出当前可选的 6 门。
     */
    public Map<String, Object> buildCourseOptionsCard(String username, String courseName) {
        if (courseName != null && !courseName.isBlank()) {
            return buildCourseLookupCard(username, courseName);
        }
        requireStudent(username);
        List<Map<String, Object>> list = recommendationService.recommend(
                username, null, null, null, null, 6);
        List<Map<String, Object>> items = new ArrayList<>();
        StringBuilder summary = new StringBuilder();
        for (Map<String, Object> c : list) {
            int capacity = intValue(c.get("capacity"));
            int selected = intValue(c.get("selectedCount"));
            int remaining = Math.max(0, capacity - selected);
            String schedule = textValue(c.get("scheduleTime"), "未排课");
            items.add(item(String.valueOf(c.get("name")),
                    creditText(c.get("credit")) + " 学分 · " + schedule,
                    "余 " + remaining + " 名额",
                    remaining <= 2 ? "warning" : "success",
                    String.valueOf(c.get("reason"))));
            summary.append(c.get("name")).append("（").append(creditText(c.get("credit")))
                    .append(" 学分，余 ").append(remaining).append(" 名额）；");
        }
        if (items.isEmpty()) {
            return pageCard("可选课程", "暂时没有可选课程",
                    "可能都已选、满员，或与当前课表冲突。打开课程页可以查看本学期全部课程。",
                    items,
                    List.of(action("打开课程页", "/courses", null, "primary")),
                    "当前没有满足条件的可选课程。");
        }
        return pageCard("可选课程", "为你找到 " + items.size() + " 门可选课程",
                "已排除已选、满员和与课表冲突的课程。点击「去选课」进入完整课程页。",
                items,
                List.of(action("去选课", "/courses", null, "primary")),
                "可选课程：" + summary);
    }

    /** 按关键词查课程，展示实时容量、已选状态和跳转按钮 */
    private Map<String, Object> buildCourseLookupCard(String username, String courseName) {
        List<Course> list = courseService.list(new LambdaQueryWrapper<Course>()
                .eq(Course::getSemester, currentSemester.value())
                .like(Course::getName, courseName)
                .orderByAsc(Course::getId)
                .last("LIMIT 5"));
        Map<Long, Selection> selected = selectedCourses(username);
        List<Map<String, Object>> items = new ArrayList<>();
        StringBuilder summary = new StringBuilder();
        String firstActionLabel = "去选课";
        boolean firstItem = true;
        for (Course c : list) {
            Selection s = selected.get(c.getId());
            Integer capacity = c.getCapacity();
            int selectedCount = c.getSelectedCount() == null ? 0 : c.getSelectedCount();
            boolean full = capacity != null && selectedCount >= capacity;
            String tag;
            String tone;
            String note;
            if (s != null && s.getScore() != null) {
                tag = "已出成绩";
                tone = "info";
                note = "你已选这门课，成绩已录入，不能退课";
            } else if (s != null) {
                tag = "已选";
                tone = "success";
                note = "你已选这门课，可在课程页发起退课";
            } else if (capacity == null) {
                tag = "容量待核实";
                tone = "warning";
                note = "暂不可选，请联系教务处";
            } else if (full) {
                tag = "已满";
                tone = "warning";
                note = "已满员，可在课程页申请补选";
            } else {
                tag = "可选";
                tone = "success";
                note = "还有 " + Math.max(0, capacity - selectedCount) + " 个名额";
            }
            if (firstItem) {
                firstActionLabel = s != null && s.getScore() != null ? "查看课程"
                        : s != null ? "去课程页处理"
                        : capacity == null ? "查看课程" : full ? "去申请补选" : "去选课";
                firstItem = false;
            }
            String schedule = c.getScheduleTime() == null ? "未排课" : c.getScheduleTime();
            items.add(item(c.getName(),
                    creditText(c.getCredit()) + " 学分 · " + schedule + " · " + selectedCount + "/" + (capacity == null ? "待核实" : capacity),
                    tag, tone, note));
            summary.append("「").append(c.getName()).append("」（").append(tag)
                    .append("，").append(selectedCount).append("/").append(capacity == null ? "待核实" : capacity).append("）；");
        }
        if (list.isEmpty()) {
            return pageCard("课程查询", "没有找到课程「" + courseName + "」",
                    "可以打开课程页查看本学期全部课程。", items,
                    List.of(action("打开课程页", "/courses", null, "primary")),
                    "没有找到名称包含「" + courseName + "」的当前学期课程。");
        }
        return pageCard("课程查询", "找到 " + list.size() + " 门相关课程",
                "点击按钮进入课程页；已选课程可在那里发起退课，满员课程可申请补选。",
                items,
                List.of(action(list.size() == 1 ? firstActionLabel : "去选课",
                        "/courses", courseName, "primary")),
                "课程查询结果：" + summary);
    }

    private Map<Long, Selection> selectedCourses(String username) {
        Map<Long, Selection> result = new HashMap<>();
        Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, username));
        return student == null ? result : selectionsByCourse(student);
    }

    private Map<Long, Selection> selectionsByCourse(Student student) {
        Map<Long, Selection> result = new HashMap<>();
        for (Selection s : selectionMapper.selectList(new LambdaQueryWrapper<Selection>()
                .eq(Selection::getStudentId, student.getId())
                .eq(Selection::getStatus, Selection.STATUS_ACTIVE))) {
            result.put(s.getCourseId(), s);
        }
        return result;
    }

    private Map<String, Object> pageCard(String kicker, String title, String subtitle,
                                         List<Map<String, Object>> items,
                                         List<Map<String, Object>> actions,
                                         String summary) {
        Map<String, Object> card = new LinkedHashMap<>();
        card.put("cardType", "page_preview");
        card.put("kicker", kicker);
        card.put("title", title);
        card.put("subtitle", subtitle);
        card.put("badge", items.size() + " 项");
        card.put("items", items);
        card.put("actions", actions);
        card.put("summary", summary);
        return card;
    }

    private Map<String, Object> item(String title, String meta, String tag, String note) {
        return item(title, meta, tag, null, note);
    }

    private Map<String, Object> item(String title, String meta, String tag,
                                     String tone, String note) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("title", title == null ? "" : title);
        m.put("meta", meta == null ? "" : meta);
        if (tag != null && !tag.isBlank()) {
            m.put("tag", tag);
        }
        if (tone != null && !tone.isBlank()) {
            m.put("tone", tone);
        }
        if (note != null && !note.isBlank()) {
            m.put("note", note);
        }
        return m;
    }

    private Map<String, Object> action(String label, String path, String focus, String type) {
        return action(label, path, focus, type, null);
    }

    private Map<String, Object> action(String label, String path, String focus,
                                       String type, String action) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("label", label);
        if (path != null && !path.isBlank()) {
            m.put("path", path);
            if (focus != null && !focus.isBlank()) {
                Map<String, Object> query = new LinkedHashMap<>();
                query.put("focus", focus);
                m.put("query", query);
            }
        }
        if (type != null && !type.isBlank()) {
            m.put("type", type);
        }
        if (action != null && !action.isBlank()) {
            m.put("action", action);
        }
        return m;
    }

    private String cardJson(Map<String, Object> card) {
        try {
            return objectMapper.writeValueAsString(card);
        } catch (Exception e) {
            log.warn("查询结果卡序列化失败: {}", e.getMessage());
            return "查询结果生成失败，请稍后重试。";
        }
    }

    private String targetLabel(String targetType) {
        if (targetType == null || targetType.isBlank() || "ALL".equals(targetType)) {
            return "全校";
        }
        if ("STUDENT".equals(targetType)) {
            return "学生";
        }
        if ("TEACHER".equals(targetType)) {
            return "教师";
        }
        return targetType;
    }

    private String statusTone(String status) {
        if (status == null) {
            return "info";
        }
        return switch (status) {
            case "APPROVED" -> "success";
            case "REJECTED", "FAILED" -> "danger";
            case "PENDING" -> "warning";
            default -> "info";
        };
    }

    private int intValue(Object value) {
        if (value instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (Exception e) {
            return 0;
        }
    }

    private String textValue(Object value, String fallback) {
        return value == null ? fallback : String.valueOf(value);
    }

    private String creditText(Object credit) {
        if (credit instanceof Number n) {
            return trim(n.doubleValue());
        }
        return credit == null ? "0" : String.valueOf(credit);
    }

    // ---------- 草稿工具（不写库） ----------

    private String prepareDropRequest(String username, String courseName, String reason) {
        if (courseName == null || courseName.isBlank()) {
            return errorJson("请提供要退的课程名称");
        }
        if (reason == null || reason.isBlank()) {
            return errorJson("请先说明退课原因，再生成申请预览");
        }
        Student student = requireStudent(username);
        List<Course> candidates = selectionMapper.selectList(new LambdaQueryWrapper<Selection>()
                        .eq(Selection::getStudentId, student.getId())).stream()
                .filter(s -> s.getScore() == null
                        && !Integer.valueOf(Selection.STATUS_DROPPED).equals(s.getStatus()))
                .map(s -> courseService.getById(s.getCourseId()))
                .filter(c -> c != null && currentSemester.isCurrent(c.getSemester())
                        && c.getName() != null && c.getName().contains(courseName.trim()))
                .toList();
        return prepareCourseDraft(username, "COURSE_DROP", courseName, reason, candidates);
    }

    private String prepareLeaveRequest(String username, String startDate, String endDate, String reason) {
        if (startDate == null || startDate.isBlank() || endDate == null || endDate.isBlank()) {
            return errorJson("请提供请假起止日期（yyyy-MM-dd）");
        }
        if (reason == null || reason.isBlank()) {
            return errorJson("请先说明请假原因，再生成申请预览");
        }
        try {
            var req = new com.smartcampus.dto.ApprovalSubmitRequest();
            req.setType("LEAVE");
            req.setReason(reason);
            req.setStartDate(java.time.LocalDate.parse(startDate));
            req.setEndDate(java.time.LocalDate.parse(endDate));
            ApprovalDraft draft = approvalService.preview(username,req);
            return objectMapper.writeValueAsString(draft);
        } catch (Exception e) {
            return errorJson(e.getMessage());
        }
    }

    private String prepareAddRequest(String username, String courseName, String reason) {
        if (courseName == null || courseName.isBlank()) {
            return errorJson("请提供要补选的课程名称");
        }
        if (reason == null || reason.isBlank()) {
            return errorJson("请先说明补选原因，再生成申请预览");
        }
        Student student = requireStudent(username);
        var selected = selectionsByCourse(student);
        List<Course> sameName = courseService.list(new LambdaQueryWrapper<Course>()
                .eq(Course::getSemester, currentSemester.value())
                .like(Course::getName, courseName.trim()));
        if (sameName.isEmpty()) {
            return errorJson("本学期没有名称包含「" + courseName.trim() + "」的课程，可在课程页核对。");
        }
        // capacity 为 null = 待核实，不算满员，不进入补选候选
        List<Course> candidates = sameName.stream()
                .filter(c -> !selected.containsKey(c.getId()) && c.getCapacity() != null
                        && c.getSelectedCount() != null && c.getSelectedCount() >= c.getCapacity())
                .toList();
        if (candidates.isEmpty()) {
            return errorJson("「" + courseName.trim() + "」当前还有名额或你已选过，直接去选课页选课即可，不需要补选申请。");
        }
        return prepareCourseDraft(username, "COURSE_ADD", courseName, reason, candidates);
    }

    private String prepareCourseDraft(String username, String type, String keyword, String reason,
                                      List<Course> candidates) {
        if (candidates.isEmpty()) {
            return errorJson("本学期没有可办理此申请且名称包含「" + keyword + "」的课程，可在课程页核对。");
        }
        if (candidates.size() > 1) {
            List<Map<String, Object>> items = new ArrayList<>();
            List<Map<String, Object>> actions = new ArrayList<>();
            for (Course candidate : candidates) {
                String classLabel = "教学班 #" + candidate.getId();
                items.add(item(candidate.getName(), candidate.getSemester() + " · " + classLabel,
                        candidate.getScheduleTime(), ""));
                Map<String, Object> open = action("选择" + classLabel, "/courses", null, "primary");
                open.put("query", Map.of("focus", candidate.getName(), "courseId", candidate.getId()));
                actions.add(open);
            }
            return cardJson(pageCard("匹配课程", "请选择要办理的教学班", "核对学期和上课时间后继续。", items,
                    actions, "找到多门符合条件的课程，请学生在课程卡选择具体教学班；尚未生成申请。"));
        }
        Course hit = candidates.get(0);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("courseId", hit.getId());
        payload.put("courseName", hit.getName());
        try {
            ApprovalDraft draft = approvalRouting.buildDraft(username, type, payload, reason);
            return objectMapper.writeValueAsString(draft);
        } catch (Exception e) {
            return errorJson(e.getMessage());
        }
    }

    /** 角色语义收口（T-1.9）：登录身份不是学生 → 403，而不是 HTTP 200 + code=500 */
    private Student requireStudent(String username) {
        Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, username));
        if (student == null) {
            throw new ForbiddenException("该功能仅限学生账号使用");
        }
        return student;
    }

    private String errorJson(String message) {
        try {
            return objectMapper.writeValueAsString(Map.of("error",
                    message == null ? "操作失败" : message));
        } catch (Exception e) {
            return "{\"error\":\"操作失败\"}";
        }
    }

    /** 查课表：学生查已选课程，按星期/学期过滤 */
    private String getMySchedule(String username, Double weekdayD, String semester) {
        String sem = (semester != null && !semester.isBlank()) ? semester : currentSemester.value();
        Integer weekday = weekdayD == null ? null : weekdayD.intValue();

        Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, username));
        if (student == null) {
            return "课表查询仅支持学生账号，教师课表请前往「课表」页面查看。";
        }

        if (currentSemester.isCurrent(sem) && !calendar.terms().isEmpty()) {
            var actual=calendar.mine(username,"STUDENT").stream()
                    .filter(x -> weekday==null || x.date().getDayOfWeek().getValue()==weekday)
                    .map(x -> x.label()+" "+x.campus()+" "+x.room()).toList();
            return actual.isEmpty()?"所选范围没有固定课次":"按实际日期排列，完整安排请查课表。"+actual.stream().limit(40).toList();
        }
        List<Long> courseIds = selectionMapper.selectList(new LambdaQueryWrapper<Selection>()
                .eq(Selection::getStudentId, student.getId())
                .eq(Selection::getStatus, Selection.STATUS_ACTIVE))
                .stream().map(Selection::getCourseId).toList();
        if (courseIds.isEmpty()) return "你本学期暂无已选课程。";

        LambdaQueryWrapper<Course> w = new LambdaQueryWrapper<Course>()
                .in(Course::getId, courseIds)
                .isNotNull(Course::getWeekday)
                .eq(Course::getSemester, sem);
        if (weekday != null) w.eq(Course::getWeekday, weekday);
        w.orderByAsc(Course::getWeekday).orderByAsc(Course::getSectionStart);
        List<Course> courses = courseService.list(w);

        if (courses.isEmpty()) {
            String dayStr = weekday == null ? "本学期" : "周" + weekday;
            return dayStr + "没有课程安排。";
        }

        String[] WEEKDAYS = {"", "周一", "周二", "周三", "周四", "周五", "周六", "周日"};
        StringBuilder sb = new StringBuilder();
        for (Course c : courses) {
            sb.append(WEEKDAYS[c.getWeekday()])
              .append(" 第").append(c.getSectionStart()).append("-").append(c.getSectionEnd()).append("节")
              .append(" 《").append(c.getName()).append("》")
              .append(" 教室:").append(c.getClassroom() != null ? c.getClassroom() : "待定")
              .append("\n");
        }
        return sb.toString().trim();
    }

    /** 绩点换算,与 SelectionServiceImpl.calcGpa 保持一致 */

    private String trim(double d) {
        return BigDecimal.valueOf(d).setScale(2, RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString();
    }
}
