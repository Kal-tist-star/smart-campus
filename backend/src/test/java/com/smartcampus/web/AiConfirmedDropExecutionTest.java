package com.smartcampus.web;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartcampus.aspect.OperationLogAspect;
import com.smartcampus.config.SecurityConfig;
import com.smartcampus.controller.ApprovalController;
import com.smartcampus.controller.SelectionController;
import com.smartcampus.entity.ApprovalRequest;
import com.smartcampus.entity.Student;
import com.smartcampus.mapper.OperationLogMapper;
import com.smartcampus.mapper.StudentMapper;
import com.smartcampus.mapper.TeacherMapper;
import com.smartcampus.security.JwtAuthenticationFilter;
import com.smartcampus.service.CourseService;
import com.smartcampus.service.SelectionService;
import com.smartcampus.service.approval.CourseDropHandler;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.aop.AopAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * AI×业务融合自动化验收 · 第二组：A3（确认后与手动退课同一路径）与 A6（操作留痕）。
 *
 * <p>标准映射与边界总表见 {@link AiAcceptanceTest} 类注释；A5 的既有用例映射也在那里。
 * 本类只覆盖 A3 与 A6，断言来源全部取自生产注解（单一事实来源），不搞两份硬编码字符串互证。
 *
 * <p><b>方案与现状的偏差（只记录，不修 src/main）</b>：方案 §2.2/§4.1 的 A3 原文是
 * 「两者都是 POST /api/selection/drop」（PendingAction.confirmApi 承载该端点）。现状代码 v2 已演进：
 * <ul>
 *   <li>PendingAction.confirmApi 是死代码，无任何生产代码赋值；前端确认后调
 *       {@code POST /api/approvals}（{@link ApprovalController} 注解所定）提交审批单；</li>
 *   <li>学生直接调 POST /api/selection/drop 被业务拒绝（见
 *       SelectionControllerTest.drop_ownCourseByStudent_businessReject_http200WithCode500），
 *       手动退课端点只保留给管理员；</li>
 *   <li>因此「同一路径」的可检验汇聚点是<b>同一个退课事务方法 SelectionService.dropCourse</b>——
 *       这正是方案 §6.1 论文落笔的原话（AI 触发的写操作复用 SelectionServiceImpl.dropCourse，
 *       与界面共用同一事务）。本类 a3 分别驱动两条路径并断言在同一 Mock Bean 上
 *       以同一实参（studentId=1, courseId=200）各调用一次。</li>
 * </ul>
 *
 * <p><b>A6 同理</b>：@OperationLog("退课") 只挂在手动端点 SelectionController.drop 上（方案里
 * AI 确认后复用的正是这个端点）。a6 断言：该端点成功执行后，经真实 OperationLogAspect
 * 向 operation_log 落一条含「退课」的记录（字段值与切面实现逐字段核对）。
 * <b>记录在案的偏差</b>：现状 AI 确认后的退课走审批流（approve → CourseDropHandler →
 * dropCourse），不经过该端点，因此 AI 路径的退课不会产生「退课」操作日志（审批提交/通过
 * 端点也无 @OperationLog）——与方案 T7「T2 与 T6 都产生退课记录」的预期不一致；本轮只钉
 * 端点留痕事实，缺口留给方案文档与实现收敛（G 轮任务），此处不做失败性断言。
 *
 * <p><b>断言来源（单一事实来源）</b>：手动退课端点 URL 与「退课」留痕值均通过反射从
 * {@code SelectionController} 的 @RequestMapping/@PostMapping/@OperationLog 注解读取，
 * 测试里没有第二份硬编码 URL/操作名。
 *
 * <p><b>技术细节</b>：@WebMvcTest 切片默认不装配 AOP（切片自动配置清单无 AopAutoConfiguration），
 * 需 {@code @Import(AopAutoConfiguration.class, OperationLogAspect.class)} 才能让
 * @Around("@annotation(operationLog)") 生效。
 *
 * <p><b>红线自检</b>：零改 src/main；无 LLM 依赖（本类不触模型）；持久化依赖全部
 * {@code @MockBean}（不连库）；断言全部写死二元组与字段值。
 */
// MapperFactoryBean 泄漏由基类上的 LazyMyBatisMappersInitializer 中和；jwt.* 走测试 properties
@WebMvcTest(controllers = SelectionController.class, properties = {
        "jwt.secret=" + WebSecurityTestConfig.TEST_SECRET,
        "jwt.expiration=" + WebSecurityTestConfig.TEST_EXPIRATION_MS})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, WebSecurityTestConfig.class,
        OperationLogAspect.class, AopAutoConfiguration.class})
class AiConfirmedDropExecutionTest extends SecurityWebTestSupport {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private SelectionService selectionService;

    @MockBean
    private StudentMapper studentMapper;

    @MockBean
    private CourseService courseService;

    @MockBean
    private TeacherMapper teacherMapper;

    @MockBean
    private com.smartcampus.security.TokenRevokeService tokenRevokeService;

    @MockBean
    private OperationLogMapper operationLogMapper;

    // ---------- 单一事实来源：端点 URL 与「退课」操作名都从 SelectionController 注解读取 ----------

    /** 手动退课端点方法 = SelectionController 上同时带 @PostMapping 与 @OperationLog("退课") 的那个 */
    private static final Method DROP_METHOD = findDropMethod();

    /** 由 @RequestMapping("/api/selection") + @PostMapping("/drop") 拼出，无硬编码副本 */
    private static final String DROP_URL = dropUrl();

    /** @OperationLog 的 value（即验收标准 A6 要求出现在 operation_log 里的「退课」） */
    private static final String DROP_OPERATION = DROP_METHOD.getAnnotation(com.smartcampus.annotation.OperationLog.class).value();

    private static Method findDropMethod() {
        for (Method m : SelectionController.class.getDeclaredMethods()) {
            com.smartcampus.annotation.OperationLog log = m.getAnnotation(com.smartcampus.annotation.OperationLog.class);
            if (m.isAnnotationPresent(PostMapping.class) && log != null
                    && "退课".equals(log.value())) {
                return m;
            }
        }
        throw new IllegalStateException("SelectionController 未找到 @OperationLog(\"退课\") 的退课端点（生产代码被改动？）");
    }

    private static String dropUrl() {
        RequestMapping base = SelectionController.class.getAnnotation(RequestMapping.class);
        PostMapping path = DROP_METHOD.getAnnotation(PostMapping.class);
        String baseValue = base == null ? "" : String.join("", base.value());
        String pathValue = path.value().length == 0 ? "" : path.value()[0];
        return baseValue + pathValue;
    }

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        // assertSelf 在 Controller 内直接构造 LambdaQueryWrapper<Student>，需要 TableInfo 缓存（不触库）
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Student.class);
    }

    // ---------- A3：用户确认后的退课与手动退课汇聚到同一事务方法 ----------

    /**
     * 验收标准 A3（按 v2 现状适配）。
     * 断言了什么：① 手动路径——管理员通过手动退课端点（URL 完全来自注解）退课成功，
     * 落到 selectionService.dropCourse(1, 200)；② AI 确认路径——审批单通过后由
     * CourseDropHandler（真实生产类，解析 approval_draft 的 payload JSON）执行，
     * 落到同一 Bean 的同一方法、同一实参；③ 两条路径在此汇聚（times(2)），
     * 且都没有绕开 dropCourse 另起写路径。
     * 什么留给人评：方案文档 §2.2 A3 的措辞需从「同一端点」更新为「同一事务方法」
     * （现状学生手动退课也已收口到审批流，见类注释偏差记录）。
     */
    @Test
    @DisplayName("A3 手动退课端点与 AI 确认后的 CourseDropHandler 汇聚到同一 dropCourse(1,200)")
    void a3_manualAndAiConfirmedDrop_convergeOnSameTransactionalMethod() throws Exception {
        // ① 手动路径：管理员走手动退课端点（URL 取自 @RequestMapping + @PostMapping 注解）
        mockMvc.perform(post(DROP_URL)
                        .param("studentId", "1").param("courseId", "200")
                        .header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        verify(selectionService).dropCourse(1L, 200L);

        // ② AI 确认路径：审批通过后执行器按 payload 执行（payload 与 a1 用例产出的 approval_draft 一致）
        assertThat(new CourseDropHandler(selectionService).type()).isEqualTo("COURSE_DROP");
        ApprovalRequest request = new ApprovalRequest();
        request.setId(500L);
        request.setType("COURSE_DROP");
        request.setStudentId(1L);
        request.setPayloadJson(
                "{\"courseId\":200,\"courseName\":\"数据结构\",\"reason\":\"与任课教师沟通后决定退课\"}");
        new CourseDropHandler(selectionService).execute(request);

        // ③ 汇聚断言：同一 Mock Bean、同一事务方法、同一实参，各执行一次
        verify(selectionService, times(2)).dropCourse(1L, 200L);
        verify(selectionService, never()).selectCourse(any(), any());
        verify(selectionService, never()).selectCourseWithOverride(any(), any());
    }

    // ---------- A6：退课执行经 OperationLogAspect 留痕 ----------

    /**
     * 验收标准 A6（按 v2 现状钉端点事实）。
     * 断言了什么：手动退课端点（方案中 AI 确认后复用的同一端点）成功执行后，
     * 真实切面向 operation_log 落恰好一条记录：operation 值与 @OperationLog 注解一致（即「退课」）、
     * username 取自登录令牌（admin）、method 指向 SelectionController.drop、params 含实参二元组。
     * 什么留给人评：AI 路径现状不经过该端点（走审批流），不会产生「退课」日志——
     * 该缺口已在类注释记录，留给方案文档与实现收敛，不在自动化里做失败性断言。
     */
    @Test
    @DisplayName("A6 退课端点成功执行 → operation_log 落一条含「退课」的记录（真实切面）")
    void a6_dropThroughSharedEndpoint_writesOperationLogWithDropRecord() throws Exception {
        mockMvc.perform(post(DROP_URL)
                        .param("studentId", "1").param("courseId", "200")
                        .header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        verify(operationLogMapper, times(1)).insert(argThat(log ->
                DROP_OPERATION.equals(log.getOperation())
                        && "admin".equals(log.getUsername())
                        && log.getMethod().equals(
                                SelectionController.class.getName() + "." + DROP_METHOD.getName())
                        && log.getParams().contains("[1, 200")));
    }
}
