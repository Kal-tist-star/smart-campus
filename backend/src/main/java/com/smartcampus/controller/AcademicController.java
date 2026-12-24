package com.smartcampus.controller;

import com.smartcampus.annotation.OperationLog;
import com.smartcampus.common.Result;
import com.smartcampus.service.AcademicProgressService;
import com.smartcampus.service.GeneralElectiveService;
import com.smartcampus.service.RemedyService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** 阶段 D：毕业进度、挂科补救、通识补选。本人数据只取登录态；方案发布与停开仅限教务员。 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class AcademicController {
    private final AcademicProgressService progress;
    private final RemedyService remedy;
    private final GeneralElectiveService general;

    @GetMapping("/academic/progress/me")
    @PreAuthorize("hasRole('STUDENT')")
    public Result<?> progress(Authentication auth) { return Result.ok(progress.progress(auth.getName())); }

    @GetMapping("/academic/progress/trace")
    @PreAuthorize("hasRole('STUDENT')")
    public Result<?> trace(Authentication auth, @RequestParam String code) {
        return Result.ok(progress.trace(auth.getName(), code));
    }

    @GetMapping("/academic/remedies")
    @PreAuthorize("hasRole('STUDENT')")
    public Result<?> remedies(Authentication auth) { return Result.ok(remedy.plan(auth.getName())); }

    @GetMapping("/general-elective/me")
    @PreAuthorize("hasRole('STUDENT')")
    public Result<?> general(Authentication auth) { return Result.ok(general.status(auth.getName())); }

    @PostMapping("/general-elective/select")
    @PreAuthorize("hasRole('STUDENT')")
    @OperationLog("通识选修补选")
    public Result<?> select(Authentication auth, @RequestBody GeneralElectiveService.SelectRequest request) {
        return Result.ok(general.submit(auth.getName(), request));
    }

    @PostMapping("/general-elective/cancel")
    @PreAuthorize("hasRole('ADMIN')")
    @OperationLog("停开课程")
    public Result<?> cancel(Authentication auth, @RequestBody Map<String, Object> body) {
        return Result.ok(general.cancelCourse(Long.parseLong(String.valueOf(body.get("courseId"))),
                body.get("reason") instanceof String reason ? reason.strip() : null, auth.getName()));
    }

    @GetMapping("/academic/plans")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<?> plans() { return Result.ok(progress.listPlans()); }

    @PostMapping("/academic/plans/{id}/check")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<?> check(@PathVariable long id) { return Result.ok(progress.check(id)); }

    @PostMapping("/academic/plans/{id}/publish")
    @PreAuthorize("hasRole('ADMIN')")
    @OperationLog("发布培养方案")
    public Result<?> publish(Authentication auth, @PathVariable long id) {
        return Result.ok(progress.publish(id, auth.getName()));
    }
}
