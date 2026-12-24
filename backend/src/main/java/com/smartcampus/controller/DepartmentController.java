package com.smartcampus.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.smartcampus.common.Result;
import com.smartcampus.entity.Department;
import com.smartcampus.entity.Major;
import com.smartcampus.entity.Teacher;
import com.smartcampus.mapper.MajorMapper;
import com.smartcampus.mapper.TeacherMapper;
import com.smartcampus.service.DepartmentService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/department")
@PreAuthorize("hasRole('ADMIN')")
public class DepartmentController {

    private final DepartmentService departmentService;
    private final MajorMapper majorMapper;
    private final TeacherMapper teacherMapper;

    public DepartmentController(DepartmentService departmentService, MajorMapper majorMapper,
                                TeacherMapper teacherMapper) {
        this.departmentService = departmentService;
        this.majorMapper = majorMapper;
        this.teacherMapper = teacherMapper;
    }

    @GetMapping("/list")
    public Result<List<Department>> list() {
        return Result.ok(departmentService.list());
    }

    @GetMapping("/page")
    public Result<Page<Department>> page(@RequestParam(defaultValue = "1") long pageNum,
                                         @RequestParam(defaultValue = "10") long pageSize) {
        return Result.ok(departmentService.page(new Page<>(pageNum, pageSize)));
    }

    @GetMapping("/{id}")
    public Result<Department> getById(@PathVariable Long id) {
        return Result.ok(departmentService.getById(id));
    }

    @PostMapping
    public Result<Void> save(@RequestBody Department department) {
        departmentService.save(department);
        return Result.ok();
    }

    @PutMapping
    public Result<Void> update(@RequestBody Department department) {
        departmentService.updateById(department);
        return Result.ok();
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        Long majors = majorMapper.selectCount(new LambdaQueryWrapper<Major>()
                .eq(Major::getDepartmentId, id));
        Long teachers = teacherMapper.selectCount(new LambdaQueryWrapper<Teacher>()
                .eq(Teacher::getDepartmentId, id));
        if ((majors != null && majors > 0) || (teachers != null && teachers > 0)) {
            throw new RuntimeException("院系下还有专业或教师，不能删除");
        }
        departmentService.removeById(id);
        return Result.ok();
    }
}
