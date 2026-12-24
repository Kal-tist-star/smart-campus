package com.smartcampus.controller;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartcampus.config.SecurityConfig;
import com.smartcampus.entity.User;
import com.smartcampus.mapper.UserMapper;
import com.smartcampus.security.JwtAuthenticationFilter;
import com.smartcampus.security.TokenRevokeService;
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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * UserController Web 层测试（真实安全链 + MockMvc，不连库）。
 *
 * <p>钉死的语义（以 2026-11-01 代码实测为准，对应 T-0.12 语义表 2.2）：
 * <ul>
 *   <li>/info 无 @PreAuthorize：全部登录角色 200/200；user 表查得到 → realName/role 取自表；
 *       查不到 → 回退认证信息（realName=username、role 空串），不报错；</li>
 *   <li>/admin @PreAuthorize("hasRole('ADMIN')")：管理员 200/200，学生/教师 → 403/403；</li>
 *   <li>未认证 → 401/401。</li>
 * </ul>
 */
@WebMvcTest(controllers = UserController.class, properties = {
        "jwt.secret=" + WebSecurityTestConfig.TEST_SECRET,
        "jwt.expiration=" + WebSecurityTestConfig.TEST_EXPIRATION_MS})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, WebSecurityTestConfig.class})
class UserControllerTest extends SecurityWebTestSupport {
    @MockBean private com.smartcampus.mapper.StudentMapper studentMapper;
    @MockBean private com.smartcampus.mapper.TeacherMapper teacherMapper;
    @MockBean private com.smartcampus.mapper.ClazzMapper clazzMapper;
    @MockBean private com.smartcampus.mapper.MajorMapper majorMapper;
    @MockBean private com.smartcampus.mapper.DepartmentMapper departmentMapper;


    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private UserMapper userMapper;

    @MockBean
    private TokenRevokeService tokenRevokeService;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        // info() 里按方法引用构造 LambdaQueryWrapper，MP 3.5.5 解析依赖 TableInfo 缓存
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, User.class);
    }

    // ---------- GET /api/user/info：全角色可读 ----------

    @Test
    @DisplayName("学生 GET /api/user/info → 200, code=200，realName/role 取自 user 表")
    void info_asStudent_returnsProfileFromUserTable() throws Exception {
        when(userMapper.selectOne(any())).thenReturn(user(1L, "s001", "张三", "STUDENT"));

        mockMvc.perform(get("/api/user/info").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.username").value("s001"))
                .andExpect(jsonPath("$.data.realName").value("张三"))
                .andExpect(jsonPath("$.data.role").value("STUDENT"))
                .andExpect(jsonPath("$.data.authorities[0].authority").value("ROLE_STUDENT"));

        verify(userMapper).selectOne(any());
    }

    @Test
    @DisplayName("GET /api/user/info：user 表查不到 → 200, code=200，回退展示认证信息（realName=username、role 空串）")
    void info_userMissingInTable_fallsBackToAuthenticationInfo() throws Exception {
        // 未 stub selectOne（默认 null）：controller 不报错，直接用认证信息兜底
        mockMvc.perform(get("/api/user/info").header("Authorization", bearer(2L, "ghost", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.username").value("ghost"))
                .andExpect(jsonPath("$.data.realName").value("ghost"))
                .andExpect(jsonPath("$.data.role").value(""));
    }

    @Test
    @DisplayName("未带 token GET /api/user/info → 401, code=401")
    void info_withoutToken_returns401() throws Exception {
        mockMvc.perform(get("/api/user/info"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("未登录或登录已过期"));

        verifyNoInteractions(userMapper);
    }

    // ---------- GET /api/user/admin：@PreAuthorize("hasRole('ADMIN')") ----------

    @Test
    @DisplayName("管理员 GET /api/user/admin → 200, code=200")
    void admin_asAdmin_returns200() throws Exception {
        mockMvc.perform(get("/api/user/admin").header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data").value("管理员权限验证通过"));
    }

    @Test
    @DisplayName("学生 GET /api/user/admin → 403, code=403（@PreAuthorize 拒绝）")
    void admin_asStudent_returns403() throws Exception {
        mockMvc.perform(get("/api/user/admin").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }

    @Test
    @DisplayName("教师 GET /api/user/admin → 403, code=403")
    void admin_asTeacher_returns403() throws Exception {
        mockMvc.perform(get("/api/user/admin").header("Authorization", bearer(9L, "t001", "TEACHER")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    @DisplayName("未带 token GET /api/user/admin → 401, code=401（未认证走 entryPoint 而非 403）")
    void admin_withoutToken_returns401() throws Exception {
        mockMvc.perform(get("/api/user/admin"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("未登录或登录已过期"));
    }

    // ---------- fixtures ----------

    private static User user(Long id, String username, String realName, String role) {
        User u = new User();
        u.setId(id);
        u.setUsername(username);
        u.setRealName(realName);
        u.setRole(role);
        u.setStatus(1);
        return u;
    }
}
