package com.smartcampus.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.smartcampus.common.Result;
import com.smartcampus.entity.Clazz;
import com.smartcampus.entity.Course;
import com.smartcampus.entity.Teacher;
import com.smartcampus.entity.User;
import com.smartcampus.mapper.ClazzMapper;
import com.smartcampus.mapper.CourseMapper;
import com.smartcampus.mapper.UserMapper;
import com.smartcampus.service.TeacherService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/teacher")
@PreAuthorize("hasRole('ADMIN')")
public class TeacherController {

    private final TeacherService teacherService;
    private final CourseMapper courseMapper;
    private final ClazzMapper clazzMapper;
    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;

    public TeacherController(TeacherService teacherService, CourseMapper courseMapper,
                             ClazzMapper clazzMapper, UserMapper userMapper,
                             PasswordEncoder passwordEncoder) {
        this.teacherService = teacherService;
        this.courseMapper = courseMapper;
        this.clazzMapper = clazzMapper;
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
    }

    @GetMapping("/list")
    public Result<List<Teacher>> list() {
        return Result.ok(teacherService.list());
    }

    @GetMapping("/page")
    public Result<Page<Teacher>> page(@RequestParam(defaultValue = "1") long pageNum,
                                      @RequestParam(defaultValue = "10") long pageSize) {
        return Result.ok(teacherService.page(new Page<>(pageNum, pageSize)));
    }

    @GetMapping("/{id}")
    public Result<Teacher> getById(@PathVariable Long id) {
        return Result.ok(teacherService.getById(id));
    }

    @PostMapping
    @Transactional(rollbackFor = Exception.class)
    public Result<Void> save(@RequestBody Teacher teacher) {
        if (teacher.getTeacherNo() == null || teacher.getTeacherNo().isBlank()) {
            throw new RuntimeException("工号不能为空");
        }
        if (teacher.getName() == null || teacher.getName().isBlank()) {
            throw new RuntimeException("姓名不能为空");
        }
        Long exists = teacherService.count(new LambdaQueryWrapper<Teacher>()
                .eq(Teacher::getTeacherNo, teacher.getTeacherNo()));
        if (exists != null && exists > 0) {
            throw new RuntimeException("工号已存在");
        }
        User existsUser = userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getUsername, teacher.getTeacherNo()));
        if (existsUser != null) {
            throw new RuntimeException("该工号已有登录账号，请检查是否重复");
        }
        teacherService.save(teacher);
        // 新增教师时同步开通登录账号，默认密码 123456
        User user = new User();
        user.setUsername(teacher.getTeacherNo());
        user.setPassword(passwordEncoder.encode("123456"));
        user.setRealName(teacher.getName());
        user.setRole("TEACHER");
        user.setStatus(1);
        userMapper.insert(user);
        return Result.ok();
    }

    @PutMapping
    @Transactional(rollbackFor = Exception.class)
    public Result<Void> update(@RequestBody Teacher teacher) {
        if (teacher.getId() == null) {
            throw new RuntimeException("教师ID不能为空");
        }
        Teacher old = teacherService.getById(teacher.getId());
        if (old == null) {
            throw new RuntimeException("教师不存在");
        }
        if (teacher.getTeacherNo() != null && !teacher.getTeacherNo().equals(old.getTeacherNo())) {
            throw new RuntimeException("工号是登录账号，不允许直接修改");
        }
        teacherService.updateById(teacher);
        if (teacher.getName() != null) {
            userMapper.update(null, new LambdaUpdateWrapper<User>()
                    .eq(User::getUsername, old.getTeacherNo())
                    .set(User::getRealName, teacher.getName()));
        }
        return Result.ok();
    }

    @DeleteMapping("/{id}")
    @Transactional(rollbackFor = Exception.class)
    public Result<Void> delete(@PathVariable Long id) {
        Teacher teacher = teacherService.getById(id);
        if (teacher == null) {
            throw new RuntimeException("教师不存在");
        }
        Long courses = courseMapper.selectCount(new LambdaQueryWrapper<Course>()
                .eq(Course::getTeacherId, id));
        Long counselorClasses = clazzMapper.selectCount(new LambdaQueryWrapper<Clazz>()
                .eq(Clazz::getCounselorId, id));
        if ((courses != null && courses > 0) || (counselorClasses != null && counselorClasses > 0)) {
            throw new RuntimeException("该教师仍有授课课程或担任班级辅导员，不能删除");
        }
        teacherService.removeById(id);
        userMapper.delete(new LambdaQueryWrapper<User>()
                .eq(User::getUsername, teacher.getTeacherNo()));
        return Result.ok();
    }
}
