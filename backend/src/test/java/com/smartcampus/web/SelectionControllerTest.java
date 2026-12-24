package com.smartcampus.web;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartcampus.config.SecurityConfig;
import com.smartcampus.controller.SelectionController;
import com.smartcampus.entity.Course;
import com.smartcampus.entity.Selection;
import com.smartcampus.entity.Student;
import com.smartcampus.entity.Teacher;
import com.smartcampus.mapper.StudentMapper;
import com.smartcampus.mapper.TeacherMapper;
import com.smartcampus.security.JwtAuthenticationFilter;
import com.smartcampus.security.TokenRevokeService;
import com.smartcampus.service.CourseService;
import com.smartcampus.service.SelectionService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SelectionController 的 Web 层测试（真实安全链 + MockMvc，不连库）。
 *
 * <p>钉死的语义（以 2026-10-30 现状为准）：
 * <ul>
 *   <li>选课成功 → HTTP 200 + body{code:200}；</li>
 *   <li>未带 token → HTTP 401 + body{code:401}（SecurityConfig authenticationEntryPoint）；</li>
 *   <li>学生退他人课（assertSelf）→ HTTP 403 + body{code:403}（ForbiddenException）；</li>
 *   <li>学生带学生角色调成绩录入 → @PreAuthorize 拒绝 → HTTP 403 + body{code:403}；</li>
 *   <li>业务失败（课程不存在 / 学生直接退课）→ 现状是 HTTP 200 + body{code:500}——语义偏差 D1/D4/D5，
 *       只钉现状不改 src/main（T-0.12 的活）。</li>
 * </ul>
 */
// MapperFactoryBean 泄漏由基类上的 LazyMyBatisMappersInitializer 中和（测试全程不触库）；
// jwt.* 走测试 properties，否则 @Value 会注回 application.yml 的生产密钥（见 WebSecurityTestConfig 踩坑记录）
@WebMvcTest(controllers = SelectionController.class, properties = {
        "jwt.secret=" + WebSecurityTestConfig.TEST_SECRET,
        "jwt.expiration=" + WebSecurityTestConfig.TEST_EXPIRATION_MS})
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, WebSecurityTestConfig.class})
class SelectionControllerTest extends SecurityWebTestSupport {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private SelectionService selectionService;

    @MockBean
    private StudentMapper studentMapper;

    @MockBean
    private CourseService courseService;

    @MockBean
    private TeacherMapper teacherMapper;

    @MockBean
    private TokenRevokeService tokenRevokeService;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        // assertSelf/assertCourseTeacher 在 Controller 内直接构造 LambdaQueryWrapper 并 .eq(...)，
        // MP 3.5.5 解析方法引用列名依赖 TableInfo 缓存；切片环境没有 MP 启动流程，手工注册（不触库）。
        // T-1.1 补 list 用例：controller 的 list() 里同样构造 LambdaQueryWrapper<Selection>
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Student.class);
        TableInfoHelper.initTableInfo(assistant, Teacher.class);
        TableInfoHelper.initTableInfo(assistant, Selection.class);
    }

    // ---------- 选课 POST /api/selection/select ----------

    @Test
    void select_ownCourse_byStudent_http200() throws Exception {
        when(studentMapper.selectOne(any())).thenReturn(student(1L, "s001"));

        mockMvc.perform(post("/api/selection/select")
                        .param("studentId", "1").param("courseId", "200")
                        .header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.message").value("success"));

        verify(selectionService).selectCourse(1L, 200L);
    }

    @Test
    void select_adminBypassesSelfCheck_http200() throws Exception {
        mockMvc.perform(post("/api/selection/select")
                        .param("studentId", "999").param("courseId", "200")
                        .header("Authorization", bearer(100L, "admin", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        verify(selectionService).selectCourse(999L, 200L);
        verify(studentMapper, never()).selectOne(any()); // 管理员短路身份校验，不查学生表
    }

    @Test
    void select_missingToken_http401() throws Exception {
        mockMvc.perform(post("/api/selection/select")
                        .param("studentId", "1").param("courseId", "200"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.message").value("未登录或登录已过期"));

        verifyNoInteractions(selectionService, studentMapper);
    }

    @Test
    void select_courseNotExist_http200WithCode500() throws Exception {
        // 语义偏差 D1：业务异常走 RuntimeException 兜底，HTTP 状态仍是 200，只有 body.code=500
        when(studentMapper.selectOne(any())).thenReturn(student(1L, "s001"));
        doThrow(new RuntimeException("课程不存在")).when(selectionService).selectCourse(1L, 300L);

        mockMvc.perform(post("/api/selection/select")
                        .param("studentId", "1").param("courseId", "300")
                        .header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("课程不存在"));
    }

    // ---------- 退课 POST /api/selection/drop ----------

    @Test
    void drop_otherStudentsCourse_byStudent_http403() throws Exception {
        // assertSelf：s001 映射到学生 id=1，却要退 studentId=999 的课 → ForbiddenException
        when(studentMapper.selectOne(any())).thenReturn(student(1L, "s001"));

        mockMvc.perform(post("/api/selection/drop")
                        .param("studentId", "999").param("courseId", "200")
                        .header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权操作他人的选课数据"));

        verify(selectionService, never()).dropCourse(any(), any());
    }

    @Test
    void drop_ownCourseByStudent_businessReject_http200WithCode500() throws Exception {
        // 语义偏差 D5：学生不能直接退课是业务规则，但抛的是裸 RuntimeException → HTTP 200 + code 500
        when(studentMapper.selectOne(any())).thenReturn(student(1L, "s001"));

        mockMvc.perform(post("/api/selection/drop")
                        .param("studentId", "1").param("courseId", "200")
                        .header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("学生退课请通过课程页或智能助手提交申请，由任课教师审批"));

        verify(selectionService, never()).dropCourse(any(), any());
    }

    // ---------- 成绩录入 POST /api/selection/score ----------

    @Test
    void score_byStudent_forbiddenByPreAuthorize_http403() throws Exception {
        // 已认证但权限不足：学生角色被 @PreAuthorize("hasAnyRole('ADMIN','TEACHER')") 拒绝 → 403
        mockMvc.perform(post("/api/selection/score")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"selectionId\":55,\"score\":88.5,\"scoreType\":\"normal\"}")
                        .header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        verifyNoInteractions(selectionService);
    }

    @Test
    void score_courseNotFound_http200WithCode500() throws Exception {
        // 语义偏差 D4：assertCourseTeacher 里「课程不存在」抛 RuntimeException（非 4xx）→ HTTP 200 + code 500
        when(selectionService.getById(55L)).thenReturn(selection(55L, 1L, 300L));
        when(courseService.getById(300L)).thenReturn(null);

        mockMvc.perform(post("/api/selection/score")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"selectionId\":55,\"score\":88.5,\"scoreType\":\"normal\"}")
                        .header("Authorization", bearer(9L, "t001", "TEACHER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("课程不存在"));

        verify(selectionService, never()).enterScore(any(), any(), any());
    }

    @Test
    void score_otherTeachersCourse_http403() throws Exception {
        // assertCourseTeacher：t001 映射到教师 id=9，课程 300 归教师 id=77 → ForbiddenException
        when(selectionService.getById(55L)).thenReturn(selection(55L, 1L, 300L));
        when(courseService.getById(300L)).thenReturn(course(300L, 77L));
        when(teacherMapper.selectOne(any())).thenReturn(teacher(9L, "t001"));

        mockMvc.perform(post("/api/selection/score")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"selectionId\":55,\"score\":88.5,\"scoreType\":\"normal\"}")
                        .header("Authorization", bearer(9L, "t001", "TEACHER")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("只能操作本人授课课程"));

        verify(selectionService, never()).enterScore(any(), any(), any());
    }

    // ---------- T-1.1 越权矩阵补格：select(他人)/drop(教师)/list/gpa/by-course 此前无守护断言 ----------

    @Test
    void select_otherStudentsData_byStudent_http403() throws Exception {
        // assertSelf 同样守护 select：s001(studentId=1) 选 studentId=999 → ForbiddenException
        when(studentMapper.selectOne(any())).thenReturn(student(1L, "s001"));

        mockMvc.perform(post("/api/selection/select")
                        .param("studentId", "999").param("courseId", "200")
                        .header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权操作他人的选课数据"));

        verify(selectionService, never()).selectCourse(any(), any());
    }

    @Test
    void drop_byTeacher_http403() throws Exception {
        // 教师工号在 student 表查不到 → assertSelf 直接 ForbiddenException（教师无学生身份）
        when(studentMapper.selectOne(any())).thenReturn(null);

        mockMvc.perform(post("/api/selection/drop")
                        .param("studentId", "1").param("courseId", "200")
                        .header("Authorization", bearer(9L, "t001", "TEACHER")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权操作他人的选课数据"));

        verify(selectionService, never()).dropCourse(any(), any());
    }

    @Test
    void list_ownData_byStudent_http200() throws Exception {
        // GET /api/selection/list 此前零断言：本人查本人选课 → 200/200
        when(studentMapper.selectOne(any())).thenReturn(student(1L, "s001"));
        // list(Wrapper) 与 list(IPage) 重载歧义，须显式泛型匹配（同 CourseControllerTest 写法）
        when(selectionService.list(org.mockito.ArgumentMatchers
                .<com.baomidou.mybatisplus.core.conditions.Wrapper<Selection>>any()))
                .thenReturn(List.of(selection(55L, 1L, 200L)));

        mockMvc.perform(get("/api/selection/list").param("studentId", "1")
                        .header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[0].courseId").value(200));
    }

    @Test
    void list_otherStudentsData_byStudent_http403() throws Exception {
        when(studentMapper.selectOne(any())).thenReturn(student(1L, "s001"));

        mockMvc.perform(get("/api/selection/list").param("studentId", "999")
                        .header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权操作他人的选课数据"));
    }

    @Test
    void gpa_otherStudentsData_byStudent_http403() throws Exception {
        // GET /api/selection/gpa 此前零断言：assertSelf 守护 → 403
        when(studentMapper.selectOne(any())).thenReturn(student(1L, "s001"));

        mockMvc.perform(get("/api/selection/gpa").param("studentId", "999")
                        .header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权操作他人的选课数据"));
    }

    @Test
    void byCourse_byStudent_forbiddenByPreAuthorize_http403() throws Exception {
        // GET /api/selection/by-course 此前零断言：@PreAuthorize("hasAnyRole('ADMIN','TEACHER')") 拒学生 → 403
        mockMvc.perform(get("/api/selection/by-course").param("courseId", "300")
                        .header("Authorization", bearer(1L, "s001", "STUDENT")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        verifyNoInteractions(selectionService, courseService);
    }

    // ---------- fixtures ----------

    private static Student student(Long id, String studentNo) {
        Student s = new Student();
        s.setId(id);
        s.setStudentNo(studentNo);
        return s;
    }

    private static Teacher teacher(Long id, String teacherNo) {
        Teacher t = new Teacher();
        t.setId(id);
        t.setTeacherNo(teacherNo);
        return t;
    }

    private static Course course(Long id, Long teacherId) {
        Course c = new Course();
        c.setId(id);
        c.setTeacherId(teacherId);
        return c;
    }

    private static Selection selection(Long id, Long studentId, Long courseId) {
        Selection s = new Selection();
        s.setId(id);
        s.setStudentId(studentId);
        s.setCourseId(courseId);
        return s;
    }
}
