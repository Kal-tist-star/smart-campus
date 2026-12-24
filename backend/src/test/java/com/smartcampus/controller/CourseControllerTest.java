package com.smartcampus.controller;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartcampus.common.GlobalExceptionHandler;
import com.smartcampus.config.SecurityConfig;
import com.smartcampus.entity.Course;
import com.smartcampus.entity.Selection;
import com.smartcampus.entity.Teacher;
import com.smartcampus.mapper.SelectionMapper;
import com.smartcampus.mapper.TeacherMapper;
import com.smartcampus.security.JwtAuthenticationFilter;
import com.smartcampus.security.JwtUtil;
import com.smartcampus.security.TokenRevokeService;
import com.smartcampus.service.CourseService;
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

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CourseController Web 层测试：不连库、不加依赖。
 *
 * <p>装配方式：@SpringBootTest(MOCK) + @AutoConfigureMockMvc，测试上下文只装配
 * 被测 Controller + GlobalExceptionHandler + SecurityConfig + JwtAuthenticationFilter
 * + JwtUtil + TokenRevokeService；服务/Mapper 一律 @MockBean。令牌由真实 JwtUtil 签发，
 * 走真实 过滤器→JwtUtil→角色授权 链路，Redis 依赖由 TokenRevokeService 的内存兜底消化。
 *
 * <p>为何不用 @WebMvcTest：主类上的 @MapperScan 会把全包 Mapper 注册成 MapperFactoryBean
 * 并在切片里急切实例化，而切片没有 SqlSessionFactory，必然炸（"Property 'sqlSessionFactory'
 * or 'sqlSessionTemplate' are required"）；lazy-initialization 也救不了（Scanner 注册发生在
 * LazyInitializationBeanFactoryPostProcessor 之后）。按预案降级为 @SpringBootTest(MOCK)
 * 显式最小上下文，从根上绕开 @MapperScan。
 *
 * <p>断言规则（§9 规则 15）：一律写死 (HTTP 状态, body.code) 二元组。
 */
@SpringBootTest(classes = CourseControllerTest.WebTestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class CourseControllerTest {
    @MockBean private com.smartcampus.mapper.StudentMapper studentMapper;


    /** 最小 Web 测试上下文：无 @MapperScan、无数据源、无 Redis。 */
    @Configuration
    @EnableWebMvc
    @Import({CourseController.class,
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
    private CourseService courseService;

    @MockBean
    private TeacherMapper teacherMapper;

    @MockBean
    private SelectionMapper selectionMapper;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        // 控制器在 page()/mine()/delete() 里直接构造 LambdaQueryWrapper，
        // MyBatis-Plus 3.5.5 解析方法引用列名依赖 TableInfo 缓存；
        // 测试上下文没有 MP 启动流程，手动注册（不触库）。
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Course.class);
        TableInfoHelper.initTableInfo(assistant, Teacher.class);
        TableInfoHelper.initTableInfo(assistant, Selection.class);
    }

    private String token(String username, String role) {
        return jwtUtil.generateToken(1L, username, role);
    }

    private Course course(long id, String name) {
        Course c = new Course();
        c.setId(id);
        c.setName(name);
        c.setCredit(3.0);
        c.setCapacity(60);
        c.setSemester("2026-2027-1");
        return c;
    }

    // ---------- 正常路：课程列表对全部登录角色开放（/list、/page、/{id}、/mine 均无 @PreAuthorize） ----------

    @Test
    @DisplayName("教师 GET /api/course/list → 200, code=200（list 无 @PreAuthorize，教师可读）")
    void list_asTeacher_returns200() throws Exception {
        when(courseService.list()).thenReturn(List.of(course(1L, "高等数学")));
        mockMvc.perform(get("/api/course/list").header("Authorization", "Bearer " + token("t001", "TEACHER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[0].name").value("高等数学"));
    }

    @Test
    @DisplayName("管理员 GET /api/course/list → 200, code=200")
    void list_asAdmin_returns200() throws Exception {
        when(courseService.list()).thenReturn(List.of(course(2L, "数据结构")));
        mockMvc.perform(get("/api/course/list").header("Authorization", "Bearer " + token("admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[0].id").value(2));
    }

    @Test
    @DisplayName("教师 GET /api/course/mine → 200, code=200，且按教师工号过滤")
    void mine_asTeacher_returns200() throws Exception {
        Teacher teacher = new Teacher();
        teacher.setId(5L);
        teacher.setTeacherNo("t001");
        when(teacherMapper.selectOne(any())).thenReturn(teacher);
        when(courseService.list(org.mockito.ArgumentMatchers
                .<com.baomidou.mybatisplus.core.conditions.Wrapper<Course>>any()))
                .thenReturn(List.of(course(9L, "线性代数")));
        mockMvc.perform(get("/api/course/mine").header("Authorization", "Bearer " + token("t001", "TEACHER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[0].id").value(9));
    }

    // ---------- 未认证：401（SecurityConfig authenticationEntryPoint） ----------

    @Test
    @DisplayName("未带 token GET /api/course/list → 401, code=401")
    void list_withoutToken_returns401() throws Exception {
        mockMvc.perform(get("/api/course/list"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("未登录或登录已过期"));
    }

    @Test
    @DisplayName("无效 token GET /api/course/list → 401, code=401")
    void list_withInvalidToken_returns401() throws Exception {
        mockMvc.perform(get("/api/course/list").header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    @DisplayName("未带 token DELETE /api/course/1 → 401, code=401")
    void delete_withoutToken_returns401() throws Exception {
        mockMvc.perform(delete("/api/course/1"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    // ---------- 越权：学生访问管理端点 → 403（@PreAuthorize + GlobalExceptionHandler.AccessDeniedException） ----------

    @Test
    @DisplayName("学生 POST /api/course → 403, code=403（新增课程仅 ADMIN）")
    void save_asStudent_returns403() throws Exception {
        mockMvc.perform(post("/api/course")
                        .header("Authorization", "Bearer " + token("s001", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"高等数学\",\"credit\":3,\"capacity\":60,\"semester\":\"2026-2027-1\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    @DisplayName("教师 DELETE /api/course/1 → 403, code=403（删除课程仅 ADMIN）")
    void delete_asTeacher_returns403() throws Exception {
        mockMvc.perform(delete("/api/course/1").header("Authorization", "Bearer " + token("t001", "TEACHER")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    // ---------- T-1.1 越权矩阵补格：page/{id}/PUT 三个端点此前无任何 401/403 或角色断言 ----------

    @Test
    @DisplayName("T-1.1 未带 token GET /api/course/page → 401, code=401（page 此前零断言）")
    void page_withoutToken_returns401() throws Exception {
        mockMvc.perform(get("/api/course/page"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("未登录或登录已过期"));
    }

    @Test
    @DisplayName("T-1.1 学生 GET /api/course/1 → 200, code=200（读接口无 @PreAuthorize，学生可读）")
    void getById_asStudent_returns200() throws Exception {
        when(courseService.getById(1L)).thenReturn(course(1L, "高等数学"));
        mockMvc.perform(get("/api/course/1").header("Authorization", "Bearer " + token("s001", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.name").value("高等数学"));
    }

    @Test
    @DisplayName("T-1.1 学生 PUT /api/course → 403, code=403（修改课程仅 ADMIN；PUT 此前零越权断言）")
    void update_asStudent_returns403() throws Exception {
        mockMvc.perform(put("/api/course")
                        .header("Authorization", "Bearer " + token("s001", "STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"高等数学\",\"credit\":3,\"capacity\":60,\"semester\":\"2026-2027-1\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }

    // ---------- 业务错误：既有约定 = HTTP 200 + body code=500（RuntimeException 兜底） ----------

    @Test
    @DisplayName("管理员新增课程缺课程名 → HTTP 200, code=500（既有约定：业务错误走 RuntimeException 兜底）")
    void save_missingName_asAdmin_returns200Code500() throws Exception {
        mockMvc.perform(post("/api/course")
                        .header("Authorization", "Bearer " + token("admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credit\":3,\"capacity\":60,\"semester\":\"2026-2027-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("课程名称不能为空"));
    }

    @Test
    @DisplayName("管理员删除不存在的课程 → HTTP 200, code=500")
    void delete_missingCourse_asAdmin_returns200Code500() throws Exception {
        when(courseService.getById(99L)).thenReturn(null);
        mockMvc.perform(delete("/api/course/99").header("Authorization", "Bearer " + token("admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("课程不存在"));
    }

    @Test
    @DisplayName("管理员新增课程（合法） → 200, code=200")
    void save_valid_asAdmin_returns200() throws Exception {
        mockMvc.perform(post("/api/course")
                        .header("Authorization", "Bearer " + token("admin", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"操作系统\",\"credit\":4,\"capacity\":50,\"semester\":\"2026-2027-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }
}
