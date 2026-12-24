package com.smartcampus.controller;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartcampus.config.SecurityConfig;
import com.smartcampus.entity.ApprovalRequest;
import com.smartcampus.entity.ApprovalStep;
import com.smartcampus.entity.Student;
import com.smartcampus.entity.User;
import com.smartcampus.mapper.ApprovalRequestMapper;
import com.smartcampus.mapper.ApprovalStepMapper;
import com.smartcampus.mapper.LeaveRecordMapper;
import com.smartcampus.mapper.StudentMapper;
import com.smartcampus.mapper.UserMapper;
import com.smartcampus.security.JwtAuthenticationFilter;
import com.smartcampus.security.JwtUtil;
import com.smartcampus.security.TokenRevokeService;
import com.smartcampus.service.ApprovalRoutingService;
import com.smartcampus.service.ApprovalService;
import com.smartcampus.service.ApprovalOutbox;
import com.smartcampus.common.GlobalExceptionHandler;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * ApprovalController 归属/角色越权守护测试（T-1.1 越权矩阵补格，2026-11-17）。
 *
 * <p>与 {@link ApprovalControllerTest} 的区别：那里 @MockBean ApprovalService（越权 403 靠
 * stub 异常钉 HTTP 映射）；本类装配<b>真实 ApprovalService</b>（仅 Mapper/Routing/通知层
 * mock），验证 Service 内的真实越权判断（submit 非学生 / detail 非本人非审批人 /
 * cancel 他人申请 / approve 非当前审批人）经 HTTP 层后落成 (403, code=403)。
 * 对应 T-0.12 语义表 2.4 的 T-1.9 收口结论与 T-1.1 矩阵的实测格。
 *
 * <p>装配方式同 ApprovalControllerTest（@SpringBootTest(MOCK) 最小上下文，
 * 为何不用 @WebMvcTest 见 CourseControllerTest 类说明）。构造器里的
 * List&lt;ApprovalHandler&gt; 在本上下文无任何实现 bean，Spring 注入空列表（4.3+ 行为），
 * 越权路径在 handler 执行前就已抛出，不受影响。
 */
@SpringBootTest(classes = ApprovalOwnershipGuardTest.WebTestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class ApprovalOwnershipGuardTest {
    @MockBean private com.smartcampus.service.ApprovalConfirmation confirmation;
    @MockBean private com.smartcampus.service.ApprovalAiService approvalAiService;
    @MockBean private com.smartcampus.service.ApprovalSnapshotService approvalSnapshotService;


    /** 最小 Web 测试上下文：真实 ApprovalService + 真实安全链，无 @MapperScan、无数据源、无 Redis。 */
    @Configuration
    @EnableWebMvc
    @Import({ApprovalController.class,
            ApprovalService.class,
            GlobalExceptionHandler.class,
            SecurityConfig.class, com.smartcampus.security.AiRateLimitFilter.class,
            JwtAuthenticationFilter.class,
            JwtUtil.class,
            TokenRevokeService.class})
    static class WebTestApp {
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtUtil jwtUtil;

    @MockBean
    private ApprovalRequestMapper requestMapper;

    @MockBean
    private ApprovalStepMapper stepMapper;

    @MockBean
    private StudentMapper studentMapper;

    @MockBean
    private UserMapper userMapper;

    @MockBean
    private LeaveRecordMapper leaveRecordMapper;

    @MockBean
    private ApprovalRoutingService routing;

    @MockBean
    private ApprovalOutbox outbox;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        // requireUser/detail/cancel/approve 里按方法引用构造 LambdaQueryWrapper，
        // MP 3.5.5 解析方法引用列名依赖 TableInfo 缓存；切片环境没有 MP 启动流程，手工注册（不触库）。
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, User.class);
        TableInfoHelper.initTableInfo(assistant, Student.class);
        TableInfoHelper.initTableInfo(assistant, ApprovalRequest.class);
        TableInfoHelper.initTableInfo(assistant, ApprovalStep.class);
    }

    private String token(String username, String role) {
        return jwtUtil.generateToken(1L, username, role);
    }

    // ---------- T-1.1 矩阵：POST /api/approvals（提交）非学生 → 403（真实 ApprovalService） ----------

    @Test
    @DisplayName("T-1.1 教师 POST /api/approvals（提交申请） → 403, code=403（真实 Service：仅学生账号可发起）")
    void submit_asTeacher_returns403() throws Exception {
        // 教师工号 t001 在 student 表查不到 → ApprovalService.submit 抛 ForbiddenException（T-1.9 收口）
        when(studentMapper.selectOne(any())).thenReturn(null);

        mockMvc.perform(post("/api/approvals")
                        .header("Authorization", "Bearer " + token("t001", "TEACHER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"COURSE_DROP\",\"courseId\":1,\"reason\":\"代提交\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("仅学生账号可发起教务申请"));
    }

    // ---------- T-1.1 矩阵：GET /api/approvals/{id}（详情）非本人/审批人/ADMIN → 403 ----------

    @Test
    @DisplayName("T-1.1 学生 GET /api/approvals/5（他人申请） → 403, code=403（真实 Service：无权查看该申请）")
    void detail_asStudent_other_returns403() throws Exception {
        when(userMapper.selectOne(any())).thenReturn(user(1L, "s001", "STUDENT"));
        when(requestMapper.selectById(5L)).thenReturn(request(5L, 999L, "PENDING"));
        when(studentMapper.selectOne(any())).thenReturn(student(1L, "s001"));
        when(stepMapper.selectCount(any())).thenReturn(0L);

        mockMvc.perform(get("/api/approvals/5")
                        .header("Authorization", "Bearer " + token("s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权查看该申请"));
    }

    @Test
    @DisplayName("T-1.1 教师 GET /api/approvals/5（无关教师，非审批人） → 403, code=403（真实 Service）")
    void detail_asTeacher_unrelated_returns403() throws Exception {
        when(userMapper.selectOne(any())).thenReturn(user(9L, "t001", "TEACHER"));
        when(requestMapper.selectById(5L)).thenReturn(request(5L, 999L, "PENDING"));
        when(studentMapper.selectOne(any())).thenReturn(null); // 教师不是学生 → owner=false
        when(stepMapper.selectCount(any())).thenReturn(0L);    // 也从未审批过 → approver=false

        mockMvc.perform(get("/api/approvals/5")
                        .header("Authorization", "Bearer " + token("t001", "TEACHER")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权查看该申请"));
    }

    // ---------- T-1.1 矩阵：POST /api/approvals/{id}/cancel 撤回他人申请 → 403 ----------

    @Test
    @DisplayName("T-1.1 学生 POST /api/approvals/5/cancel（他人申请） → 403, code=403（真实 Service：无权撤回）")
    void cancel_asStudent_other_returns403() throws Exception {
        when(userMapper.selectOne(any())).thenReturn(user(1L, "s001", "STUDENT"));
        when(requestMapper.selectById(5L)).thenReturn(request(5L, 999L, "PENDING"));
        when(studentMapper.selectOne(any())).thenReturn(student(1L, "s001"));

        mockMvc.perform(post("/api/approvals/5/cancel")
                        .header("Authorization", "Bearer " + token("s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权撤回他人的申请"));
    }

    // ---------- T-1.1 矩阵：POST /api/approvals/{id}/approve 非当前审批人（含管理员） → 403 ----------

    @Test
    @DisplayName("T-1.1 管理员 POST /api/approvals/5/approve（非当前审批人） → 403, code=403（真实 Service）")
    void approve_asAdmin_notCurrentApprover_returns403() throws Exception {
        // 管理员不豁免 assertCurrentApprover：当前步骤审批人是教师 77，admin(100) 不是 → 403
        when(userMapper.selectOne(any())).thenReturn(user(100L, "admin", "ADMIN"));
        ApprovalRequest pending = request(5L, 999L, "PENDING");
        pending.setCurrentStep(1);
        when(requestMapper.selectById(5L)).thenReturn(pending);
        when(stepMapper.selectOne(any())).thenReturn(step(5L, 1, 77L));

        mockMvc.perform(post("/api/approvals/5/approve")
                        .header("Authorization", "Bearer " + token("admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"管理员代批\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权审批该申请"));
    }

    // ---------- fixtures ----------

    private static User user(Long id, String username, String role) {
        User u = new User();
        u.setId(id);
        u.setUsername(username);
        u.setRole(role);
        u.setStatus(1);
        return u;
    }

    private static Student student(Long id, String studentNo) {
        Student s = new Student();
        s.setId(id);
        s.setStudentNo(studentNo);
        return s;
    }

    private static ApprovalRequest request(Long id, Long studentId, String status) {
        ApprovalRequest r = new ApprovalRequest();
        r.setId(id);
        r.setStudentId(studentId);
        r.setStatus(status);
        return r;
    }

    private static ApprovalStep step(Long requestId, int stepNo, Long approverId) {
        ApprovalStep s = new ApprovalStep();
        s.setRequestId(requestId);
        s.setStepNo(stepNo);
        s.setStatus("PENDING");
        s.setApproverId(approverId);
        return s;
    }
}
