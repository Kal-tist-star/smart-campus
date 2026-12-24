package com.smartcampus.service;

import com.smartcampus.ai.RevocabilityLevel;
import com.smartcampus.ai.ToolDef;
import com.smartcampus.config.CurrentSemester;
import com.smartcampus.mapper.NoticeMapper;
import com.smartcampus.mapper.SelectionMapper;
import com.smartcampus.mapper.StudentMapper;
import com.smartcampus.mapper.UserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 功能A：工具注册表可撤销性分级 + L3 执行前拦截 直测。
 *
 * <p>不走 Web 层、不连库：{@link AiToolService} 的全部依赖用 Mockito mock，
 * 手工调用 {@code initRevocabilityRegistry()} 代替 Spring 的 {@code @PostConstruct}。
 * 钉死四件事：
 * <ol>
 *   <li>注册表覆盖 getTools() 里的每一个工具，且分级符合规则；</li>
 *   <li>L3 工具 execute 返回固定文案「该操作需人工审核，AI 不可直接执行」，
 *       且<b>不触碰任何 mapper/service</b>（即不调用任何写接口）；</li>
 *   <li>注册表未初始化时（模拟被绕过的直调），switch 内的 case 兜底仍拦截 L3；</li>
 *   <li>L1/L2 工具不被误拦（返回各自的参数校验提示）。</li>
 * </ol>
 */
class AiToolRevocabilityGuardTest {

    private StudentMapper studentMapper;
    private SelectionMapper selectionMapper;
    private SelectionService selectionService;
    private CourseService courseService;
    private ApprovalRoutingService approvalRouting;
    private ApprovalService approvalService;
    private CourseRecommendationService recommendationService;
    private NoticeMapper noticeMapper;
    private UserMapper userMapper;

    private AiToolService service;

    @BeforeEach
    void setUp() {
        studentMapper = mock(StudentMapper.class);
        selectionMapper = mock(SelectionMapper.class);
        selectionService = mock(SelectionService.class);
        courseService = mock(CourseService.class);
        approvalRouting = mock(ApprovalRoutingService.class);
        approvalService = mock(ApprovalService.class);
        recommendationService = mock(CourseRecommendationService.class);
        noticeMapper = mock(NoticeMapper.class);
        userMapper = mock(UserMapper.class);
        service = new AiToolService(studentMapper, selectionMapper, selectionService, courseService,
                approvalRouting, approvalService, recommendationService, noticeMapper, userMapper,
                new CurrentSemester("2026-2027-1"));
        // 手工 new 不会触发 @PostConstruct，显式初始化注册表
        service.initRevocabilityRegistry();
    }

    // ---------------- 分级规则 ----------------

    @Test
    @DisplayName("A1 注册表：每个工具都有级别；只读=L0、退课/补选=L1、请假=L2、改成绩=L3")
    void registryCoversEveryRegisteredTool() {
        Map<String, RevocabilityLevel> registry = service.getRevocabilityRegistry();
        List<ToolDef> tools = service.getTools();

        assertThat(registry).as("注册表必须与工具定义一一对应")
                .hasSize(tools.size())
                .doesNotContainKey(null);
        for (ToolDef tool : tools) {
            assertThat(tool.getRevocability()).as(tool.getName() + " 缺少分级").isNotNull();
            assertThat(registry).containsEntry(tool.getName(), tool.getRevocability());
        }

        // L0：只读查询
        for (String readOnly : List.of("get_my_scores", "get_my_gpa", "get_course_info",
                "list_my_courses", "recommend_courses", "list_selectable_courses",
                "list_my_requests", "get_request_detail", "list_notices", "get_my_schedule")) {
            assertThat(registry).as(readOnly + " 应为只读 L0").containsEntry(readOnly, RevocabilityLevel.L0);
        }
        // L1：退课 / 补选
        assertThat(registry).containsEntry("prepare_drop_request", RevocabilityLevel.L1);
        assertThat(registry).containsEntry("prepare_add_request", RevocabilityLevel.L1);
        // L2：请假 / 调课
        assertThat(registry).containsEntry("prepare_leave_request", RevocabilityLevel.L2);
        // L3：改成绩（不可撤销）
        assertThat(registry).containsEntry("update_student_score", RevocabilityLevel.L3);

        assertFalse(RevocabilityLevel.L3.aiExecutable(), "L3 必须禁止 AI 直接执行");
        assertTrue(RevocabilityLevel.L1.requiresSnapshot(), "L1 必须留快照");
        assertTrue(RevocabilityLevel.L2.requiresSnapshot(), "L2 必须留快照");
    }

    // ---------------- L3 拦截 ----------------

    @Test
    @DisplayName("A2 L3 拦截：execute(update_student_score) 返回固定文案，且不调用任何依赖")
    void l3ToolIsBlockedBeforeAnyWrite() {
        String result = service.execute("update_student_score",
                "{\"studentNo\":\"2023001\",\"courseName\":\"高等数学\",\"score\":95}", "2023001");

        assertThat(result).contains(AiToolService.MANUAL_REVIEW_REQUIRED);
        // 关键：拦截发生在参数解析与 switch 之前，任何 mapper/service 都不该被调用
        verifyNoInteractions(studentMapper, selectionMapper, selectionService, courseService,
                approvalRouting, approvalService, recommendationService, noticeMapper, userMapper);
    }

    @Test
    @DisplayName("A3 双保险：注册表未初始化时，L3 仍被 switch 分支拦截（不进入写链路）")
    void l3ToolIsBlockedEvenWithoutRegistry() {
        AiToolService bare = new AiToolService(studentMapper, selectionMapper, selectionService, courseService,
                approvalRouting, approvalService, recommendationService, noticeMapper, userMapper,
                new CurrentSemester("2026-2027-1"));
        // 不调用 initRevocabilityRegistry()，模拟注册表被绕过

        String result = bare.execute("update_student_score", "{}", "2023001");

        assertThat(result).contains(AiToolService.MANUAL_REVIEW_REQUIRED);
        verifyNoInteractions(studentMapper, selectionMapper, selectionService, courseService,
                approvalRouting, approvalService, recommendationService, noticeMapper, userMapper);
    }

    // ---------------- L1 / L2 不被误拦 ----------------

    @Test
    @DisplayName("A4 L1/L2 不被拦截：prepare_* 进入各自的参数校验分支")
    void l1AndL2ToolsAreNotBlocked() {
        assertThat(service.execute("prepare_drop_request", "{}", "2023001"))
                .contains("请提供要退的课程名称")
                .doesNotContain(AiToolService.MANUAL_REVIEW_REQUIRED);

        assertThat(service.execute("prepare_add_request", "{}", "2023001"))
                .contains("请提供要补选的课程名称")
                .doesNotContain(AiToolService.MANUAL_REVIEW_REQUIRED);

        assertThat(service.execute("prepare_leave_request", "{}", "2023001"))
                .contains("请提供请假起止日期")
                .doesNotContain(AiToolService.MANUAL_REVIEW_REQUIRED);
    }

    @Test
    @DisplayName("A5 未注册工具仍按未知工具报错，不会被当成 L3 静默返回")
    void unknownToolStillThrows() {
        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> service.execute("drop_database", "{}", "2023001"));
        assertEquals("未知工具: drop_database", ex.getMessage());
    }
}
