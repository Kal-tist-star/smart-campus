package com.smartcampus.controller;

import com.smartcampus.common.Result;
import com.smartcampus.service.WarningService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 学业预警接口。
 *
 * <p>列表给教师/管理员看；check 是手动触发一次全量检测，方便演示与验收
 * （定时任务每天只在 8 点跑一次，没有它无法即时验证）。</p>
 */
@Slf4j
@RestController
@RequestMapping("/api/warning")
public class WarningController {

    private final WarningService warningService;

    public WarningController(WarningService warningService) {
        this.warningService = warningService;
    }

    /** 预警列表：GPA 升序、挂科数降序，最危险的在最前；semester 不传取当前学期 */
    @GetMapping("/list")
    @PreAuthorize("hasAnyRole('ADMIN','TEACHER')")
    public Result<List<Map<String, Object>>> list(
            @RequestParam(required = false) String semester) {
        return Result.ok(warningService.list(semester));
    }

    /** 手动触发一次检测，同步返回本次扫描/命中/新增/更新/通知/LLM 使用情况 */
    @PostMapping("/check")
    @PreAuthorize("hasAnyRole('ADMIN','TEACHER')")
    public Result<Map<String, Object>> check(
            @RequestParam(required = false) String semester) {
        Map<String, Object> summary = warningService.checkAndGenerate(semester);
        log.info("手动触发学业预警检测: {}", summary);
        return Result.ok(summary);
    }
}
