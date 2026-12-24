package com.smartcampus.controller;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.smartcampus.config.SecurityConfig;
import com.smartcampus.entity.Selection;
import com.smartcampus.entity.Student;
import com.smartcampus.entity.User;
import com.smartcampus.mapper.SelectionMapper;
import com.smartcampus.mapper.UserMapper;
import com.smartcampus.security.JwtAuthenticationFilter;
import com.smartcampus.security.TokenRevokeService;
import com.smartcampus.service.StudentService;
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

import static org.hamcrest.Matchers.nullValue;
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
 * StudentController Web 层测试（真实安全链 + MockMvc，不连库）。
 *
 * <p>钉死的语义（以 2026-11-01 代码实测为准，对应 T-0.12 语义表 2.10）：
 * <ul>
 *   <li>/me 无 @PreAuthorize：学生 200/200 返回本人档案；教师/管理员 200/200 data=null（查不到学生档案）；</li>
 *   <li>/list、/page、/{id} 及全部写操作：@PreAuthorize("hasRole('ADMIN')")，学生/教师 → 403/403；</li>
 *   <li>新增校验（学号空/学号已存在/学号已有登录账号）→ 现状 HTTP 200 + body code=500；</li>
 *   <li>修改（ID 缺失/学生不存在/学号不允许改）与删除（学生不存在/有选课成绩记录）→ 同为 200/500；</li>
 *   <li>未认证 → 401/401。</li>
 * </ul>
 */
// MapperFactoryBean 泄漏由基类上的 LazyMyBatisMappersInitializer 中和（测试全程不触库）；
// jwt.* 走测试 properties，否则 @Value 会注回 application.yml 的生产密钥（见 WebSecurityTestConfig 踩坑记录）
@WebMvcTest(controllers = StudentController.class, properties = {
        "jwt.secret=" + WebSecurityTestConfig.TEST_SECRET,
        "jwt.expiration=" + WebSecurityTestConfig.TEST_EXPIRATION_MS})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, WebSecurityTestConfig.class})
class StudentControllerTest extends SecurityWebTestSupport {

    @Autowired
    private MockMvc mockMvc;

    /** 真实 BCrypt（来自 SecurityConfig），用于核对新增学生时同步开通的登录账号默认密码 */
    @Autowired
    private PasswordEncoder passwordEncoder;

    @MockBean
    private StudentService studentService;

    @MockBean
    private SelectionMapper selectionMapper;

    @MockBean
    private UserMapper userMapper;

    @MockBean
    private TokenRevokeService tokenRevokeService;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        // 控制器在 me/page/save/update/delete 里直接构造 LambdaQueryWrapper 并按方法引用取列名，
        // MP 3.5.5 解析依赖 TableInfo 缓存；切片环境没有 MP 启动流程，手工注册（不触库）。
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Student.class);
        TableInfoHelper.initTableInfo(assistant, User.class);
        TableInfoHelper.initTableInfo(assistant, Selection.class);
    }

    // ---------- /me：无 @PreAuthorize，任何登录角色可访问 ----------

    @Test
    @DisplayName("学生 GET /api/student/me → 200, code=200，返回本人档案（按 token 用户名查）")
    void me_asStudent_returnsOwnProfile() throws Exception {
        when(studentService.getOne(any())).thenReturn(student(1L, "s001", "张三"));

        mockMvc.perform(get("/api/student/me").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.studentNo").value("s001"))
                .andExpect(jsonPath("$.data.name").value("张三"));

        verify(studentService).getOne(any());
    }

    @Test
    @DisplayName("T-1.1 未带 token GET /api/student/me → 401, code=401（/me 此前无匿名断言）")
    void me_withoutToken_returns401() throws Exception {
        mockMvc.perform(get("/api/student/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("未登录或登录已过期"));

        verifyNoInteractions(studentService);
    }

    @Test
    @DisplayName("教师 GET /api/student/me → 200, code=200, data=null（无 @PreAuthorize，查无学生档案不报错）")
    void me_asTeacher_returnsNullData() throws Exception {
        // 教师用户名查不到学生档案：getOne 未 stub 默认返回 null，Result.ok(null)
        mockMvc.perform(get("/api/student/me").header("Authorization", bearer(9L, "t001", "TEACHER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data").value(nullValue()));
    }

    // ---------- 读管理端点：/list、/page、/{id} 仅 ADMIN ----------

    @Test
    @DisplayName("管理员 GET /api/student/list → 200, code=200")
    void list_asAdmin_returns200() throws Exception {
        when(studentService.list()).thenReturn(List.of(student(1L, "s001", "张三")));

        mockMvc.perform(get("/api/student/list").header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[0].studentNo").value("s001"));
    }

    @Test
    @DisplayName("学生 GET /api/student/list → 403, code=403（@PreAuthorize 仅 ADMIN）")
    void list_asStudent_returns403() throws Exception {
        mockMvc.perform(get("/api/student/list").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        verifyNoInteractions(studentService);
    }

    @Test
    @DisplayName("教师 GET /api/student/page?keyword=张 → 403, code=403")
    void page_asTeacher_returns403() throws Exception {
        mockMvc.perform(get("/api/student/page").param("keyword", "张")
                        .header("Authorization", bearer(9L, "t001", "TEACHER")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        verifyNoInteractions(studentService);
    }

    @Test
    @DisplayName("管理员 GET /api/student/page?keyword=张 → 200, code=200（分页数据透传）")
    void page_asAdmin_returns200() throws Exception {
        Page<Student> result = new Page<>(1, 10);
        result.setRecords(List.of(student(1L, "s001", "张三")));
        result.setTotal(1);
        when(studentService.page(
                org.mockito.ArgumentMatchers.<Page<Student>>any(),
                org.mockito.ArgumentMatchers.<Wrapper<Student>>any()))
                .thenReturn(result);

        mockMvc.perform(get("/api/student/page").param("pageNum", "1").param("pageSize", "10").param("keyword", "张")
                        .header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].studentNo").value("s001"));

        verify(studentService).page(any(), any());
    }

    @Test
    @DisplayName("管理员 GET /api/student/3 → 200, code=200")
    void getById_asAdmin_returns200() throws Exception {
        when(studentService.getById(3L)).thenReturn(student(3L, "s003", "李四"));

        mockMvc.perform(get("/api/student/3").header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.id").value(3))
                .andExpect(jsonPath("$.data.name").value("李四"));
    }

    @Test
    @DisplayName("T-1.1 学生 GET /api/student/3 → 403, code=403（读单个学生仅 ADMIN；{id} 此前无越权断言）")
    void getById_asStudent_returns403() throws Exception {
        mockMvc.perform(get("/api/student/3").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    // ---------- 新增 POST /api/student（仅 ADMIN） ----------

    @Test
    @DisplayName("学生 POST /api/student → 403, code=403（@PreAuthorize 拦截，不触服务）")
    void save_asStudent_returns403() throws Exception {
        mockMvc.perform(post("/api/student")
                        .header("Authorization", bearer(1L, "s001", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"studentNo\":\"s100\",\"name\":\"王五\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        verifyNoInteractions(studentService, userMapper);
    }

    @Test
    @DisplayName("管理员新增学生（合法） → 200, code=200，并同步开通登录账号（默认密码 123456 已加密）")
    void save_valid_asAdmin_createsStudentAndAccount() throws Exception {
        when(studentService.count(any())).thenReturn(0L); // 学号无重复（selectOne 查登录账号默认 null）

        mockMvc.perform(post("/api/student")
                        .header("Authorization", bearer(100L, "admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"studentNo\":\"s100\",\"name\":\"王五\",\"gender\":\"男\",\"classId\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.message").value("success"));

        ArgumentCaptor<Student> studentCaptor = ArgumentCaptor.forClass(Student.class);
        verify(studentService).save(studentCaptor.capture());
        assertEquals("s100", studentCaptor.getValue().getStudentNo());
        assertEquals("王五", studentCaptor.getValue().getName());

        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).insert(userCaptor.capture());
        User account = userCaptor.getValue();
        assertEquals("s100", account.getUsername());
        assertEquals("王五", account.getRealName());
        assertEquals("STUDENT", account.getRole());
        assertEquals(1, account.getStatus());
        assertTrue(passwordEncoder.matches("123456", account.getPassword()),
                "新增学生同步开通账号的默认密码应为 123456（BCrypt 加密存储）");
    }

    @Test
    @DisplayName("管理员新增学生缺学号 → HTTP 200, code=500（既有约定：业务校验错误走 200/500）")
    void save_blankStudentNo_http200WithCode500() throws Exception {
        mockMvc.perform(post("/api/student")
                        .header("Authorization", bearer(100L, "admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"王五\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("学号不能为空"));

        verify(studentService, never()).save(any());
        verify(userMapper, never()).insert(any());
    }

    @Test
    @DisplayName("管理员新增学生学号已存在 → HTTP 200, code=500，不落库")
    void save_duplicateStudentNo_http200WithCode500() throws Exception {
        when(studentService.count(any())).thenReturn(1L);

        mockMvc.perform(post("/api/student")
                        .header("Authorization", bearer(100L, "admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"studentNo\":\"s001\",\"name\":\"张三\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("学号已存在"));

        verify(studentService, never()).save(any());
        verify(userMapper, never()).insert(any());
    }

    @Test
    @DisplayName("管理员新增学生但学号已有登录账号 → HTTP 200, code=500，不落库")
    void save_studentNoTakenByLoginAccount_http200WithCode500() throws Exception {
        when(studentService.count(any())).thenReturn(0L);
        when(userMapper.selectOne(any())).thenReturn(user(7L, "s001", "STUDENT"));

        mockMvc.perform(post("/api/student")
                        .header("Authorization", bearer(100L, "admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"studentNo\":\"s001\",\"name\":\"张三\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("该学号已有登录账号，请检查是否重复"));

        verify(studentService, never()).save(any());
        verify(userMapper, never()).insert(any());
    }

    // ---------- 修改 PUT /api/student（仅 ADMIN） ----------

    @Test
    @DisplayName("管理员修改学生缺 ID → HTTP 200, code=500（学生ID不能为空）")
    void update_missingId_http200WithCode500() throws Exception {
        mockMvc.perform(put("/api/student")
                        .header("Authorization", bearer(100L, "admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"新名字\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("学生ID不能为空"));

        verify(studentService, never()).updateById(any());
    }

    @Test
    @DisplayName("管理员修改不存在的学生 → HTTP 200, code=500（学生不存在）")
    void update_nonexistentStudent_http200WithCode500() throws Exception {
        when(studentService.getById(99L)).thenReturn(null);

        mockMvc.perform(put("/api/student")
                        .header("Authorization", bearer(100L, "admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":99,\"name\":\"新名字\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("学生不存在"));

        verify(studentService, never()).updateById(any());
    }

    @Test
    @DisplayName("管理员修改学生学号 → HTTP 200, code=500（学号是登录账号，不允许直接修改）")
    void update_changeStudentNo_http200WithCode500() throws Exception {
        when(studentService.getById(1L)).thenReturn(student(1L, "s001", "张三"));

        mockMvc.perform(put("/api/student")
                        .header("Authorization", bearer(100L, "admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"studentNo\":\"s999\",\"name\":\"张三\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("学号是登录账号，不允许直接修改"));

        verify(studentService, never()).updateById(any());
    }

    @Test
    @DisplayName("管理员修改学生姓名（合法） → 200, code=200，并同步更新登录账号 realName")
    void update_changeName_asAdmin_updatesAccountRealName() throws Exception {
        when(studentService.getById(1L)).thenReturn(student(1L, "s001", "旧名字"));

        mockMvc.perform(put("/api/student")
                        .header("Authorization", bearer(100L, "admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"name\":\"新名字\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        ArgumentCaptor<Student> captor = ArgumentCaptor.forClass(Student.class);
        verify(studentService).updateById(captor.capture());
        assertEquals(1L, captor.getValue().getId());
        assertEquals("新名字", captor.getValue().getName());
        verify(userMapper).update(isNull(), any());
    }

    // ---------- 删除 DELETE /api/student/{id}（仅 ADMIN） ----------

    @Test
    @DisplayName("管理员删除有选课/成绩记录的学生 → HTTP 200, code=500，不执行删除")
    void delete_withSelectionRecords_http200WithCode500() throws Exception {
        when(studentService.getById(1L)).thenReturn(student(1L, "s001", "张三"));
        when(selectionMapper.selectCount(any())).thenReturn(3L);

        mockMvc.perform(delete("/api/student/1").header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("该学生有选课/成绩记录，不能删除"));

        verify(studentService, never()).removeById(anyLong());
        verify(userMapper, never()).delete(any());
    }

    @Test
    @DisplayName("管理员删除无记录学生 → 200, code=200，并同步删除登录账号")
    void delete_cleanStudent_removesStudentAndAccount() throws Exception {
        when(studentService.getById(1L)).thenReturn(student(1L, "s001", "张三"));
        when(selectionMapper.selectCount(any())).thenReturn(0L);

        mockMvc.perform(delete("/api/student/1").header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        verify(studentService).removeById(1L);
        verify(userMapper).delete(any());
    }

    @Test
    @DisplayName("未带 token GET /api/student/list → 401, code=401（entryPoint）")
    void list_withoutToken_returns401() throws Exception {
        mockMvc.perform(get("/api/student/list"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("未登录或登录已过期"));

        verifyNoInteractions(studentService, userMapper, selectionMapper);
    }

    // ---------- T-1.1 越权矩阵补格：PUT/DELETE 此前无端点级 403 断言 ----------

    @Test
    @DisplayName("T-1.1 学生 PUT /api/student → 403, code=403（修改学生仅 ADMIN）")
    void update_asStudent_returns403() throws Exception {
        mockMvc.perform(put("/api/student")
                        .header("Authorization", bearer(1L, "s001", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":1,\"name\":\"张三\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    @DisplayName("T-1.1 学生 DELETE /api/student/1 → 403, code=403（删除学生仅 ADMIN）")
    void delete_asStudent_returns403() throws Exception {
        mockMvc.perform(delete("/api/student/1").header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    // ---------- fixtures ----------

    private static Student student(Long id, String studentNo, String name) {
        Student s = new Student();
        s.setId(id);
        s.setStudentNo(studentNo);
        s.setName(name);
        return s;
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
