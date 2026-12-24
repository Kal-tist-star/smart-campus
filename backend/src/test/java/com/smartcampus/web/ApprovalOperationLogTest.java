package com.smartcampus.web;

import com.smartcampus.annotation.OperationLog;
import com.smartcampus.aspect.OperationLogAspect;
import com.smartcampus.config.SecurityConfig;
import com.smartcampus.controller.ApprovalController;
import com.smartcampus.dto.ApprovalView;
import com.smartcampus.mapper.OperationLogMapper;
import com.smartcampus.security.JwtAuthenticationFilter;
import com.smartcampus.security.TokenRevokeService;
import com.smartcampus.service.ApprovalService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.aop.AopAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.lang.reflect.Method;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 审批写端点操作留痕（T-1.5）。
 *
 * <p><b>背景</b>：改造前 ApprovalController 的 submit/approve/reject/cancel 全部没有
 * @OperationLog，而 AI 确认退课走「approve → CourseDropHandler → dropCourse」，
 * 不经过带 @OperationLog("退课") 的 SelectionController.drop 端点——AI 路径退课
 * 只留 ai_chat_log、operation_log 零落痕，与方案 T7「两条路径都产生退课记录」不符。
 * 修复：四个写端点补 @OperationLog（读/预览端点不留痕），本类验证真实切面确实落库。
 *
 * <p><b>装配模式</b>与 {@link AiConfirmedDropExecutionTest} 一致：@WebMvcTest 切片默认
 * 不装配 AOP，需 {@code @Import(AopAutoConfiguration.class, OperationLogAspect.class)}
 * 让 @Around("@annotation(operationLog)") 生效；OperationLogMapper @MockBean 断言落痕。
 *
 * <p><b>断言来源（单一事实来源）</b>：operation 值通过反射从 ApprovalController 各端点的
 * @OperationLog 注解读取，测试里没有第二份硬编码操作名——注解被摘掉（回退自查 D3）
 * 或值被改动时，本类直接红。
 *
 * <p><b>留痕语义</b>：切面在 joinPoint.proceed() 成功之后才写日志，业务异常（如 403 越权）
 * 不产生 operation_log 记录，与手动端点行为一致。
 *
 * <p><b>断言纪律</b>：(HTTP, body.code) 二元组写死；username/method/params 与切面实现逐字段核对。
 */
// MapperFactoryBean 泄漏由基类上的 LazyMyBatisMappersInitializer 中和；jwt.* 走测试 properties
@WebMvcTest(controllers = ApprovalController.class, properties = {
        "jwt.secret=" + WebSecurityTestConfig.TEST_SECRET,
        "jwt.expiration=" + WebSecurityTestConfig.TEST_EXPIRATION_MS})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, WebSecurityTestConfig.class,
        OperationLogAspect.class, AopAutoConfiguration.class})
class ApprovalOperationLogTest extends SecurityWebTestSupport {
    @MockBean private com.smartcampus.service.ApprovalAiService approvalAiService;


    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private ApprovalService approvalService;

    @MockBean
    private TokenRevokeService tokenRevokeService;

    @MockBean
    private OperationLogMapper operationLogMapper;

    // ---------- 单一事实来源：operation 值从 ApprovalController 的 @OperationLog 注解读取 ----------

    /** ApprovalController.<methodName> 上的 @OperationLog value；注解缺失即抛错变红（D3 回退自查依赖） */
    private static String operationOf(String methodName) {
        for (Method m : ApprovalController.class.getDeclaredMethods()) {
            if (!m.getName().equals(methodName)) {
                continue;
            }
            OperationLog log = m.getAnnotation(OperationLog.class);
            if (log == null) {
                throw new IllegalStateException("ApprovalController." + methodName
                        + " 缺少 @OperationLog（审批写端点留痕被回退？）");
            }
            return log.value();
        }
        throw new IllegalStateException("ApprovalController 未找到方法 " + methodName);
    }

    private static ApprovalView view(long id, String status) {
        ApprovalView v = new ApprovalView();
        v.setId(id);
        v.setStatus(status);
        return v;
    }

    @Test
    @DisplayName("学生 POST /api/approvals 提交成功 → operation_log 落一条「提交审批」记录（真实切面）")
    void submit_success_writesOperationLog() throws Exception {
        when(approvalService.submit(eq("s001"), any())).thenReturn(view(7L, "PENDING"));
        mockMvc.perform(post("/api/approvals")
                        .header("Authorization", bearer(2L, "s001", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"COURSE_DROP\",\"courseId\":1,\"reason\":\"时间冲突\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        verify(operationLogMapper, times(1)).insert(argThat(log ->
                operationOf("submit").equals(log.getOperation())
                        && "s001".equals(log.getUsername())
                        && log.getMethod().equals(ApprovalController.class.getName() + ".submit")
                        && log.getParams().contains("COURSE_DROP")
                        && !log.getParams().contains("时间冲突")));
    }

    @Test
    @DisplayName("教师 POST /api/approvals/5/approve 成功 → operation_log 落一条「审批通过」记录（真实切面）")
    void approve_success_writesOperationLog() throws Exception {
        when(approvalService.approve(5L, "t001", null)).thenReturn(view(5L, "APPROVED"));
        mockMvc.perform(post("/api/approvals/5/approve")
                        .header("Authorization", bearer(3L, "t001", "TEACHER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        // 无请求体时切面记录的 params 为 [5, null, ...]
        verify(operationLogMapper, times(1)).insert(argThat(log ->
                operationOf("approve").equals(log.getOperation())
                        && "t001".equals(log.getUsername())
                        && log.getMethod().equals(ApprovalController.class.getName() + ".approve")
                        && log.getParams().startsWith("[5,")));
    }

    @Test
    @DisplayName("教师 POST /api/approvals/5/reject 成功 → operation_log 落一条「审批拒绝」记录（真实切面）")
    void reject_success_writesOperationLog() throws Exception {
        when(approvalService.reject(5L, "t001", "学时不足，不予退课"))
                .thenReturn(view(5L, "REJECTED"));
        mockMvc.perform(post("/api/approvals/5/reject")
                        .header("Authorization", bearer(3L, "t001", "TEACHER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"学时不足，不予退课\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        verify(operationLogMapper, times(1)).insert(argThat(log ->
                operationOf("reject").equals(log.getOperation())
                        && "t001".equals(log.getUsername())
                        && log.getMethod().equals(ApprovalController.class.getName() + ".reject")
                        && log.getParams().contains("5")
                        && !log.getParams().contains("学时不足，不予退课")));
    }

    @Test
    @DisplayName("学生 POST /api/approvals/3/cancel 撤回成功 → operation_log 落一条「撤回申请」记录（真实切面）")
    void cancel_success_writesOperationLog() throws Exception {
        when(approvalService.cancel(3L, "s001")).thenReturn(view(3L, "CANCELLED"));
        mockMvc.perform(post("/api/approvals/3/cancel")
                        .header("Authorization", bearer(2L, "s001", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        verify(operationLogMapper, times(1)).insert(argThat(log ->
                operationOf("cancel").equals(log.getOperation())
                        && "s001".equals(log.getUsername())
                        && log.getMethod().equals(ApprovalController.class.getName() + ".cancel")
                        && log.getParams().startsWith("[3,")));
    }
}
