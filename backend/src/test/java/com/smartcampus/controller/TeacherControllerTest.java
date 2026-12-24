package com.smartcampus.controller;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartcampus.config.SecurityConfig;
import com.smartcampus.entity.Clazz;
import com.smartcampus.entity.Course;
import com.smartcampus.entity.Teacher;
import com.smartcampus.entity.User;
import com.smartcampus.mapper.ClazzMapper;
import com.smartcampus.mapper.CourseMapper;
import com.smartcampus.mapper.UserMapper;
import com.smartcampus.security.JwtAuthenticationFilter;
import com.smartcampus.security.TokenRevokeService;
import com.smartcampus.service.TeacherService;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * TeacherController Web 层测试（真实安全链 + MockMvc，不连库）。
 *
 * <p>钉死的语义（以 2026-11-01 代码实测为准，对应 T-0.12 语义表 2.9）：
 * <ul>
 *   <li>类级 @PreAuthorize("hasRole('ADMIN')") 对全部端点生效，含 /list /page /{id} 读接口：
 *       学生/教师 → 403/403，管理员 → 200/200；</li>
 *   <li>新增校验（工号空/姓名空/工号已存在/工号已有登录账号）→ 现状 HTTP 200 + body code=500；</li>
 *   <li>修改（教师不存在/工号不允许改）与删除（教师不存在/仍有授课或辅导员班级）→ 同为 200/500；</li>
 *   <li>未认证 → 401/401。</li>
 * </ul>
 */
@WebMvcTest(controllers = TeacherController.class, properties = {
        "jwt.secret=" + WebSecurityTestConfig.TEST_SECRET,
        "jwt.expiration=" + WebSecurityTestConfig.TEST_EXPIRATION_MS})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, WebSecurityTestConfig.class})
class TeacherControllerTest extends SecurityWebTestSupport {

    @Autowired
    private MockMvc mockMvc;

    /** 真实 BCrypt（来自 SecurityConfig），用于核对新增教师时同步开通的登录账号默认密码 */
    @Autowired
    private PasswordEncoder passwordEncoder;

    @MockBean
    private TeacherService teacherService;

    @MockBean
    private CourseMapper courseMapper;

    @MockBean
    private ClazzMapper clazzMapper;

    @MockBean
    private UserMapper userMapper;

    @MockBean
    private TokenRevokeService tokenRevokeService;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        // 控制器在 save/update/delete 里直接构造 LambdaQueryWrapper 并按方法引用取列名，
        // MP 3.5.5 解析依赖 TableInfo 缓存；切片环境没有 MP 启动流程，手工注册（不触库）。
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Teacher.class);
        TableInfoHelper.initTableInfo(assistant, User.class);
        TableInfoHelper.initTableInfo(assistant, Course.class);
        TableInfoHelper.initTableInfo(assistant, Clazz.class);
    }

    // ---------- 类级 @PreAuthorize("hasRole('ADMIN')")：读接口同样拦截 ----------

    @Test
    @DisplayName("管理员 GET /api/teacher/list → 200, code=200")
    void list_asAdmin_returns200() throws Exception {
        when(teacherService.list()).thenReturn(List.of(teacher(5L, "t001", "陈老师")));

        mockMvc.perform(get("/api/teacher/list").header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[0].teacherNo").value("t001"))
                .andExpect(jsonPath("$.data[0].name").value("陈老师"));
    }

    @Test
    @DisplayName("学生 GET /api/teacher/list → 403, code=403（类级 @PreAuthorize 对读接口同样生效）")
    void list_asStudent_returns403() throws Exception {
        mockMvc.perform(get("/api/teacher/list").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        verifyNoInteractions(teacherService);
    }

    @Test
    @DisplayName("教师 GET /api/teacher/5 → 403, code=403（类级 @PreAuthorize 仅 ADMIN）")
    void getById_asTeacher_returns403() throws Exception {
        mockMvc.perform(get("/api/teacher/5").header("Authorization", bearer(9L, "t001", "TEACHER")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        verifyNoInteractions(teacherService);
    }

    // ---------- T-1.1 越权矩阵补格：page/save/update/delete 四端点此前无端点级 403 断言 ----------

    @Test
    @DisplayName("T-1.1 学生 GET /api/teacher/page → 403, code=403（page 此前零断言）")
    void page_asStudent_returns403() throws Exception {
        mockMvc.perform(get("/api/teacher/page").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    @DisplayName("T-1.1 学生 POST /api/teacher → 403, code=403（新增教师仅 ADMIN）")
    void save_asStudent_returns403() throws Exception {
        mockMvc.perform(post("/api/teacher")
                        .header("Authorization", bearer(1L, "s001", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"teacherNo\":\"t999\",\"name\":\"王老师\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    @DisplayName("T-1.1 学生 PUT /api/teacher → 403, code=403（修改教师仅 ADMIN）")
    void update_asStudent_returns403() throws Exception {
        mockMvc.perform(put("/api/teacher")
                        .header("Authorization", bearer(1L, "s001", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":5,\"name\":\"王老师\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    @DisplayName("T-1.1 学生 DELETE /api/teacher/5 → 403, code=403（删除教师仅 ADMIN）")
    void delete_asStudent_returns403() throws Exception {
        mockMvc.perform(delete("/api/teacher/5").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    // ---------- 新增 POST /api/teacher ----------

    @Test
    @DisplayName("管理员新增教师（合法） → 200, code=200，并同步开通 TEACHER 登录账号（默认密码 123456 已加密）")
    void save_valid_asAdmin_createsTeacherAndAccount() throws Exception {
        when(teacherService.count(any())).thenReturn(0L); // 工号无重复（selectOne 查登录账号默认 null）

        mockMvc.perform(post("/api/teacher")
                        .header("Authorization", bearer(100L, "admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"teacherNo\":\"t100\",\"name\":\"陈老师\",\"title\":\"副教授\",\"departmentId\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.message").value("success"));

        ArgumentCaptor<Teacher> teacherCaptor = ArgumentCaptor.forClass(Teacher.class);
        verify(teacherService).save(teacherCaptor.capture());
        assertEquals("t100", teacherCaptor.getValue().getTeacherNo());
        assertEquals("陈老师", teacherCaptor.getValue().getName());

        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).insert(userCaptor.capture());
        User account = userCaptor.getValue();
        assertEquals("t100", account.getUsername());
        assertEquals("陈老师", account.getRealName());
        assertEquals("TEACHER", account.getRole());
        assertEquals(1, account.getStatus());
        assertTrue(passwordEncoder.matches("123456", account.getPassword()),
                "新增教师同步开通账号的默认密码应为 123456（BCrypt 加密存储）");
    }

    @Test
    @DisplayName("管理员新增教师缺工号 → HTTP 200, code=500（既有约定：业务校验错误走 200/500）")
    void save_blankTeacherNo_http200WithCode500() throws Exception {
        mockMvc.perform(post("/api/teacher")
                        .header("Authorization", bearer(100L, "admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"陈老师\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("工号不能为空"));

        verify(teacherService, never()).save(any());
        verify(userMapper, never()).insert(any());
    }

    @Test
    @DisplayName("管理员新增教师缺姓名 → HTTP 200, code=500（姓名不能为空）")
    void save_blankName_http200WithCode500() throws Exception {
        mockMvc.perform(post("/api/teacher")
                        .header("Authorization", bearer(100L, "admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"teacherNo\":\"t100\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("姓名不能为空"));

        verify(teacherService, never()).save(any());
    }

    @Test
    @DisplayName("管理员新增教师工号已存在 → HTTP 200, code=500，不落库")
    void save_duplicateTeacherNo_http200WithCode500() throws Exception {
        when(teacherService.count(any())).thenReturn(1L);

        mockMvc.perform(post("/api/teacher")
                        .header("Authorization", bearer(100L, "admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"teacherNo\":\"t001\",\"name\":\"陈老师\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("工号已存在"));

        verify(teacherService, never()).save(any());
        verify(userMapper, never()).insert(any());
    }

    @Test
    @DisplayName("管理员新增教师但工号已有登录账号 → HTTP 200, code=500，不落库")
    void save_teacherNoTakenByLoginAccount_http200WithCode500() throws Exception {
        when(teacherService.count(any())).thenReturn(0L);
        when(userMapper.selectOne(any())).thenReturn(user(7L, "t001", "TEACHER"));

        mockMvc.perform(post("/api/teacher")
                        .header("Authorization", bearer(100L, "admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"teacherNo\":\"t001\",\"name\":\"陈老师\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("该工号已有登录账号，请检查是否重复"));

        verify(teacherService, never()).save(any());
        verify(userMapper, never()).insert(any());
    }

    // ---------- 修改 PUT /api/teacher ----------

    @Test
    @DisplayName("管理员修改教师工号 → HTTP 200, code=500（工号是登录账号，不允许直接修改）")
    void update_changeTeacherNo_http200WithCode500() throws Exception {
        when(teacherService.getById(5L)).thenReturn(teacher(5L, "t001", "陈老师"));

        mockMvc.perform(put("/api/teacher")
                        .header("Authorization", bearer(100L, "admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":5,\"teacherNo\":\"t999\",\"name\":\"陈老师\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("工号是登录账号，不允许直接修改"));

        verify(teacherService, never()).updateById(any());
    }

    @Test
    @DisplayName("管理员修改不存在的教师 → HTTP 200, code=500（教师不存在）")
    void update_nonexistentTeacher_http200WithCode500() throws Exception {
        when(teacherService.getById(99L)).thenReturn(null);

        mockMvc.perform(put("/api/teacher")
                        .header("Authorization", bearer(100L, "admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":99,\"name\":\"新名字\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("教师不存在"));

        verify(teacherService, never()).updateById(any());
    }

    @Test
    @DisplayName("管理员修改教师姓名（合法） → 200, code=200，并同步更新登录账号 realName")
    void update_changeName_asAdmin_updatesAccountRealName() throws Exception {
        when(teacherService.getById(5L)).thenReturn(teacher(5L, "t001", "旧名字"));

        mockMvc.perform(put("/api/teacher")
                        .header("Authorization", bearer(100L, "admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":5,\"name\":\"新名字\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        ArgumentCaptor<Teacher> captor = ArgumentCaptor.forClass(Teacher.class);
        verify(teacherService).updateById(captor.capture());
        assertEquals(5L, captor.getValue().getId());
        assertEquals("新名字", captor.getValue().getName());
        verify(userMapper).update(isNull(), any());
    }

    // ---------- 删除 DELETE /api/teacher/{id} ----------

    @Test
    @DisplayName("管理员删除仍有授课课程的教师 → HTTP 200, code=500，不执行删除")
    void delete_withCourses_http200WithCode500() throws Exception {
        when(teacherService.getById(5L)).thenReturn(teacher(5L, "t001", "陈老师"));
        when(courseMapper.selectCount(any())).thenReturn(2L);
        when(clazzMapper.selectCount(any())).thenReturn(0L);

        mockMvc.perform(delete("/api/teacher/5").header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("该教师仍有授课课程或担任班级辅导员，不能删除"));

        verify(teacherService, never()).removeById(anyLong());
        verify(userMapper, never()).delete(any());
    }

    @Test
    @DisplayName("管理员删除仅担任辅导员班级的教师 → HTTP 200, code=500（冲突条件的另一分支）")
    void delete_withCounselorClassOnly_http200WithCode500() throws Exception {
        when(teacherService.getById(5L)).thenReturn(teacher(5L, "t001", "陈老师"));
        when(courseMapper.selectCount(any())).thenReturn(0L);
        when(clazzMapper.selectCount(any())).thenReturn(1L);

        mockMvc.perform(delete("/api/teacher/5").header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("该教师仍有授课课程或担任班级辅导员，不能删除"));

        verify(teacherService, never()).removeById(anyLong());
    }

    @Test
    @DisplayName("管理员删除无授课无辅导班的教师 → 200, code=200，并同步删除登录账号")
    void delete_cleanTeacher_removesTeacherAndAccount() throws Exception {
        when(teacherService.getById(5L)).thenReturn(teacher(5L, "t001", "陈老师"));
        when(courseMapper.selectCount(any())).thenReturn(0L);
        when(clazzMapper.selectCount(any())).thenReturn(0L);

        mockMvc.perform(delete("/api/teacher/5").header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        verify(teacherService).removeById(5L);
        verify(userMapper).delete(any());
    }

    @Test
    @DisplayName("未带 token POST /api/teacher → 401, code=401（entryPoint）")
    void save_withoutToken_returns401() throws Exception {
        mockMvc.perform(post("/api/teacher")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"teacherNo\":\"t100\",\"name\":\"陈老师\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("未登录或登录已过期"));

        verifyNoInteractions(teacherService, userMapper, courseMapper, clazzMapper);
    }

    // ---------- fixtures ----------

    private static Teacher teacher(Long id, String teacherNo, String name) {
        Teacher t = new Teacher();
        t.setId(id);
        t.setTeacherNo(teacherNo);
        t.setName(name);
        return t;
    }

    private static User user(Long id, String username, String role) {
        User u = new User();
        u.setId(id);
        u.setUsername(username);
        u.setRealName(username);
        u.setRole(role);
        u.setStatus(1);
        return u;
    }
}
