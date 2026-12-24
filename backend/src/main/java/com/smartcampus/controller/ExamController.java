package com.smartcampus.controller;

import com.smartcampus.annotation.OperationLog;
import com.smartcampus.common.Result;
import com.smartcampus.dto.ApprovalSubmitRequest;
import com.smartcampus.service.ExamService;
import com.smartcampus.service.LeaveImpactService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
@ConditionalOnProperty(name="app.exam-enabled", matchIfMissing=true)
public class ExamController {
    private final ExamService exams;
    private final LeaveImpactService leave;

    @PostMapping("/leave/impact")
    @PreAuthorize("hasRole('STUDENT')")
    @OperationLog("核对本人请假影响")
    public Result<LeaveImpactService.Impact> impact(@RequestBody ApprovalSubmitRequest req, Authentication auth) {
        return Result.ok(leave.impact(auth.getName(),req.getStartDate(),req.getEndDate()));
    }

    @GetMapping("/exams/mine")
    @PreAuthorize("hasRole('STUDENT')")
    @OperationLog("查看本人考试")
    public Result<Map<String,Object>> mine(Authentication auth) {
        return Result.ok(exams.calendar(auth.getName()));
    }

    @PostMapping("/exams/check")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<ExamService.Check> check(@RequestBody List<ExamService.Session> rows) {
        return Result.ok(exams.check(rows,false));
    }

    @PostMapping("/exams/publish")
    @PreAuthorize("hasRole('ADMIN')")
    @OperationLog("发布考试名单")
    public Result<ExamService.Check> publish(@RequestBody List<ExamService.Session> rows) {
        return Result.ok(exams.check(rows,true));
    }
}
