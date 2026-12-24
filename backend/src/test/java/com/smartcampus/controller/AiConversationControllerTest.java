package com.smartcampus.controller;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartcampus.config.SecurityConfig;
import com.smartcampus.entity.AiConversation;
import com.smartcampus.entity.AiMessage;
import com.smartcampus.mapper.AiConversationMapper;
import com.smartcampus.mapper.AiMessageMapper;
import com.smartcampus.security.JwtAuthenticationFilter;
import com.smartcampus.security.TokenRevokeService;
import com.smartcampus.service.AiConversationService;
import com.smartcampus.web.SecurityWebTestSupport;
import com.smartcampus.web.WebSecurityTestConfig;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * AiConversationController 的 Web 层测试（真实安全链 + MockMvc，不连库）。
 *
 * <p>装配说明：会话归属校验（requireOwned）与软删除判定都在 {@link AiConversationService}
 * 内，因此直接引入真实 Service（@MockBean 两个 Mapper），让「跨用户/已删除/不存在」
 * 三种形态走真代码而不是替身。
 *
 * <p>钉死的语义（2026-11-02 T-1.9 越权语义收口后）：
 * <ul>
 *   <li>五个端点均无 @PreAuthorize，任何登录角色可管理自己的会话；</li>
 *   <li>跨用户访问他人会话 → HTTP 403 + code=403（{@code ForbiddenException}）；</li>
 *   <li>不存在 / 已软删除 → HTTP 404 + code=404（{@code NotFoundException}）；
 *       已删除也用 404，避免向调用方暴露该 id 曾经存在；</li>
 *   <li>改会话名标题为空 → HTTP 200 + code=500（校验错误非 400，既有约定）；</li>
 *   <li>未认证 → HTTP 401 + code=401。</li>
 * </ul>
 *
 * <p>改前（2026-11-01 固化）：三种形态共用一条裸 RuntimeException「会话不存在或无权访问」→
 * HTTP 200 + code=500，越权与不存在混为一谈。改后若把 {@code ForbiddenException}/{@code NotFoundException}
 * 退回 RuntimeException，本类四个用例会红。
 */
@WebMvcTest(controllers = AiConversationController.class, properties = {
        "jwt.secret=" + WebSecurityTestConfig.TEST_SECRET,
        "jwt.expiration=" + WebSecurityTestConfig.TEST_EXPIRATION_MS})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, WebSecurityTestConfig.class,
        AiConversationService.class})
class AiConversationControllerTest extends SecurityWebTestSupport {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private AiConversationMapper conversationMapper;

    @MockBean
    private AiMessageMapper messageMapper;

    @MockBean
    private TokenRevokeService tokenRevokeService;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        // Service 的 list() 构造 LambdaQueryWrapper、rename/delete 构造 LambdaUpdateWrapper；
        // MP 3.5.5 解析方法引用列名依赖 TableInfo 缓存，手工注册（不触库）。
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, AiConversation.class);
        TableInfoHelper.initTableInfo(assistant, AiMessage.class);
    }

    // ---------- 正常路：本人会话 CRUD ----------

    @Test
    @DisplayName("学生 GET /api/ai/conversations → 200, code=200（按登录名过滤，Service 真代码）")
    void list_asStudent_returns200() throws Exception {
        when(conversationMapper.selectList(any())).thenReturn(List.of(conversation(5L, "s001", "高数答疑", 0)));

        mockMvc.perform(get("/api/ai/conversations").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[0].id").value(5))
                .andExpect(jsonPath("$.data[0].title").value("高数答疑"));
    }

    @Test
    @DisplayName("学生 POST /api/ai/conversations → 200, code=200，标题回显")
    void create_asStudent_returns200() throws Exception {
        when(conversationMapper.insert(any(AiConversation.class))).thenReturn(1);

        mockMvc.perform(post("/api/ai/conversations")
                        .header("Authorization", bearer(1L, "s001", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"选课咨询\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.title").value("选课咨询"));
    }

    @Test
    @DisplayName("教师 GET /api/ai/conversations/5/messages（本人会话）→ 200, code=200")
    void messages_ownConversation_returns200() throws Exception {
        when(conversationMapper.selectById(5L)).thenReturn(conversation(5L, "t001", "答疑", 0));
        when(messageMapper.selectList(any())).thenReturn(List.of());

        mockMvc.perform(get("/api/ai/conversations/5/messages")
                        .header("Authorization", bearer(9L, "t001", "TEACHER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data").isArray());
    }

    @Test
    @DisplayName("学生 PATCH /api/ai/conversations/5（本人会话）→ 200, code=200")
    void rename_ownConversation_returns200() throws Exception {
        when(conversationMapper.selectById(5L)).thenReturn(conversation(5L, "s001", "旧标题", 0));
        when(conversationMapper.update(isNull(), any())).thenReturn(1);

        mockMvc.perform(patch("/api/ai/conversations/5")
                        .header("Authorization", bearer(1L, "s001", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"新标题\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        verify(conversationMapper).update(isNull(), any());
    }

    @Test
    @DisplayName("学生 DELETE /api/ai/conversations/5（本人会话）→ 200, code=200（软删除）")
    void delete_ownConversation_returns200() throws Exception {
        when(conversationMapper.selectById(5L)).thenReturn(conversation(5L, "s001", "旧标题", 0));
        when(conversationMapper.update(isNull(), any())).thenReturn(1);

        mockMvc.perform(delete("/api/ai/conversations/5")
                        .header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        verify(conversationMapper).update(isNull(), any());
    }

    // ---------- 越权 → 403；不存在/已删除 → 404（T-1.9 语义收口） ----------

    @Test
    @DisplayName("学生读他人会话消息 → HTTP 403, code=403（ForbiddenException）")
    void messages_otherUsersConversation_http403() throws Exception {
        when(conversationMapper.selectById(5L)).thenReturn(conversation(5L, "t_wang", "他人会话", 0));

        mockMvc.perform(get("/api/ai/conversations/5/messages")
                        .header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权访问他人会话"));
    }

    @Test
    @DisplayName("学生读已删除会话 → HTTP 404, code=404（软删除等同不存在，不暴露曾存在）")
    void messages_deletedConversation_http404() throws Exception {
        when(conversationMapper.selectById(5L)).thenReturn(conversation(5L, "s001", "已删除", 1));

        mockMvc.perform(get("/api/ai/conversations/5/messages")
                        .header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404))
                .andExpect(jsonPath("$.message").value("会话不存在"));
    }

    @Test
    @DisplayName("学生改他人会话名 → HTTP 403, code=403（越权形态）")
    void rename_otherUsersConversation_http403() throws Exception {
        when(conversationMapper.selectById(5L)).thenReturn(conversation(5L, "t_wang", "他人会话", 0));

        mockMvc.perform(patch("/api/ai/conversations/5")
                        .header("Authorization", bearer(1L, "s001", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"篡改\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权访问他人会话"));

        // 越权路径不得落库
        verify(conversationMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("学生删除不存在的会话 → HTTP 404, code=404（不存在与越权已分离）")
    void delete_missingConversation_http404() throws Exception {
        when(conversationMapper.selectById(99L)).thenReturn(null);

        mockMvc.perform(delete("/api/ai/conversations/99")
                        .header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404))
                .andExpect(jsonPath("$.message").value("会话不存在"));
    }

    @Test
    @DisplayName("学生删除他人会话 → HTTP 403, code=403，且不触发软删除写操作")
    void delete_otherUsersConversation_http403() throws Exception {
        when(conversationMapper.selectById(5L)).thenReturn(conversation(5L, "t_wang", "他人会话", 0));

        mockMvc.perform(delete("/api/ai/conversations/5")
                        .header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        verify(conversationMapper, never()).update(any(), any());
    }

    // ---------- 业务校验：改名为空标题 ----------

    @Test
    @DisplayName("学生改名为空标题（本人会话）→ HTTP 200, code=500（校验错误非 400，既有约定）")
    void rename_blankTitle_http200Code500() throws Exception {
        when(conversationMapper.selectById(5L)).thenReturn(conversation(5L, "s001", "旧标题", 0));

        mockMvc.perform(patch("/api/ai/conversations/5")
                        .header("Authorization", bearer(1L, "s001", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"  \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("会话标题不能为空"));
    }

    // ---------- 未认证：401 ----------

    @Test
    @DisplayName("未带 token GET /api/ai/conversations → 401, code=401")
    void list_withoutToken_returns401() throws Exception {
        mockMvc.perform(get("/api/ai/conversations"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("未登录或登录已过期"));
    }

    @Test
    @DisplayName("无效 token DELETE /api/ai/conversations/5 → 401, code=401")
    void delete_invalidToken_returns401() throws Exception {
        mockMvc.perform(delete("/api/ai/conversations/5").header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    // ---------- fixtures ----------

    private static AiConversation conversation(Long id, String username, String title, int deleted) {
        AiConversation c = new AiConversation();
        c.setId(id);
        c.setUsername(username);
        c.setTitle(title);
        c.setDeleted(deleted);
        return c;
    }
}
