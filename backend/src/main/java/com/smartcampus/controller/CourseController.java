package com.smartcampus.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartcampus.common.Result;
import com.smartcampus.entity.Course;
import com.smartcampus.entity.Selection;
import com.smartcampus.entity.Teacher;
import com.smartcampus.mapper.SelectionMapper;
import com.smartcampus.mapper.TeacherMapper;
import com.smartcampus.service.CourseService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.util.StringUtils;
import com.smartcampus.entity.Student;
import com.smartcampus.mapper.StudentMapper;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/course")
public class CourseController {

    private final CourseService courseService;
    private final TeacherMapper teacherMapper;
    private final SelectionMapper selectionMapper;
    private final StudentMapper studentMapper;

    public CourseController(CourseService courseService, TeacherMapper teacherMapper,
                            SelectionMapper selectionMapper, StudentMapper studentMapper) {
        this.courseService = courseService;
        this.teacherMapper = teacherMapper;
        this.selectionMapper = selectionMapper;
        this.studentMapper = studentMapper;
    }

    @GetMapping("/list")
    public Result<List<Course>> list() {
        return Result.ok(courseService.list());
    }

    @GetMapping("/page")
    public Result<Page<Course>> page(@RequestParam(defaultValue = "1") long pageNum,
                                     @RequestParam(defaultValue = "10") long pageSize,
                                     @RequestParam(required = false) String keyword,
                                     @RequestParam(required = false) String semester) {
        LambdaQueryWrapper<Course> wrapper = new LambdaQueryWrapper<>();
        wrapper.like(StringUtils.hasText(keyword), Course::getName, keyword)
               .eq(StringUtils.hasText(semester), Course::getSemester, semester)
               .orderByDesc(Course::getId);
        return Result.ok(courseService.page(new Page<>(pageNum, pageSize), wrapper));
    }

    @GetMapping("/{id}")
    public Result<Course> getById(@PathVariable Long id) {
        return Result.ok(courseService.getById(id));
    }

    /** 教师成绩录入用：只返回本人授课课程；管理员返回全部 */
    @GetMapping("/mine")
    public Result<List<Course>> mine(Authentication authentication) {
        boolean admin = authentication.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
        if (admin) {
            return Result.ok(courseService.list());
        }
        Teacher teacher = teacherMapper.selectOne(new LambdaQueryWrapper<Teacher>()
                .eq(Teacher::getTeacherNo, authentication.getName()));
        if (teacher == null) {
            return Result.ok(List.of());
        }
        return Result.ok(courseService.list(new LambdaQueryWrapper<Course>()
                .eq(Course::getTeacherId, teacher.getId())
                .orderByAsc(Course::getId)));
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Void> save(@RequestBody Course course) {
        validate(course);
        if (course.getSelectedCount() == null) {
            course.setSelectedCount(0);
        }
        courseService.save(course);
        return Result.ok();
    }

    @PutMapping
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Void> update(@RequestBody Course course) {
        validate(course);
        if (course.getId() != null) {
            Course old = courseService.getById(course.getId());
            if (old != null && old.getSelectedCount() != null
                    && course.getCapacity() != null
                    && course.getCapacity() < old.getSelectedCount()) {
                throw new RuntimeException("容量不能小于当前已选人数（" + old.getSelectedCount() + "）");
            }
        }
        courseService.updateById(course);
        return Result.ok();
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Void> delete(@PathVariable Long id) {
        Course course = courseService.getById(id);
        if (course == null) {
            throw new RuntimeException("课程不存在");
        }
        // 含已退课的历史记录一起算:课程删掉后这些记录会变成孤儿数据,必须一并拦住
        Long selected = selectionMapper.selectCount(new LambdaQueryWrapper<Selection>()
                .eq(Selection::getCourseId, id));
        if ((selected != null && selected > 0)
                || (course.getSelectedCount() != null && course.getSelectedCount() > 0)) {
            throw new RuntimeException("《" + course.getName() + "》已有学生选课，不能删除");
        }
        courseService.removeById(id);
        return Result.ok();
    }

    /**
     * 课表查询：学生返回已选课程课表，教师返回授课课表，管理员返回全部有排课信息的课程
     * GET /api/course/schedule/mine?semester=2026-2027-1
     */
    @GetMapping("/schedule/mine")
    public Result<List<Course>> scheduleMine(
            @RequestParam(required = false) String semester,
            Authentication authentication) {
        boolean isAdmin = authentication.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
        boolean isTeacher = authentication.getAuthorities().stream()
                .anyMatch(a -> "ROLE_TEACHER".equals(a.getAuthority()));

        LambdaQueryWrapper<Course> wrapper = new LambdaQueryWrapper<Course>()
                .isNotNull(Course::getWeekday)
                .eq(StringUtils.hasText(semester), Course::getSemester, semester)
                .orderByAsc(Course::getWeekday)
                .orderByAsc(Course::getSectionStart);

        if (isAdmin) {
            return Result.ok(courseService.list(wrapper));
        }

        if (isTeacher) {
            Teacher teacher = teacherMapper.selectOne(new LambdaQueryWrapper<Teacher>()
                    .eq(Teacher::getTeacherNo, authentication.getName()));
            if (teacher == null) return Result.ok(List.of());
            wrapper.eq(Course::getTeacherId, teacher.getId());
            return Result.ok(courseService.list(wrapper));
        }

        // 学生：取已选(status=1)课程ID，再查课表
        Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, authentication.getName()));
        if (student == null) return Result.ok(List.of());
        List<Long> courseIds = selectionMapper.selectList(new LambdaQueryWrapper<Selection>()
                .eq(Selection::getStudentId, student.getId())
                .eq(Selection::getStatus, Selection.STATUS_ACTIVE))
                .stream().map(Selection::getCourseId).toList();
        if (courseIds.isEmpty()) return Result.ok(List.of());
        wrapper.in(Course::getId, courseIds);
        return Result.ok(courseService.list(wrapper));
    }

    private void validate(Course course) {
        if (course.getName() == null || course.getName().isBlank()) {
            throw new RuntimeException("课程名称不能为空");
        }
        if (course.getCredit() == null || course.getCredit() <= 0) {
            throw new RuntimeException("学分必须大于 0");
        }
        if (course.getCapacity() == null || course.getCapacity() <= 0) {
            throw new RuntimeException("课程容量必须大于 0");
        }
        if (course.getSemester() == null || course.getSemester().isBlank()) {
            throw new RuntimeException("请填写课程所属学期");
        }
        if (course.getTeacherId() != null && teacherMapper.selectById(course.getTeacherId()) == null) {
            throw new RuntimeException("任课教师不存在");
        }
    }
}
