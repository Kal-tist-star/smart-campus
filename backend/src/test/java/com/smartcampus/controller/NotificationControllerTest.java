package com.smartcampus.controller;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartcampus.config.SecurityConfig;
import com.smartcampus.entity.Notification;
import com.smartcampus.entity.User;
import com.smartcampus.mapper.NotificationMapper;
import com.smartcampus.mapper.UserMapper;
import com.smartcampus.security.JwtAuthenticationFilter;
import com.smartcampus.security.TokenRevokeService;
import com.smartcampus.service.NotificationService;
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
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * NotificationController 的 Web 层测试（真实安全链 + MockMvc，不连库）。
 *
 * <p>装配说明：NotificationService 是包一层 Mapper 的薄 CRUD，此处直接引入真实
 * {@link NotificationService}（@MockBean 两个 Mapper），把语义表 2.12 里「标记他人通知
 * 被静默忽略」的判定（Service 内 selectOne 按 userId 过滤、查不到不更新）走真代码。
 *
 * <p>钉死的语义（以 2026-11-01 代码实测为准，对应 T-0.12 语义表 2.12）：
 * <ul>
 *   <li>四个端点均无 @PreAuthorize，任何登录角色可访问，userId 取自登录名；</li>
 *   <li>标记他人通知 → 静默忽略，HTTP 200 + code=200（幂等口径，不抛 403）；</li>
 *   <li>认证用户但 user 表无记录 → 「用户不存在」HTTP 200 + code=500（语义偏差，只固化不修）；</li>
 *   <li>未认证/无效 token → HTTP 401 + code=401。</li>
 * </ul>
 */
@WebMvcTest(controllers = NotificationController.class, properties = {
        "jwt.secret=" + WebSecurityTestConfig.TEST_SECRET,
        "jwt.expiration=" + WebSecurityTestConfig.TEST_EXPIRATION_MS})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, WebSecurityTestConfig.class,
        NotificationService.class})
class NotificationControllerTest extends SecurityWebTestSupport {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private NotificationMapper notificationMapper;

    @MockBean
    private UserMapper userMapper;

    @MockBean
    private TokenRevokeService tokenRevokeService;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        // Controller 的 userId() 构造 LambdaQueryWrapper<User>，Service 构造 Notification 的
        // Lambda 查询/更新条件；MP 3.5.5 解析方法引用列名依赖 TableInfo 缓存，手工注册（不触库）。
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, User.class);
        TableInfoHelper.initTableInfo(assistant, Notification.class);
    }

    // ---------- 正常路：全登录角色可访问（无 @PreAuthorize） ----------

    @Test
    @DisplayName("学生 GET /api/notifications → 200, code=200，按登录用户过滤")
    void list_asStudent_returns200() throws Exception {
        when(userMapper.selectOne(any())).thenReturn(user(1L, "s001"));
        when(notificationMapper.selectList(any())).thenReturn(List.of(notification(11L, "审批已通过", 1)));

        mockMvc.perform(get("/api/notifications").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[0].title").value("审批已通过"));
    }

    @Test
    @DisplayName("教师 GET /api/notifications/unread-count → 200, code=200, data=3")
    void unreadCount_asTeacher_returns200() throws Exception {
        when(userMapper.selectOne(any())).thenReturn(user(9L, "t001"));
        when(notificationMapper.selectCount(any())).thenReturn(3L);

        mockMvc.perform(get("/api/notifications/unread-count")
                        .header("Authorization", bearer(9L, "t001", "TEACHER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data").value(3));
    }

    // ---------- POST /{id}/read：标记他人通知被静默忽略（不报错，幂等） ----------

    @Test
    @DisplayName("学生标记不属于自己的通知 → 200, code=200，且不产生任何更新（静默忽略）")
    void read_othersNotification_silentlyIgnored_http200() throws Exception {
        when(userMapper.selectOne(any())).thenReturn(user(1L, "s001"));
        // Service 的 selectOne 按 (id, userId) 过滤，他人的通知查不到 → 不更新、不报错
        when(notificationMapper.selectOne(any())).thenReturn(null);

        mockMvc.perform(post("/api/notifications/5/read")
                        .header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        verify(notificationMapper, never()).updateById(any(Notification.class));
    }

    @Test
    @DisplayName("学生标记本人未读通知 → 200, code=200，isRead 置 1")
    void read_ownUnreadNotification_marksRead_http200() throws Exception {
        when(userMapper.selectOne(any())).thenReturn(user(1L, "s001"));
        when(notificationMapper.selectOne(any())).thenReturn(notification(5L, "选课成功", 0));

        mockMvc.perform(post("/api/notifications/5/read")
                        .header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        verify(notificationMapper).updateById(any(Notification.class));
    }

    @Test
    @DisplayName("学生 POST /api/notifications/read-all → 200, code=200")
    void readAll_asStudent_returns200() throws Exception {
        when(userMapper.selectOne(any())).thenReturn(user(1L, "s001"));
        when(notificationMapper.update(isNull(), any())).thenReturn(4);

        mockMvc.perform(post("/api/notifications/read-all")
                        .header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    // ---------- 边缘：认证用户但 user 表无记录 → 200/500（语义偏差，只固化不修） ----------

    @Test
    @DisplayName("登录账号在 user 表无记录 GET /api/notifications → HTTP 200, code=500（用户不存在，语义偏差）")
    void list_userRecordMissing_http200Code500() throws Exception {
        when(userMapper.selectOne(any())).thenReturn(null);

        mockMvc.perform(get("/api/notifications").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("用户不存在"));
    }

    // ---------- 未认证：401 ----------

    @Test
    @DisplayName("未带 token GET /api/notifications → 401, code=401")
    void list_withoutToken_returns401() throws Exception {
        mockMvc.perform(get("/api/notifications"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("未登录或登录已过期"));
    }

    @Test
    @DisplayName("无效 token POST /api/notifications/read-all → 401, code=401")
    void readAll_invalidToken_returns401() throws Exception {
        mockMvc.perform(post("/api/notifications/read-all").header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    // ---------- fixtures ----------

    private static User user(Long id, String username) {
        User u = new User();
        u.setId(id);
        u.setUsername(username);
        return u;
    }

    private static Notification notification(Long id, String title, int isRead) {
        Notification n = new Notification();
        n.setId(id);
        n.setUserId(1L);
        n.setTitle(title);
        n.setIsRead(isRead);
        return n;
    }
}
