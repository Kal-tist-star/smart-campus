package com.smartcampus.controller;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.smartcampus.config.SecurityConfig;
import com.smartcampus.entity.Notice;
import com.smartcampus.entity.User;
import com.smartcampus.mapper.UserMapper;
import com.smartcampus.security.JwtAuthenticationFilter;
import com.smartcampus.security.TokenRevokeService;
import com.smartcampus.service.KbService;
import com.smartcampus.service.NoticeService;
import com.smartcampus.web.SecurityWebTestSupport;
import com.smartcampus.web.WebSecurityTestConfig;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * NoticeController 的 Web 层测试（真实安全链 + MockMvc，不连库）。
 *
 * <p>钉死的语义（以 2026-11-01 代码实测为准，对应 T-0.12 语义表 2.11；
 * 2026-11-02 起受众外口径经 T-1.9 越权语义收口改为 403/403）：
 * <ul>
 *   <li>公告读接口无 @PreAuthorize，全登录角色可访问；列表/分页按受众过滤（查询层）；</li>
 *   <li>GET /{id}：受众外 → HTTP 403 + code=403（T-1.9 收口，改前为 200/500 裸 RuntimeException）；
 *       不存在 → HTTP 200 + code=200 + data:null（T-0.12 既有口径，保持不动）；</li>
 *   <li>写操作（发布公告/修改/删除）@PreAuthorize("hasRole('ADMIN')") → 学生/教师 403/403；</li>
 *   <li>管理员发布缺标题/对象取值非法 → HTTP 200 + code=500（既有约定，校验错误非 400）；</li>
 *   <li>未认证/无效 token → HTTP 401 + code=401。</li>
 * </ul>
 */
// MapperFactoryBean 泄漏由基类上的 LazyMyBatisMappersInitializer 中和（测试全程不触库）；
// jwt.* 走测试 properties，否则 @Value 会注回 application.yml 的生产密钥（见 WebSecurityTestConfig 踩坑记录）
@WebMvcTest(controllers = NoticeController.class, properties = {
        "jwt.secret=" + WebSecurityTestConfig.TEST_SECRET,
        "jwt.expiration=" + WebSecurityTestConfig.TEST_EXPIRATION_MS})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, WebSecurityTestConfig.class})
class NoticeControllerTest extends SecurityWebTestSupport {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private NoticeService noticeService;

    @MockBean
    private UserMapper userMapper;

    @MockBean
    private TokenRevokeService tokenRevokeService;

    /** 写路径会同步知识库索引；切片里不触发真实向量化 */
    @MockBean
    private KbService kbService;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        // list/page 在 Controller 内直接构造 LambdaQueryWrapper 并 orderByDesc(Notice::getId)，
        // save 里构造 LambdaQueryWrapper<User>；MP 3.5.5 解析方法引用列名依赖 TableInfo 缓存，
        // 切片环境没有 MP 启动流程，手工注册（不触库）。
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Notice.class);
        TableInfoHelper.initTableInfo(assistant, User.class);
    }

    // ---------- 正常路：读接口全角色开放（无 @PreAuthorize），受众过滤在查询层 ----------

    @Test
    @DisplayName("学生 GET /api/notice/list → 200, code=200（无 @PreAuthorize，受众过滤在查询层）")
    void list_asStudent_returns200() throws Exception {
        when(noticeService.list(any(Wrapper.class))).thenReturn(List.of(notice(1L, "开学通知", "ALL")));

        mockMvc.perform(get("/api/notice/list").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[0].title").value("开学通知"));
    }

    @Test
    @DisplayName("管理员 GET /api/notice/list → 200, code=200（管理员看全部）")
    void list_asAdmin_returns200() throws Exception {
        when(noticeService.list(any(Wrapper.class))).thenReturn(List.of(notice(2L, "教师大会", "TEACHER")));

        mockMvc.perform(get("/api/notice/list").header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[0].targetType").value("TEACHER"));
    }

    @Test
    @DisplayName("T-1.1 学生 GET /api/notice/page → 200, code=200（受众过滤在查询层；page 此前零断言）")
    void page_asStudent_returns200() throws Exception {
        Page<Notice> page = new Page<>(1, 10);
        page.setRecords(List.of(notice(1L, "开学通知", "ALL")));
        page.setTotal(1);
        when(noticeService.page(any(Page.class), any(Wrapper.class))).thenReturn(page);

        mockMvc.perform(get("/api/notice/page").param("pageNum", "1").param("pageSize", "10")
                        .header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records[0].title").value("开学通知"));
    }

    @Test
    @DisplayName("学生 GET /api/notice/{id} 受众内（STUDENT）→ 200, code=200")
    void getById_studentInAudience_returns200() throws Exception {
        when(noticeService.getById(1L)).thenReturn(notice(1L, "选课开始", "STUDENT"));

        mockMvc.perform(get("/api/notice/1").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.title").value("选课开始"));
    }

    @Test
    @DisplayName("管理员 GET /api/notice/{id} 任意受众 → 200, code=200（ADMIN 跳过受众校验）")
    void getById_adminAnyAudience_returns200() throws Exception {
        when(noticeService.getById(3L)).thenReturn(notice(3L, "教师专属", "TEACHER"));

        mockMvc.perform(get("/api/notice/3").header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    // ---------- GET /{id} 口径一：受众外 → HTTP 403 + code=403（T-1.9 越权语义收口） ----------

    @Test
    @DisplayName("学生 GET /api/notice/{id} 受众外（TEACHER 公告）→ HTTP 403, code=403（ForbiddenException）")
    void getById_studentOutOfAudience_returns403() throws Exception {
        when(noticeService.getById(3L)).thenReturn(notice(3L, "教师专属", "TEACHER"));

        mockMvc.perform(get("/api/notice/3").header("Authorization", bearer(1L, "s001", "STUDENT")))
                // 改前 200/500 → 改后 403/403，原因：T-1.9 越权语义收口
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权查看该公告"));
    }

    // ---------- GET /{id} 口径二：不存在 → HTTP 200 + code=200 + data:null（T-0.12 既有口径，保持不动） ----------

    @Test
    @DisplayName("学生 GET /api/notice/99 不存在 → HTTP 200, code=200, data:null（与受众外口径不一致）")
    void getById_missing_http200DataNull() throws Exception {
        when(noticeService.getById(99L)).thenReturn(null);

        mockMvc.perform(get("/api/notice/99").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.message").value("success"))
                .andExpect(jsonPath("$.data").value(org.hamcrest.Matchers.nullValue()));
    }

    // ---------- 写操作：@PreAuthorize("hasRole('ADMIN')") ----------

    @Test
    @DisplayName("管理员 POST /api/notice → 200, code=200，且发布人取自登录账号")
    void save_asAdmin_setsPublisher_returns200() throws Exception {
        when(userMapper.selectOne(any())).thenReturn(user(7L, "admin"));
        when(noticeService.save(any(Notice.class))).thenReturn(true);

        mockMvc.perform(post("/api/notice")
                        .header("Authorization", bearer(100L, "admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"放假通知\",\"content\":\"全体的通知\",\"targetType\":\"ALL\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        ArgumentCaptor<Notice> captor = ArgumentCaptor.forClass(Notice.class);
        verify(noticeService).save(captor.capture());
        assertThat(captor.getValue().getPublisherId()).isEqualTo(7L);
    }

    @Test
    @DisplayName("管理员发布缺标题 → HTTP 200, code=500（校验错误走 RuntimeException 兜底，既有约定）")
    void save_missingTitle_asAdmin_http200Code500() throws Exception {
        mockMvc.perform(post("/api/notice")
                        .header("Authorization", bearer(100L, "admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"没有标题\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("公告标题不能为空"));
    }

    @Test
    @DisplayName("学生 POST /api/notice → 403, code=403（发布公告仅 ADMIN）")
    void save_asStudent_returns403() throws Exception {
        mockMvc.perform(post("/api/notice")
                        .header("Authorization", bearer(1L, "s001", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"x\",\"content\":\"y\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }

    @Test
    @DisplayName("教师 PUT /api/notice → 403, code=403（修改公告仅 ADMIN）")
    void update_asTeacher_returns403() throws Exception {
        mockMvc.perform(put("/api/notice")
                        .header("Authorization", bearer(9L, "t001", "TEACHER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"title\":\"改\",\"content\":\"改\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    @DisplayName("教师 DELETE /api/notice/1 → 403, code=403（删除公告仅 ADMIN）")
    void delete_asTeacher_returns403() throws Exception {
        mockMvc.perform(delete("/api/notice/1").header("Authorization", bearer(9L, "t001", "TEACHER")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    @DisplayName("管理员 DELETE /api/notice/1 → 200, code=200")
    void delete_asAdmin_returns200() throws Exception {
        when(noticeService.removeById(1L)).thenReturn(true);

        mockMvc.perform(delete("/api/notice/1").header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    // ---------- 未认证：401 ----------

    @Test
    @DisplayName("未带 token GET /api/notice/list → 401, code=401")
    void list_withoutToken_returns401() throws Exception {
        mockMvc.perform(get("/api/notice/list"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("未登录或登录已过期"));
    }

    @Test
    @DisplayName("无效 token GET /api/notice/1 → 401, code=401")
    void getById_invalidToken_returns401() throws Exception {
        mockMvc.perform(get("/api/notice/1").header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    // ---------- fixtures ----------

    private static Notice notice(Long id, String title, String targetType) {
        Notice n = new Notice();
        n.setId(id);
        n.setTitle(title);
        n.setContent("公告内容");
        n.setTargetType(targetType);
        return n;
    }

    private static User user(Long id, String username) {
        User u = new User();
        u.setId(id);
        u.setUsername(username);
        return u;
    }
}
