package com.smartcampus.controller;

import com.alibaba.excel.EasyExcel;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.smartcampus.annotation.OperationLog;
import com.smartcampus.common.Result;
import com.smartcampus.dto.StudentExportRow;
import com.smartcampus.entity.Selection;
import com.smartcampus.entity.Student;
import com.smartcampus.entity.User;
import com.smartcampus.mapper.SelectionMapper;
import com.smartcampus.mapper.UserMapper;
import com.smartcampus.service.StudentService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

@RestController
@RequestMapping("/api/student")
public class StudentController {

    private final StudentService studentService;
    private final SelectionMapper selectionMapper;
    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;

    public StudentController(StudentService studentService, SelectionMapper selectionMapper,
                             UserMapper userMapper, PasswordEncoder passwordEncoder) {
        this.studentService = studentService;
        this.selectionMapper = selectionMapper;
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
    }

    /** 当前登录学生本人档案（学生页面用，只能查自己） */
    @GetMapping("/me")
    public Result<Student> me(Authentication authentication) {
        return Result.ok(studentService.getOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, authentication.getName())));
    }

    @GetMapping("/list")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<List<Student>> list() {
        return Result.ok(studentService.list());
    }

    @GetMapping("/page")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Page<Student>> page(@RequestParam(defaultValue = "1") long pageNum,
                                      @RequestParam(defaultValue = "10") long pageSize,
                                      @RequestParam(required = false) String keyword) {
        LambdaQueryWrapper<Student> wrapper = new LambdaQueryWrapper<>();
        wrapper.like(StringUtils.hasText(keyword), Student::getName, keyword)
               .or(StringUtils.hasText(keyword), w -> w.like(Student::getStudentNo, keyword))
               .orderByDesc(Student::getId);
        return Result.ok(studentService.page(new Page<>(pageNum, pageSize), wrapper));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Student> getById(@PathVariable Long id) {
        return Result.ok(studentService.getById(id));
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(rollbackFor = Exception.class)
    public Result<Void> save(@RequestBody Student student) {
        if (student.getStudentNo() == null || student.getStudentNo().isBlank()) {
            throw new RuntimeException("学号不能为空");
        }
        if (student.getName() == null || student.getName().isBlank()) {
            throw new RuntimeException("姓名不能为空");
        }
        Long exists = studentService.count(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, student.getStudentNo()));
        if (exists != null && exists > 0) {
            throw new RuntimeException("学号已存在");
        }
        User existsUser = userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getUsername, student.getStudentNo()));
        if (existsUser != null) {
            throw new RuntimeException("该学号已有登录账号，请检查是否重复");
        }
        studentService.save(student);
        // 新增学生时同步开通登录账号，默认密码 123456
        User user = new User();
        user.setUsername(student.getStudentNo());
        user.setPassword(passwordEncoder.encode("123456"));
        user.setRealName(student.getName());
        user.setRole("STUDENT");
        user.setStatus(1);
        userMapper.insert(user);
        return Result.ok();
    }

    @PutMapping
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(rollbackFor = Exception.class)
    public Result<Void> update(@RequestBody Student student) {
        if (student.getId() == null) {
            throw new RuntimeException("学生ID不能为空");
        }
        Student old = studentService.getById(student.getId());
        if (old == null) {
            throw new RuntimeException("学生不存在");
        }
        if (student.getStudentNo() != null && !student.getStudentNo().equals(old.getStudentNo())) {
            throw new RuntimeException("学号是登录账号，不允许直接修改");
        }
        studentService.updateById(student);
        if (student.getName() != null) {
            userMapper.update(null, new LambdaUpdateWrapper<User>()
                    .eq(User::getUsername, old.getStudentNo())
                    .set(User::getRealName, student.getName()));
        }
        return Result.ok();
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(rollbackFor = Exception.class)
    public Result<Void> delete(@PathVariable Long id) {
        Student student = studentService.getById(id);
        if (student == null) {
            throw new RuntimeException("学生不存在");
        }
        // 含已退课的历史记录一起算:学生删掉后这些记录会变成孤儿数据,必须一并拦住
        Long selections = selectionMapper.selectCount(new LambdaQueryWrapper<Selection>()
                .eq(Selection::getStudentId, id));
        if (selections != null && selections > 0) {
            throw new RuntimeException("该学生有选课/成绩记录，不能删除");
        }
        studentService.removeById(id);
        userMapper.delete(new LambdaQueryWrapper<User>()
                .eq(User::getUsername, student.getStudentNo()));
        return Result.ok();
    }

    /**
     * 管理员导出全部学生名单 Excel
     * GET /api/student/export
     */
    @GetMapping("/export")
    @PreAuthorize("hasRole('ADMIN')")
    @OperationLog("导出学生名单")
    public void exportStudents(HttpServletResponse response) throws Exception {
        List<Student> students = studentService.list(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<Student>()
                        .orderByAsc(Student::getStudentNo));
        List<StudentExportRow> rows = students.stream().map(s -> {
            StudentExportRow row = new StudentExportRow();
            row.setStudentNo(s.getStudentNo());
            row.setName(s.getName());
            row.setGender(s.getGender());
            row.setClassId(s.getClassId());
            row.setPhone(s.getPhone());
            return row;
        }).toList();

        String fileName = URLEncoder.encode("学生名单", StandardCharsets.UTF_8);
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setHeader("Content-Disposition", "attachment;filename*=UTF-8''" + fileName + ".xlsx");
        EasyExcel.write(response.getOutputStream(), StudentExportRow.class).sheet("学生名单").doWrite(rows);
    }
}
