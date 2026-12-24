package com.smartcampus.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.smartcampus.common.Result;
import com.smartcampus.entity.Clazz;
import com.smartcampus.entity.Student;
import com.smartcampus.mapper.StudentMapper;
import com.smartcampus.service.ClazzService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/clazz")
@PreAuthorize("hasRole('ADMIN')")
public class ClazzController {

    private final ClazzService clazzService;
    private final StudentMapper studentMapper;

    public ClazzController(ClazzService clazzService, StudentMapper studentMapper) {
        this.clazzService = clazzService;
        this.studentMapper = studentMapper;
    }

    @GetMapping("/list")
    public Result<List<Clazz>> list() {
        return Result.ok(clazzService.list());
    }

    @GetMapping("/page")
    public Result<Page<Clazz>> page(@RequestParam(defaultValue = "1") long pageNum,
                                    @RequestParam(defaultValue = "10") long pageSize) {
        return Result.ok(clazzService.page(new Page<>(pageNum, pageSize)));
    }

    @GetMapping("/{id}")
    public Result<Clazz> getById(@PathVariable Long id) {
        return Result.ok(clazzService.getById(id));
    }

    @PostMapping
    public Result<Void> save(@RequestBody Clazz clazz) {
        clazzService.save(clazz);
        return Result.ok();
    }

    @PutMapping
    public Result<Void> update(@RequestBody Clazz clazz) {
        clazzService.updateById(clazz);
        return Result.ok();
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        Long students = studentMapper.selectCount(new LambdaQueryWrapper<Student>()
                .eq(Student::getClassId, id));
        if (students != null && students > 0) {
            throw new RuntimeException("班级下还有学生，不能删除");
        }
        clazzService.removeById(id);
        return Result.ok();
    }
}
