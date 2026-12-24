package com.smartcampus.web;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartcampus.ai.ChatResult;
import com.smartcampus.ai.LlmClient;
import com.smartcampus.ai.ToolDef;
import com.smartcampus.ai.Usage;
import com.smartcampus.config.AiConfig;
import com.smartcampus.config.CurrentSemester;
import com.smartcampus.config.SecurityConfig;
import com.smartcampus.controller.AiChatController;
import com.smartcampus.dto.AiToolCall;
import com.smartcampus.dto.ChatMessage;
import com.smartcampus.entity.AiConversation;
import com.smartcampus.entity.ApprovalRule;
import com.smartcampus.entity.Course;
import com.smartcampus.entity.Selection;
import com.smartcampus.entity.Student;
import com.smartcampus.entity.Teacher;
import com.smartcampus.entity.User;
import com.smartcampus.mapper.ApprovalRuleMapper;
import com.smartcampus.mapper.ClazzMapper;
import com.smartcampus.mapper.CourseMapper;
import com.smartcampus.mapper.NoticeMapper;
import com.smartcampus.mapper.SelectionMapper;
import com.smartcampus.mapper.StudentMapper;
import com.smartcampus.mapper.TeacherMapper;
import com.smartcampus.mapper.UserMapper;
import com.smartcampus.security.JwtAuthenticationFilter;
import com.smartcampus.security.TokenRevokeService;
import com.smartcampus.service.AiChatLogService;
import com.smartcampus.service.AiChatService;
import com.smartcampus.service.AiConversationService;
import com.smartcampus.service.AiSuggestionService;
import com.smartcampus.service.AiToolService;
import com.smartcampus.service.ApprovalRoutingService;
import com.smartcampus.service.ApprovalService;
import com.smartcampus.service.CourseRecommendationService;
import com.smartcampus.service.CourseService;
import com.smartcampus.service.SelectionService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * AI×业务融合自动化验收 · 第一组：A1（意图→待确认动作）与 A2（AI 不直接改数据）。
 *
 * <p><b>对应《AI与业务融合_改造方案》§2.2 的六条可检验验收标准，本轮自动化范围如下</b>（答辩评委意见的正面回应）：
 * <ul>
 *   <li><b>A1</b> AI 能正确定位退课目标并给出影响提示 —— 本类 a1 用例（管道层）。</li>
 *   <li><b>A2</b> AI 不直接改数据，只产出待确认请求 —— 本类 a2 两例（verify 零写操作）。</li>
 *   <li><b>A3</b> 用户确认后与手动退课同一路径 —— {@link AiConfirmedDropExecutionTest}（a3）。</li>
 *   <li><b>A4</b> 业务规则不重复实现 —— 由 a3 的汇聚断言一并覆盖：AI 链路终点是
 *       {@code SelectionService.dropCourse}（容量回补/学分校验等仍在业务层），不再单列用例。</li>
 *   <li><b>A5</b> 越权防护生效 —— 已被既有用例覆盖（映射，不重写）：
 *       {@code SelectionControllerTest.drop_otherStudentsCourse_byStudent_http403}
 *       （用 A 的令牌退 B 的课 → 403「无权操作他人的选课数据」）、
 *       {@code SelectionControllerTest.drop_ownCourseByStudent_businessReject_http200WithCode500}
 *       （学生直接退课被业务收口到审批流）、
 *       {@code SelectionControllerTest.select_missingToken_http401}（未认证 401）、
 *       {@code AiChatControllerTest.chat_withoutToken_returns401}（AI 端点未认证 401）。
 *       AI 链路的身份语义（工具只认 SecurityContext 登录名、不接受模型传入身份）体现在
 *       本类 a1/a2：身份实参来自令牌 subject「s001」，stub 参数里只有课程名。</li>
 *   <li><b>A6</b> 操作留痕 —— {@link AiConfirmedDropExecutionTest}（a6）。</li>
 * </ul>
 *
 * <p><b>本轮自动化的边界（重要，不许夸大）</b>：
 * <ul>
 *   <li>「模型理解质量」无法离线自动化。本类用罐头 LLM 桩固定返回
 *       {@code prepare_drop_request {"courseName":"数据结构","reason":...}} 工具调用，
 *       被测的是<b>生产管道代码真实跑通</b>：AiChatService 多轮工具循环 → AiToolService 工具执行 →
 *       ApprovalRoutingService 课程定位 + 影响提示计算 + 审批链解析 → approval_draft 卡组装与回填提示语。
 *       「qwen/deepseek 对『帮我把数据结构退了』是否真的会调对工具」属于模型理解质量，
 *       留给 G4 真机实测与论文人工评估（方案 §八 风险表），本类不声称验证 AI 理解能力。</li>
 *   <li>桩的局限：第二轮固定话术与工具输出内容无关（罐头即如此），故 a2-2 场景下正文话术
 *       与错误提示语义不符是<b>桩的 artifacts</b>，不是生产缺陷——断言只看结构化卡片与零写操作。</li>
 *   <li>现状偏差（只记录不修）：方案 §2.2 描述的 PendingAction.confirmApi 已是死代码
 *       （ChatResponse 注释明确「v2 的写操作改为 approval_draft 卡片，本字段不再使用」），
 *       写路径 v2 收口为审批流：approval_draft 卡 → 用户提交 POST /api/approvals →
 *       审批通过 → CourseDropHandler → SelectionService.dropCourse。</li>
 * </ul>
 *
 * <p><b>红线自检</b>：零改 src/main；LlmClient 为进程内罐头桩（零外呼）；全部持久化依赖
 * {@code @MockBean}（不连库/Redis）；断言全部写死字段值与二元组。
 */
// MapperFactoryBean 泄漏由基类上的 LazyMyBatisMappersInitializer 中和（测试全程不触库）；
// jwt.* 走测试 properties（见 WebSecurityTestConfig 踩坑记录）；ai.provider 指向罐头桩的名字；
// app.current-semester 显式钉死，课程 fixture 的 semester 必须与之一致才会通过 isCurrent 校验。
@WebMvcTest(controllers = AiChatController.class, properties = {
        "jwt.secret=" + WebSecurityTestConfig.TEST_SECRET,
        "jwt.expiration=" + WebSecurityTestConfig.TEST_EXPIRATION_MS,
        "ai.provider=stub",
        "app.current-semester=2026-2027-1"})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, WebSecurityTestConfig.class,
        AiChatService.class, AiToolService.class, ApprovalRoutingService.class,
        CurrentSemester.class, AiConfig.class, AiAcceptanceTest.CannedLlmClientConfig.class})
class AiAcceptanceTest extends SecurityWebTestSupport {
    @MockBean private com.smartcampus.service.CampusEvents events;
    @MockBean private com.smartcampus.service.CalendarService calendar;
    @MockBean private com.smartcampus.service.LeaveAssistant leaveAssistant;
    @MockBean private com.smartcampus.service.DocumentTextExtractor documentTextExtractor;


    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private CannedDropLlmClient llmClient;

    // ---- AiChatController / AiChatService 依赖 ----
    @MockBean
    private AiConversationService conversationService;
    @MockBean
    private com.smartcampus.service.KbService kbService;

    @MockBean
    private AiChatLogService aiChatLogService;
    @MockBean
    private AiSuggestionService aiSuggestionService;
    @MockBean
    private TokenRevokeService tokenRevokeService;

    // ---- AiToolService 依赖 ----
    @MockBean
    private StudentMapper studentMapper;
    @MockBean
    private SelectionMapper selectionMapper;
    @MockBean
    private SelectionService selectionService;
    @MockBean
    private CourseService courseService;
    @MockBean
    private ApprovalService approvalService;
    @MockBean
    private CourseRecommendationService recommendationService;
    @MockBean
    private NoticeMapper noticeMapper;
    @MockBean
    private UserMapper userMapper;

    // ---- ApprovalRoutingService 依赖 ----
    @MockBean
    private ApprovalRuleMapper ruleMapper;
    @MockBean
    private ClazzMapper clazzMapper;
    @MockBean
    private TeacherMapper teacherMapper;
    @MockBean
    private CourseMapper courseMapper;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        // AiToolService/ApprovalRoutingService 在切片内真实执行，直接构造 LambdaQueryWrapper 并 .eq(...)；
        // MP 3.5.5 解析方法引用列名依赖 TableInfo 缓存，切片没有 MP 启动流程，手工注册（不触库）。
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Student.class);
        TableInfoHelper.initTableInfo(assistant, Teacher.class);
        TableInfoHelper.initTableInfo(assistant, Course.class);
        TableInfoHelper.initTableInfo(assistant, Selection.class);
        TableInfoHelper.initTableInfo(assistant, User.class);
        TableInfoHelper.initTableInfo(assistant, ApprovalRule.class);
    }

    @BeforeEach
    void resetStubAndStubConversation() {
        llmClient.reset();
        AiConversation conversation = new AiConversation();
        conversation.setId(7L);
        conversation.setUsername("s001");
        when(conversationService.resolveOrCreate(isNull(), eq("s001"), any()))
                .thenReturn(conversation);
        when(conversationService.loadHistory(eq(7L), eq("s001"), anyInt()))
                .thenReturn(List.of());
    }

    // ---------- A1：AI 退课意图 → 待确认动作（approval_draft 卡） ----------

    /**
     * 验收标准 A1（管道层）。
     * 断言了什么：罐头模型发起 prepare_drop_request 后，生产管道真实跑通——
     * 按登录名 s001 定位学生档案、在「本人已选」中命中《数据结构》(courseId=300)、
     * 真实计算影响提示（已选 3+4=7 学分，退掉 3 学分剩 4 学分）、解析任课教师审批链，
     * 产出 type=COURSE_DROP 的 approval_draft 卡与可透传的 payload。
     * 什么留给人评：模型是否真能从自然语言里调对这个工具并填对参数（G4 实测/论文人工评估）。
     */
    @Test
    @DisplayName("A1 「帮我把数据结构退了」→ 管道产出含课程定位+影响提示+审批链的 approval_draft 卡")
    void a1_dropIntent_producesApprovalDraftCardWithLocatedCourseAndImpact() throws Exception {
        stubStudentSelectedTwoCourses();

        mockMvc.perform(post("/api/ai/chat/func")
                        .header("Authorization", bearer(1L, "s001", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"帮我把数据结构退了\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.conversationId").value(7))
                .andExpect(jsonPath("$.data.answer").value(CannedDropLlmClient.ROUND2_ANSWER))
                .andExpect(jsonPath("$.data.cards.length()").value(1))
                .andExpect(jsonPath("$.data.cards[0].cardType").value("approval_draft"))
                .andExpect(jsonPath("$.data.cards[0].type").value("COURSE_DROP"))
                .andExpect(jsonPath("$.data.cards[0].title").value("退课申请：数据结构"))
                .andExpect(jsonPath("$.data.cards[0].reason").value("与任课教师沟通后决定退课"))
                .andExpect(jsonPath("$.data.cards[0].impact").value("审批通过后退课，本学期学分为 4 学分"))
                .andExpect(jsonPath("$.data.cards[0].policy").value("选课窗口内：任课教师审批（演示规则）"))
                .andExpect(jsonPath("$.data.cards[0].payload.courseId").value(300))
                .andExpect(jsonPath("$.data.cards[0].payload.courseName").value("数据结构"))
                .andExpect(jsonPath("$.data.cards[0].approvers[0].role").value("任课教师"))
                .andExpect(jsonPath("$.data.cards[0].approvers[0].name").value("王老师"));

        // 平台侧配套：模型确实被给予注册好的工具清单（含退课工具）；
        // 问答日志记录了本次工具调用（AI 链路自身可追溯）。
        assertThat(llmClient.getOfferedToolNames()).isNotEmpty();
        assertThat(llmClient.getOfferedToolNames().get(0)).contains("prepare_drop_request");
        verify(aiChatLogService).save(eq("s001"), eq("stub"), eq("canned-stub"),
                eq("帮我把数据结构退了"), eq(CannedDropLlmClient.ROUND2_ANSWER),
                eq("prepare_drop_request"), anyLong(), any(Usage.class));
    }

    // ---------- A2：AI 不直接改数据 ----------

    /**
     * 验收标准 A2（主场景）。
     * 断言了什么：AI 流程（含 tool-call 处理、影响提示计算）完整走完后，
     * selection 表的 Mapper 零 insert/update/delete、选课事务方法从未被调用、
     * 连「提交申请」的落库入口 ApprovalService.submit 也没被 AI 自己触发——
     * AI 只产出待确认动作，写库只能发生在用户确认之后。
     * 什么留给人评：无（纯机制断言）。
     */
    @Test
    @DisplayName("A2 退课意图全流程走完 → 选课 Mapper/Service 零写操作（AI 不直接改数据）")
    void a2_dropIntentFlow_completesWithZeroSelectionWrites() throws Exception {
        stubStudentSelectedTwoCourses();

        mockMvc.perform(post("/api/ai/chat/func")
                        .header("Authorization", bearer(1L, "s001", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"帮我把数据结构退了\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                // 前置护栏：确认流程真的产出了待确认卡（否则「零写操作」是空转通过）
                .andExpect(jsonPath("$.data.cards[0].cardType").value("approval_draft"))
                .andExpect(jsonPath("$.data.cards[0].payload.courseId").value(300));

        assertZeroSelectionWrites();
    }

    /**
     * 验收标准 A2（边界场景：意图指向未选课程）。
     * 断言了什么：学生没选过目标课程时，工具只返回错误提示、不产出确认卡，
     * 且同样零写操作——AI 既不能替学生改数据，也不能凭空构造可执行动作。
     * 什么留给人评：错误话术的语气是否友好（文案层）。
     */
    @Test
    @DisplayName("A2-2 退未选过的课 → 无确认卡、同样零写操作")
    void a2_courseNotSelected_noDraftCardAndZeroWrites() throws Exception {
        // 学生只选了《高等数学》，罐头模型仍请求退《数据结构》
        Student student = student(1L, "s001", 11L);
        when(studentMapper.selectOne(any())).thenReturn(student);
        Selection math = selection(102L, 1L, 301L);
        when(selectionMapper.selectList(any())).thenReturn(List.of(math));

        mockMvc.perform(post("/api/ai/chat/func")
                        .header("Authorization", bearer(1L, "s001", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"帮我把数据结构退了\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.cards").isEmpty());

        assertZeroSelectionWrites();
    }

    // ---------- 断言支撑：选课相关持久化零写操作 ----------

    private void assertZeroSelectionWrites() {
        // selection 表 Mapper：写方法全家桶一次都没有
        verify(selectionMapper, never()).insert(any(Selection.class));
        verify(selectionMapper, never()).updateById(any(Selection.class));
        verify(selectionMapper, never()).update(any(Selection.class), any());
        verify(selectionMapper, never()).delete(any());
        verify(selectionMapper, never()).deleteById(any(Selection.class));
        verify(selectionMapper, never()).deleteById(anyLong());
        verify(selectionMapper, never()).deleteByMap(any());
        verify(selectionMapper, never()).deleteBatchIds(anyCollection());
        // 选课事务方法：AI 阶段从未被触碰（A4 的另一半：这些方法只属于用户确认后的执行路径）
        verify(selectionService, never()).dropCourse(any(), any());
        verify(selectionService, never()).selectCourse(any(), any());
        verify(selectionService, never()).selectCourseWithOverride(any(), any());
        // 「提交申请」的落库入口也不许 AI 自己触发（提交是用户在前端点头后的独立请求）
        verify(approvalService, never()).submit(any(), any());
    }

    @Test
    void ambiguousCurrentCoursesReturnChoiceWithoutApprovalDraft() throws Exception {
        stubStudentSelectedTwoCourses();
        when(courseService.getById(301L)).thenReturn(course(301L, "数据结构实验", 2.0, 10L, 40, 20));
        mockMvc.perform(post("/api/ai/chat/func")
                        .header("Authorization", bearer(1L, "s001", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"帮我把数据结构退了\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cards[0].cardType").value("page_preview"))
                .andExpect(jsonPath("$.data.cards[0].actions[0].query.courseId").value(300))
                .andExpect(jsonPath("$.data.cards[0].actions[1].query.courseId").value(301));
        verify(approvalService, never()).submit(any(), any());
    }

    // ---------- fixtures ----------

    /** 学生 s001(id=1) 已选《数据结构》(300, 3 学分) 与《高等数学》(301, 4 学分)，均未出成绩 */
    private void stubStudentSelectedTwoCourses() {
        when(studentMapper.selectOne(any())).thenReturn(student(1L, "s001", 11L));

        Selection data = selection(101L, 1L, 300L);
        Selection math = selection(102L, 1L, 301L);
        when(selectionMapper.selectList(any())).thenReturn(List.of(data, math));
        when(selectionMapper.selectOne(any())).thenReturn(data);

        Course dataStruct = course(300L, "数据结构", 3.0, 9L, 60, 40);
        Course mathCourse = course(301L, "高等数学", 4.0, 10L, 60, 40);
        // AiToolService.findSelectedCourse 走 courseService；ApprovalRoutingService 走 courseMapper
        when(courseService.getById(300L)).thenReturn(dataStruct);
        when(courseService.getById(301L)).thenReturn(mathCourse);
        when(courseMapper.selectById(300L)).thenReturn(dataStruct);
        when(courseMapper.selectById(301L)).thenReturn(mathCourse);

        // 审批规则：COURSE_DROP 无条件走一步「任课教师」审批（选课窗口内）
        ApprovalRule rule = new ApprovalRule();
        rule.setId(1L);
        rule.setType("COURSE_DROP");
        rule.setConditionCode("ALWAYS");
        rule.setPriority(1);
        rule.setStepNo(1);
        rule.setApproverType("COURSE_TEACHER");
        rule.setEnabled(1);
        when(ruleMapper.selectList(any())).thenReturn(List.of(rule));

        Teacher wang = new Teacher();
        wang.setId(9L);
        wang.setTeacherNo("t001");
        wang.setName("王老师");
        when(teacherMapper.selectById(9L)).thenReturn(wang);
        User teacherUser = new User();
        teacherUser.setId(100L);
        teacherUser.setUsername("t001");
        when(userMapper.selectOne(any())).thenReturn(teacherUser);
    }

    private static Student student(Long id, String studentNo, Long classId) {
        Student s = new Student();
        s.setId(id);
        s.setStudentNo(studentNo);
        s.setClassId(classId);
        return s;
    }

    private static Selection selection(Long id, Long studentId, Long courseId) {
        Selection s = new Selection();
        s.setId(id);
        s.setStudentId(studentId);
        s.setCourseId(courseId);
        return s;
    }

    private static Course course(Long id, String name, Double credit, Long teacherId,
                                 Integer capacity, Integer selectedCount) {
        Course c = new Course();
        c.setId(id);
        c.setName(name);
        c.setCredit(credit);
        c.setSemester("2026-2027-1");
        c.setTeacherId(teacherId);
        c.setCapacity(capacity);
        c.setSelectedCount(selectedCount);
        return c;
    }

    /**
     * 罐头 LLM 桩（最小化）：第 1 轮固定发起 prepare_drop_request 工具调用，
     * 第 2 轮固定返回结语文本。除记录「平台提供了哪些工具」外无任何逻辑。
     */
    static class CannedDropLlmClient implements LlmClient {

        static final String ROUND2_ANSWER = "已生成退课申请预览，请点击「提交申请」确认。";
        private static final String CANNED_ARGUMENTS =
                "{\"courseName\":\"数据结构\",\"reason\":\"与任课教师沟通后决定退课\"}";

        private int round;
        private final List<List<String>> offeredToolNamesLog = new ArrayList<>();

        /** 平台每轮传给模型的工具清单（仅记录名字，供断言工具注册） */
        List<List<String>> getOfferedToolNames() {
            return offeredToolNamesLog;
        }

        void reset() {
            round = 0;
            offeredToolNamesLog.clear();
        }

        @Override
        public String name() {
            return "stub";
        }

        @Override
        public String modelLabel() {
            return "canned-stub";
        }

        @Override
        public String chat(List<ChatMessage> messages) {
            throw new UnsupportedOperationException("本轮验收不覆盖普通问答");
        }

        @Override
        public ChatResult chatWithTools(List<ChatMessage> messages, List<ToolDef> tools) {
            List<String> names = new ArrayList<>();
            for (ToolDef t : tools == null ? List.<ToolDef>of() : tools) {
                names.add(t.getName());
            }
            offeredToolNamesLog.add(names);
            if (round++ == 0) {
                AiToolCall call = new AiToolCall();
                call.setId("call-1");
                call.setName("prepare_drop_request");
                call.setArguments(CANNED_ARGUMENTS);
                return new ChatResult(null, List.of(call));
            }
            return new ChatResult(ROUND2_ANSWER, List.of());
        }

        @Override
        public void chatStream(List<ChatMessage> messages, java.util.function.Consumer<String> onDelta,
                               Runnable onDone, java.util.function.Consumer<Usage> onUsage) {
            throw new UnsupportedOperationException("本轮验收不覆盖流式问答");
        }
    }

    /** 罐头桩的注册口：以真实 LlmClient bean 进入 AiChatService 的 List&lt;LlmClient&gt; */
    @TestConfiguration(proxyBeanMethods = false)
    static class CannedLlmClientConfig {

        @Bean
        CannedDropLlmClient cannedDropLlmClient() {
            return new CannedDropLlmClient();
        }
    }
}
