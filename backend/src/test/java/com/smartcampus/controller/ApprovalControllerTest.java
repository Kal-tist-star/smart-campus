package com.smartcampus.controller;

import com.smartcampus.common.ForbiddenException;
import com.smartcampus.common.GlobalExceptionHandler;
import com.smartcampus.config.SecurityConfig;
import com.smartcampus.dto.ApprovalView;
import com.smartcampus.security.JwtAuthenticationFilter;
import com.smartcampus.security.JwtUtil;
import com.smartcampus.security.TokenRevokeService;
import com.smartcampus.service.ApprovalService;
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

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * ApprovalController Web 层测试：不连库、不加依赖。
 *
 * <p>装配方式同 {@link CourseControllerTest}（@SpringBootTest(MOCK) 最小上下文，
 * 为何不用 @WebMvcTest 见该类说明）；@MockBean ApprovalService。
 *
 * <p>语义要点（T-1.9 越权语义收口后更新）：approve/reject 端点本身没有 @PreAuthorize，
 * 「是否当前审批人」的校验在 ApprovalService.assertCurrentApprover 里，现抛
 * ForbiddenException（GlobalExceptionHandler 映射为 HTTP 403 + code=403）——
 * 「学生调教师审批端点」的语义从收口前的 HTTP 200 + code=500 变为 403/403。
 * 该 Controller 的 403 入口：GET /api/approvals/all 的 @PreAuthorize("hasRole('ADMIN')")，
 * 以及 Service 层各越权判断（assertCurrentApprover/detail/cancel/submit 身份校验）。
 */
@SpringBootTest(classes = ApprovalControllerTest.WebTestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class ApprovalControllerTest {
    @MockBean private com.smartcampus.service.ApprovalAiService approvalAiService;


    /** 最小 Web 测试上下文：无 @MapperScan、无数据源、无 Redis。 */
    @Configuration
    @EnableWebMvc
    @Import({ApprovalController.class,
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
    private ApprovalService approvalService;

    private String token(String username, String role) {
        return jwtUtil.generateToken(1L, username, role);
    }

    private ApprovalView view(long id, String status) {
        ApprovalView v = new ApprovalView();
        v.setId(id);
        v.setRequestNo("AP20261031001001");
        v.setType("COURSE_DROP");
        v.setTypeLabel("退课");
        v.setStatus(status);
        v.setStatusLabel("待审批");
        return v;
    }

    // ---------- 正常路 ----------

    @Test
    @DisplayName("教师 POST /api/approvals/5/approve → 200, code=200，审批人取自 token subject")
    void approve_asTeacher_returns200() throws Exception {
        when(approvalService.approve(5L, "t001", null)).thenReturn(view(5L, "APPROVED"));
        mockMvc.perform(post("/api/approvals/5/approve")
                        .header("Authorization", "Bearer " + token("t001", "TEACHER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value("APPROVED"));
        verify(approvalService).approve(5L, "t001", null);
    }

    @Test
    @DisplayName("教师 POST /api/approvals/5/reject（带意见） → 200, code=200")
    void reject_asTeacher_returns200() throws Exception {
        when(approvalService.reject(5L, "t001", "学时不足，不予退课")).thenReturn(view(5L, "REJECTED"));
        mockMvc.perform(post("/api/approvals/5/reject")
                        .header("Authorization", "Bearer " + token("t001", "TEACHER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"学时不足，不予退课\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value("REJECTED"));
        verify(approvalService).reject(5L, "t001", "学时不足，不予退课");
    }

    @Test
    @DisplayName("学生 POST /api/approvals（提交退课申请） → 200, code=200")
    void submit_asStudent_returns200() throws Exception {
        when(approvalService.submit(eq("s001"), any())).thenReturn(view(7L, "PENDING"));
        mockMvc.perform(post("/api/approvals")
                        .header("Authorization", "Bearer " + token("s001", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"COURSE_DROP\",\"courseId\":1,\"reason\":\"时间冲突\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value("PENDING"));
    }

    // ---------- 未认证：401 ----------

    @Test
    @DisplayName("未带 token POST /api/approvals/5/approve → 401, code=401")
    void approve_withoutToken_returns401() throws Exception {
        mockMvc.perform(post("/api/approvals/5/approve"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("未登录或登录已过期"));
    }

    @Test
    @DisplayName("无效 token GET /api/approvals/pending → 401, code=401")
    void pending_withInvalidToken_returns401() throws Exception {
        mockMvc.perform(get("/api/approvals/pending").header("Authorization", "Bearer broken-token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    // ---------- 越权：两种形态并存（这正是 T-0.12 要记录的现状） ----------

    @Test
    @DisplayName("学生 GET /api/approvals/all → 403, code=403（@PreAuthorize ADMIN）")
    void all_asStudent_returns403() throws Exception {
        mockMvc.perform(get("/api/approvals/all")
                        .header("Authorization", "Bearer " + token("s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }

    @Test
    @DisplayName("学生 POST /api/approvals/5/approve（非当前审批人） → 403, code=403（T-1.9 越权语义收口）")
    void approve_studentNotApprover_returns403() throws Exception {
        // 改前 200/500 → 改后 403/403，原因：T-1.9 越权语义收口
        // （与 ApprovalService.assertCurrentApprover 的真实行为一致：
        //   ForbiddenException("无权审批该申请") → GlobalExceptionHandler → HTTP 403 + code=403）
        when(approvalService.approve(eq(5L), eq("s001"), isNull()))
                .thenThrow(new ForbiddenException("无权审批该申请"));
        mockMvc.perform(post("/api/approvals/5/approve")
                        .header("Authorization", "Bearer " + token("s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权审批该申请"));
    }

    // ---------- T-1.1 越权矩阵补格：preview/mine/history/all(管理员) 此前无任何断言 ----------

    @Test
    @DisplayName("T-1.1 管理员 GET /api/approvals/all → 200, code=200（@PreAuthorize ADMIN 放行；此前只钉过学生 403）")
    void all_asAdmin_returns200() throws Exception {
        when(approvalService.all("admin")).thenReturn(List.of(view(5L, "PENDING")));
        mockMvc.perform(get("/api/approvals/all")
                        .header("Authorization", "Bearer " + token("admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[0].id").value(5));
    }

    @Test
    @DisplayName("T-1.1 未带 token POST /api/approvals/preview → 401, code=401（preview 此前零断言）")
    void preview_withoutToken_returns401() throws Exception {
        mockMvc.perform(post("/api/approvals/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"COURSE_DROP\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    @DisplayName("T-1.1 学生 GET /api/approvals/mine → 200, code=200（我的申请，无 @PreAuthorize；此前零断言）")
    void mine_asStudent_returns200() throws Exception {
        when(approvalService.listMine(eq("s001"), isNull())).thenReturn(List.of(view(3L, "PENDING")));
        mockMvc.perform(get("/api/approvals/mine")
                        .header("Authorization", "Bearer " + token("s001", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[0].id").value(3));
    }

    @Test
    @DisplayName("T-1.1 学生 GET /api/approvals/history → 200, code=200（我已处理，无 @PreAuthorize；此前零断言）")
    void history_asStudent_returns200() throws Exception {
        when(approvalService.history("s001")).thenReturn(List.of());
        mockMvc.perform(get("/api/approvals/history")
                        .header("Authorization", "Bearer " + token("s001", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data").isEmpty());
    }
}
