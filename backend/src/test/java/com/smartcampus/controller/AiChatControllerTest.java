package com.smartcampus.controller;

import com.smartcampus.ai.DeepSeekLmClient;
import com.smartcampus.config.AiConfig;
import com.smartcampus.config.SecurityConfig;
import com.smartcampus.entity.AiConversation;
import com.smartcampus.security.JwtAuthenticationFilter;
import com.smartcampus.security.TokenRevokeService;
import com.smartcampus.service.AiChatLogService;
import com.smartcampus.service.AiChatService;
import com.smartcampus.service.AiConversationService;
import com.smartcampus.service.AiSuggestionService;
import com.smartcampus.service.AiToolService;
import com.smartcampus.service.KbService;
import com.smartcampus.web.SecurityWebTestSupport;
import com.smartcampus.web.WebSecurityTestConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * AiChatController 的 Web 层测试（真实安全链 + MockMvc，不连网、不连库）。
 *
 * <p><b>AI 链路的 mock 边界（本类的关键设计）</b>：
 * <ul>
 *   <li>真实 beans：{@link AiChatService} 与 {@link DeepSeekLmClient} 均走生产代码；
 *       {@link AiConfig} 提供真实 SSE 线程池。</li>
 *   <li>mock 的只有「配置」：deepseek.api-key 经测试 properties 置空（其余 base-url/model
 *       指向无效本地地址也到不了网络）。空 Key 时 {@code checkKey()} 在发起任何 HTTP
 *       请求<b>之前</b>抛 RuntimeException——因此「空 Key 优雅降级」分支由
 *       controller/service/client 的真实代码走通，全程零外呼。</li>
 *   <li>@MockBean 的只有持久化/外部依赖：会话存储、知识库、工具箱、问答日志。</li>
 *   <li>LLM 正常回答的 happy path 不在本类覆盖（那需要伪造大模型协议响应，属于
 *       client 层单测的职责），这里钉的是 Web 层语义。</li>
 * </ul>
 *
 * <p>钉死的语义（以 2026-11-01 代码实测为准，对应 T-0.12 语义表 2.15）：
 * <ul>
 *   <li>空 DeepSeek Key 对话 → HTTP 200 + code=500（DeepSeekLmClient.checkKey 抛
 *       RuntimeException 被 GlobalExceptionHandler 兜底），与 2026-10-30 冒烟结论一致
 *       ——「HTTP 层不 5xx 即优雅降级」；</li>
 *   <li>确定性选课入口 /course-options 不经过大模型，空 Key 下仍 200/200；</li>
 *   <li>/logs、/stats、/kb/rebuild 有 @PreAuthorize("hasRole('ADMIN')") → 非管理员 403/403；</li>
 *   <li>未认证（含 /chat/stream）→ HTTP 401 + code=401（关闭语义表 3.3 的 G4 待实测项）。</li>
 * </ul>
 */
@WebMvcTest(controllers = AiChatController.class, properties = {
        "jwt.secret=" + WebSecurityTestConfig.TEST_SECRET,
        "jwt.expiration=" + WebSecurityTestConfig.TEST_EXPIRATION_MS,
        "ai.provider=deepseek",
        "deepseek.base-url=http://127.0.0.1:9",
        "deepseek.api-key=",
        "deepseek.model=deepseek-chat"})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, WebSecurityTestConfig.class,
        AiChatService.class, DeepSeekLmClient.class, AiConfig.class})
class AiChatControllerTest extends SecurityWebTestSupport {
    @MockBean private com.smartcampus.service.LeaveAssistant leaveAssistant;
    @MockBean private com.smartcampus.service.DocumentTextExtractor documentTextExtractor;


    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private AiConversationService conversationService;

    @MockBean
    private KbService kbService;

    @MockBean
    private AiToolService aiToolService;

    @MockBean
    private AiChatLogService aiChatLogService;

    @MockBean
    private AiSuggestionService aiSuggestionService;

    @MockBean
    private TokenRevokeService tokenRevokeService;

    // ---------- 空 Key 优雅降级：真实 AiChatService + 真实 DeepSeekLmClient ----------

    @Test
    @DisplayName("学生 POST /api/ai/chat（无模型、无制度依据）→ 200，明确拒答并保留会话")
    void chat_emptyDeepSeekKey_refusesWithoutEvidenceAndPersists() throws Exception {
        stubConversation(7L);

        mockMvc.perform(post("/api/ai/chat")
                        .header("Authorization", bearer(1L, "s001", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"期末成绩什么时候出？\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.answer").value(containsString("不能替学校确认规定")));

        // 拒答本身就是可追溯结果，刷新会话不会只剩用户问题。
        verify(conversationService).saveUserMessage(eq(7L), eq("期末成绩什么时候出？"));
        verify(conversationService).saveAssistantMessage(eq(7L), contains("不能替学校确认规定"), eq(List.of()), eq(List.of()));
    }

    @Test
    @DisplayName("云端模式下，个人办理缺少本地模型时给出安全降级入口，不回退云端")
    void chatFunc_requiresLocalClientEvenWhenCloudIsConfigured() throws Exception {
        stubConversation(8L);
        when(aiToolService.getTools()).thenReturn(List.of());

        mockMvc.perform(post("/api/ai/chat/func")
                        .header("Authorization", bearer(1L, "s001", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"帮我退掉高数\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.answer").value(containsString("暂时无法生成回答")))
                .andExpect(jsonPath("$.data.answer").value(containsString("课程与选课")));
        verify(conversationService).saveAssistantMessage(eq(8L), contains("暂时无法生成回答"), eq(List.of()), eq(List.of()));
    }

    @Test
    @DisplayName("学生 POST /api/ai/course-options（空 Key）→ 200, code=200（确定性入口不经大模型）")
    void courseOptions_emptyKey_stillWorks() throws Exception {
        stubConversation(7L);
        when(aiToolService.buildCourseOptionsCard(eq("s001"), isNull()))
                .thenReturn(Map.of("cardType", "page_preview",
                        "items", List.of(Map.of("id", 1, "name", "高等数学"))));

        mockMvc.perform(post("/api/ai/course-options")
                        .header("Authorization", bearer(1L, "s001", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"我要选课\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.conversationId").value(7))
                .andExpect(jsonPath("$.data.answer").value(containsString("为你找到 1 门可选课程")))
                .andExpect(jsonPath("$.data.cards[0].cardType").value("page_preview"));
    }

    // ---------- 正常路：读接口（无 @PreAuthorize） ----------

    @Test
    @DisplayName("学生 GET /api/ai/suggestions → 200, code=200")
    void suggestions_asStudent_returns200() throws Exception {
        when(aiSuggestionService.suggestions("s001"))
                .thenReturn(List.of(Map.of("title", "查看本学期成绩")));

        mockMvc.perform(get("/api/ai/suggestions").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[0].title").value("查看本学期成绩"));
    }

    @Test
    @DisplayName("学生 GET /api/ai/logs/mine → 200, code=200（默认 limit=20）")
    void myLogs_asStudent_returns200() throws Exception {
        when(aiChatLogService.listByUser(eq("s001"), eq(20))).thenReturn(List.of());

        mockMvc.perform(get("/api/ai/logs/mine").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data").isArray());
    }

    @Test
    @DisplayName("学生 GET /api/ai/kb/status → 200, code=200")
    void kbStatus_asStudent_returns200() throws Exception {
        when(kbService.status()).thenReturn(Map.of("ready", true, "chunks", 12));

        mockMvc.perform(get("/api/ai/kb/status").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.ready").value(true));
    }

    // ---------- 越权：@PreAuthorize("hasRole('ADMIN')") 三端点 ----------

    @Test
    @DisplayName("学生 GET /api/ai/logs → 403, code=403（全部问答历史仅 ADMIN）")
    void allLogs_asStudent_returns403() throws Exception {
        mockMvc.perform(get("/api/ai/logs").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }

    @Test
    @DisplayName("管理员 GET /api/ai/logs → 200, code=200")
    void allLogs_asAdmin_returns200() throws Exception {
        when(aiChatLogService.listAll(anyInt())).thenReturn(List.of());

        mockMvc.perform(get("/api/ai/logs").header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    @DisplayName("教师 POST /api/ai/kb/rebuild → 403, code=403（重建知识库仅 ADMIN）")
    void kbRebuild_asTeacher_returns403() throws Exception {
        mockMvc.perform(post("/api/ai/kb/rebuild")
                        .header("Authorization", bearer(9L, "t001", "TEACHER")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    @DisplayName("T-1.1 学生 GET /api/ai/stats → 403, code=403（服务商统计仅 ADMIN；stats 此前零断言）")
    void stats_asStudent_returns403() throws Exception {
        mockMvc.perform(get("/api/ai/stats").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    // ---------- 未认证：401（含 /chat/stream，关闭语义表 3.3 的 G4 待实测项） ----------

    @Test
    @DisplayName("未带 token POST /api/ai/chat → 401, code=401")
    void chat_withoutToken_returns401() throws Exception {
        mockMvc.perform(post("/api/ai/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"hello\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("未登录或登录已过期"));
    }

    @Test
    @DisplayName("未带 token POST /api/ai/chat/stream → 401, code=401（安全层先于 SSE 接管）")
    void chatStream_withoutToken_returns401() throws Exception {
        mockMvc.perform(post("/api/ai/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"hello\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    @DisplayName("无效 token GET /api/ai/logs → 401, code=401")
    void allLogs_invalidToken_returns401() throws Exception {
        mockMvc.perform(get("/api/ai/logs").header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    // ---------- fixtures ----------

    private void stubConversation(long conversationId) {
        AiConversation conversation = new AiConversation();
        conversation.setId(conversationId);
        conversation.setUsername("s001");
        when(conversationService.resolveOrCreate(isNull(), eq("s001"), any()))
                .thenReturn(conversation);
        when(conversationService.loadHistory(eq(conversationId), eq("s001"), anyInt()))
                .thenReturn(List.of());
        when(kbService.search(any())).thenReturn(List.of());
    }
}
