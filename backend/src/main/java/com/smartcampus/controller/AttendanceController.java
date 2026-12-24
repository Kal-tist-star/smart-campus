package com.smartcampus.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartcampus.annotation.OperationLog;
import com.smartcampus.common.ForbiddenException;
import com.smartcampus.common.Result;
import com.smartcampus.dto.AttendanceSignRequest;
import com.smartcampus.entity.Course;
import com.smartcampus.entity.Student;
import com.smartcampus.entity.Teacher;
import com.smartcampus.mapper.StudentMapper;
import com.smartcampus.mapper.TeacherMapper;
import com.smartcampus.service.AttendanceService;
import com.smartcampus.service.CourseService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** 考勤：教师点名、学生出勤率、课程统计 */
@RestController
@RequestMapping("/api/attendance")
public class AttendanceController {

    private final AttendanceService attendanceService;
    private final StudentMapper studentMapper;
    private final TeacherMapper teacherMapper;
    private final CourseService courseService;

    public AttendanceController(AttendanceService attendanceService, StudentMapper studentMapper,
                                TeacherMapper teacherMapper, CourseService courseService) {
        this.attendanceService = attendanceService;
        this.studentMapper = studentMapper;
        this.teacherMapper = teacherMapper;
        this.courseService = courseService;
    }

    /** 教师批量签到 */
    @PostMapping("/sign")
    @PreAuthorize("hasAnyRole('ADMIN','TEACHER')")
    @OperationLog("教师考勤签到")
    public Result<Integer> sign(@RequestBody AttendanceSignRequest request, Authentication authentication) {
        assertCourseTeacher(request.getCourseId(), authentication);
        int affected = attendanceService.sign(request.getCourseId(), request.getAttendDate(),
                request.getSection(), request.getRecords());
        return Result.ok(affected);
    }

    /** 某课程某日的考勤名单（含未录入学生） */
    @GetMapping("/course")
    @PreAuthorize("hasAnyRole('ADMIN','TEACHER')")
    public Result<List<Map<String, Object>>> byCourse(@RequestParam Long courseId,
                                                      @RequestParam(required = false) String date,
                                                      @RequestParam(required = false) String section,
                                                      Authentication authentication) {
        assertCourseTeacher(courseId, authentication);
        LocalDate day = null;
        if (date != null && !date.isBlank()) {
            try {
                day = LocalDate.parse(date);
            } catch (Exception e) {
                throw new IllegalArgumentException("日期格式应为 yyyy-MM-dd");
            }
        }
        return Result.ok(attendanceService.byCourse(courseId, day, section));
    }

    /** 学生查自己各门课的出勤率；courseId 可省略 */
    @GetMapping("/mine")
    @PreAuthorize("hasAnyRole('STUDENT','ADMIN')")
    public Result<List<Map<String, Object>>> mine(@RequestParam(required = false) Long courseId,
                                                  Authentication authentication) {
        Long studentId = resolveStudentId(authentication);
        if (studentId == null) {
            // 管理员账号没有学生档案：返回空列表，前端按「暂无数据」渲染
            return Result.ok(Collections.emptyList());
        }
        return Result.ok(attendanceService.mine(studentId, courseId));
    }

    /** 课程出勤统计：每个学生的出勤率 */
    @GetMapping("/stats")
    @PreAuthorize("hasAnyRole('ADMIN','TEACHER')")
    public Result<List<Map<String, Object>>> stats(@RequestParam Long courseId,
                                                   Authentication authentication) {
        assertCourseTeacher(courseId, authentication);
        return Result.ok(attendanceService.stats(courseId));
    }

    /** 当前登录账号对应的学生 ID；管理员未绑定学生信息时返回 null */
    private Long resolveStudentId(Authentication authentication) {
        Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, authentication.getName()));
        if (student == null) {
            boolean admin = authentication.getAuthorities().stream()
                    .map(GrantedAuthority::getAuthority)
                    .anyMatch("ROLE_ADMIN"::equals);
            if (admin) {
                return null;
            }
            throw new RuntimeException("当前账号未绑定学生信息");
        }
        return student.getId();
    }

    /** 教师只能操作本人授课课程；管理员不受限制 */
    private void assertCourseTeacher(Long courseId, Authentication authentication) {
        if (courseId == null) {
            throw new RuntimeException("请选择课程");
        }
        boolean admin = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch("ROLE_ADMIN"::equals);
        if (admin) {
            return;
        }
        Course course = courseService.getById(courseId);
        if (course == null) {
            throw new RuntimeException("课程不存在");
        }
        Teacher teacher = teacherMapper.selectOne(new LambdaQueryWrapper<Teacher>()
                .eq(Teacher::getTeacherNo, authentication.getName()));
        if (teacher == null || course.getTeacherId() == null
                || !course.getTeacherId().equals(teacher.getId())) {
            throw new ForbiddenException("只能操作本人授课课程");
        }
    }
}
