package com.smartcampus.controller;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartcampus.common.ForbiddenException;
import com.smartcampus.entity.Course;
import com.smartcampus.entity.Student;
import com.smartcampus.entity.Teacher;
import com.smartcampus.mapper.StudentMapper;
import com.smartcampus.mapper.TeacherMapper;
import com.smartcampus.service.CourseService;
import com.smartcampus.service.SelectionService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * SelectionController 断权方法直测（T-0.16 直测，2026-11-17）。
 *
 * <p>assertSelf / assertCourseTeacher 是 Controller 内的私有守护方法，这里不走 MockMvc/Web 层，
 * 直接 new SelectionController（依赖全部 Mockito mock，不连库），经各自的公共入口方法
 * 直调触发（守护是方法体第一条语句，命中即抛，绝不触达 selectionService）：
 * <ul>
 *   <li>assertSelf ← GET /api/selection/list</li>
 *   <li>assertCourseTeacher ← GET /api/selection/by-course</li>
 * </ul>
 * 钉死两点：<b>异常类型</b>（ForbiddenException，不是裸 RuntimeException）与<b>关键消息</b>；
 * 并以 verifyNoInteractions 佐证守护短路、不产生下游调用。
 */
class SelectionControllerGuardDirectTest {

    private SelectionService selectionService;
    private StudentMapper studentMapper;
    private CourseService courseService;
    private TeacherMapper teacherMapper;

    private SelectionController controller;

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        // assertSelf / assertCourseTeacher 按方法引用构造 LambdaQueryWrapper，
        // MP 3.5.5 解析列名依赖 TableInfo 缓存；纯单测环境手工注册（不触库）。
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Student.class);
        TableInfoHelper.initTableInfo(assistant, Teacher.class);
    }

    @BeforeEach
    void setUp() {
        selectionService = mock(SelectionService.class);
        studentMapper = mock(StudentMapper.class);
        courseService = mock(CourseService.class);
        teacherMapper = mock(TeacherMapper.class);
        controller = new SelectionController(selectionService, studentMapper, courseService, teacherMapper);
    }

    @Test
    @DisplayName("T-0.16 直测：assertSelf 学生访问他人选课数据 → ForbiddenException「无权操作他人的选课数据」")
    void assertSelf_viaList_otherStudentData_throwsForbiddenException() {
        Authentication auth = auth("s001", "ROLE_STUDENT");
        when(studentMapper.selectOne(any())).thenReturn(student(1L, "s001"));

        // 请求的 studentId=999，登录学生 s001(id=1) 不是本人
        ForbiddenException ex = assertThrows(ForbiddenException.class,
                () -> controller.list(999L, auth));

        assertEquals("无权操作他人的选课数据", ex.getMessage());
        // 守护必须短路：不产生任何选课业务调用
        verifyNoInteractions(selectionService);
    }

    @Test
    @DisplayName("T-0.16 直测：assertCourseTeacher 非授课教师 → ForbiddenException「只能操作本人授课课程」")
    void assertCourseTeacher_viaByCourse_notCourseTeacher_throwsForbiddenException() {
        Authentication auth = auth("t002", "ROLE_TEACHER");
        Course course = new Course();
        course.setId(7L);
        course.setTeacherId(11L); // 课程属于教师 11
        when(courseService.getById(7L)).thenReturn(course);
        Teacher teacher = new Teacher();
        teacher.setId(22L); // 登录教师 t002 是 22 号，不是授课人
        teacher.setTeacherNo("t002");
        when(teacherMapper.selectOne(any())).thenReturn(teacher);

        ForbiddenException ex = assertThrows(ForbiddenException.class,
                () -> controller.byCourse(7L, auth));

        assertEquals("只能操作本人授课课程", ex.getMessage());
        verifyNoInteractions(selectionService);
    }

    // ---------- fixtures ----------

    private static Authentication auth(String username, String role) {
        return new UsernamePasswordAuthenticationToken(
                username, "n/a", List.of(new SimpleGrantedAuthority(role)));
    }

    private static Student student(Long id, String studentNo) {
        Student s = new Student();
        s.setId(id);
        s.setStudentNo(studentNo);
        return s;
    }
}
