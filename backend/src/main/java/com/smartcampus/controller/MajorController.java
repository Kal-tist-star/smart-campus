package com.smartcampus.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.smartcampus.common.Result;
import com.smartcampus.entity.Clazz;
import com.smartcampus.entity.Major;
import com.smartcampus.mapper.ClazzMapper;
import com.smartcampus.service.MajorService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/major")
@PreAuthorize("hasRole('ADMIN')")
public class MajorController {

    private final MajorService majorService;
    private final ClazzMapper clazzMapper;

    public MajorController(MajorService majorService, ClazzMapper clazzMapper) {
        this.majorService = majorService;
        this.clazzMapper = clazzMapper;
    }

    @GetMapping("/list")
    public Result<List<Major>> list() {
        return Result.ok(majorService.list());
    }

    @GetMapping("/page")
    public Result<Page<Major>> page(@RequestParam(defaultValue = "1") long pageNum,
                                    @RequestParam(defaultValue = "10") long pageSize) {
        return Result.ok(majorService.page(new Page<>(pageNum, pageSize)));
    }

    @GetMapping("/{id}")
    public Result<Major> getById(@PathVariable Long id) {
        return Result.ok(majorService.getById(id));
    }

    @PostMapping
    public Result<Void> save(@RequestBody Major major) {
        majorService.save(major);
        return Result.ok();
    }

    @PutMapping
    public Result<Void> update(@RequestBody Major major) {
        majorService.updateById(major);
        return Result.ok();
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        Long classes = clazzMapper.selectCount(new LambdaQueryWrapper<Clazz>()
                .eq(Clazz::getMajorId, id));
        if (classes != null && classes > 0) {
            throw new RuntimeException("专业下还有班级，不能删除");
        }
        majorService.removeById(id);
        return Result.ok();
    }
}
