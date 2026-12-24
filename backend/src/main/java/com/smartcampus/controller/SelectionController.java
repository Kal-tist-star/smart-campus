package com.smartcampus.controller;

import com.alibaba.excel.EasyExcel;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartcampus.annotation.OperationLog;
import com.smartcampus.common.ForbiddenException;
import com.smartcampus.common.Result;
import com.smartcampus.dto.ScoreExportRow;
import com.smartcampus.dto.ScoreRequest;
import com.smartcampus.entity.Course;
import com.smartcampus.entity.Selection;
import com.smartcampus.entity.Student;
import com.smartcampus.entity.Teacher;
import com.smartcampus.mapper.StudentMapper;
import com.smartcampus.mapper.TeacherMapper;
import com.smartcampus.service.CourseService;
import com.smartcampus.service.SelectionService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/selection")
public class SelectionController {

    private final SelectionService selectionService;
    private final StudentMapper studentMapper;
    private final CourseService courseService;
    private final TeacherMapper teacherMapper;

    public SelectionController(SelectionService selectionService, StudentMapper studentMapper,
                               CourseService courseService, TeacherMapper teacherMapper) {
        this.selectionService = selectionService;
        this.studentMapper = studentMapper;
        this.courseService = courseService;
        this.teacherMapper = teacherMapper;
    }

    /** 个人数据身份校验:管理员可代查,学生只能操作自己的选课数据 */
    private void assertSelf(Long studentId, Authentication auth) {
        boolean admin = auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch("ROLE_ADMIN"::equals);
        if (admin) {
            return;
        }
        Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, auth.getName()));
        if (student == null || !student.getId().equals(studentId)) {
            throw new ForbiddenException("无权操作他人的选课数据");
        }
    }

    @PostMapping("/select")
    @OperationLog("选课")
    public Result<Void> select(@RequestParam Long studentId, @RequestParam Long courseId,
                               Authentication authentication) {
        assertSelf(studentId, authentication);
        selectionService.selectCourse(studentId, courseId);
        return Result.ok();
    }

    @PostMapping("/drop")
    @OperationLog("退课")
    public Result<Void> drop(@RequestParam Long studentId, @RequestParam Long courseId,
                             Authentication authentication) {
        assertSelf(studentId, authentication);
        // 学生不能直接退课，必须走课程页/助手的审批申请；管理员保留手动退课能力
        boolean student = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch("ROLE_STUDENT"::equals);
        if (student) {
            throw new RuntimeException("学生退课请通过课程页或智能助手提交申请，由任课教师审批");
        }
        selectionService.dropCourse(studentId, courseId);
        return Result.ok();
    }

    @GetMapping("/list")
    public Result<List<Selection>> list(@RequestParam Long studentId,
                                        Authentication authentication) {
        assertSelf(studentId, authentication);
        List<Selection> list = selectionService.list(new LambdaQueryWrapper<Selection>()
                .eq(Selection::getStudentId, studentId)
                .eq(Selection::getStatus, Selection.STATUS_ACTIVE));
        return Result.ok(list);
    }

    /** 成绩录入:仅管理员与教师；教师只能录本人授课课程 */
    @PostMapping("/score")
    @PreAuthorize("hasAnyRole('ADMIN','TEACHER')")
    @OperationLog("成绩录入")
    public Result<Void> score(@RequestBody ScoreRequest request, Authentication authentication) {
        Selection selection = selectionService.getById(request.getSelectionId());
        if (selection == null) {
            throw new RuntimeException("选课记录不存在");
        }
        assertCourseTeacher(selection.getCourseId(), authentication);
        selectionService.enterScore(request.getSelectionId(), request.getScore(),
                request.getScoreType());
        return Result.ok();
    }

    /** 某课程的全部选课记录(含学生姓名),供教师成绩录入；教师只能看本人课程 */
    @GetMapping("/by-course")
    @PreAuthorize("hasAnyRole('ADMIN','TEACHER')")
    public Result<List<Map<String, Object>>> byCourse(@RequestParam Long courseId,
                                                      Authentication authentication) {
        assertCourseTeacher(courseId, authentication);
        List<Selection> list = selectionService.list(new LambdaQueryWrapper<Selection>()
                .eq(Selection::getCourseId, courseId)
                .eq(Selection::getStatus, Selection.STATUS_ACTIVE)
                .orderByAsc(Selection::getStudentId));
        List<Long> studentIds = list.stream().map(Selection::getStudentId).toList();
        Map<Long, Student> studentMap = studentIds.isEmpty() ? Map.of()
                : studentMapper.selectList(new LambdaQueryWrapper<Student>()
                        .in(Student::getId, studentIds)).stream()
                        .collect(java.util.stream.Collectors.toMap(Student::getId, s -> s));
        List<Map<String, Object>> result = new java.util.ArrayList<>();
        for (Selection s : list) {
            Map<String, Object> row = new java.util.LinkedHashMap<>();
            row.put("selectionId", s.getId());
            Student stu = studentMap.get(s.getStudentId());
            row.put("studentNo", stu == null ? "" : stu.getStudentNo());
            row.put("studentName", stu == null ? "" : stu.getName());
            row.put("score", s.getScore());
            row.put("scoreType", s.getScoreType());
            row.put("status", s.getStatus());
            result.add(row);
        }
        return Result.ok(result);
    }

    @GetMapping("/gpa")
    public Result<Double> gpa(@RequestParam Long studentId, Authentication authentication) {
        assertSelf(studentId, authentication);
        return Result.ok(selectionService.getGpa(studentId));
    }

    /** 教师只能操作本人授课课程；管理员不受限制 */
    private void assertCourseTeacher(Long courseId, Authentication authentication) {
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

    /**
     * 教师导出本课程成绩单 Excel
     * GET /api/selection/export/score?courseId=x
     */
    @GetMapping("/export/score")
    @PreAuthorize("hasAnyRole('ADMIN','TEACHER')")
    @OperationLog("导出成绩单")
    public void exportScore(@RequestParam Long courseId,
                            Authentication authentication,
                            HttpServletResponse response) throws Exception {
        assertCourseTeacher(courseId, authentication);
        Course course = courseService.getById(courseId);
        String courseName = course == null ? "成绩单" : course.getName();

        List<Selection> selections = selectionService.list(
                new LambdaQueryWrapper<Selection>()
                        .eq(Selection::getCourseId, courseId)
                        .eq(Selection::getStatus, Selection.STATUS_ACTIVE)
                        .orderByAsc(Selection::getStudentId));

        List<Long> studentIds = selections.stream().map(Selection::getStudentId).toList();
        Map<Long, Student> studentMap = studentIds.isEmpty() ? Map.of()
                : studentMapper.selectList(new LambdaQueryWrapper<Student>()
                        .in(Student::getId, studentIds)).stream()
                        .collect(java.util.stream.Collectors.toMap(Student::getId, s -> s));

        List<ScoreExportRow> rows = new java.util.ArrayList<>();
        for (Selection s : selections) {
            ScoreExportRow row = new ScoreExportRow();
            Student stu = studentMap.get(s.getStudentId());
            row.setStudentNo(stu == null ? "" : stu.getStudentNo());
            row.setStudentName(stu == null ? "" : stu.getName());
            row.setCourseName(courseName);
            row.setSemester(course == null ? "" : course.getSemester());
            row.setCredit(course == null ? null : course.getCredit());
            row.setScore(s.getScore() == null ? "未录入" : s.getScore().toPlainString());
            row.setScoreType(s.getScoreType());
            rows.add(row);
        }

        String fileName = URLEncoder.encode(courseName + "_成绩单", StandardCharsets.UTF_8);
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setHeader("Content-Disposition", "attachment;filename*=UTF-8''" + fileName + ".xlsx");
        EasyExcel.write(response.getOutputStream(), ScoreExportRow.class).sheet("成绩单").doWrite(rows);
    }
}
