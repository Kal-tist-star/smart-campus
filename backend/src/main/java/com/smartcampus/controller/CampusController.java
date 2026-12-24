package com.smartcampus.controller;

import com.smartcampus.annotation.OperationLog;
import com.smartcampus.common.Result;
import com.smartcampus.service.*;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
@PreAuthorize("hasRole('ADMIN')")
public class CampusController {
    private final CampusEvents events;
    private final CalendarService calendar;
    private final CampusAssistant assistant;

    @GetMapping("/events/mine")
    @PreAuthorize("hasRole('STUDENT')")
    public Result<?> mine(Authentication auth) {
        return Result.ok(events.mine(auth.getName()));
    }

    @PostMapping("/events/{id}/{revision}/{action}")
    @PreAuthorize("hasRole('STUDENT')")
    public Result<Void> preference(Authentication auth,@PathVariable String id,@PathVariable int revision,@PathVariable String action) {
        events.preference(auth.getName(),id,revision,action);
        return Result.ok();
    }

    @PostMapping("/events/extract/{noticeId}")
    @OperationLog("本地提取公告待办草案")
    public Result<?> extract(@PathVariable long noticeId) { return Result.ok(assistant.drafts(noticeId)); }

    @PostMapping("/events/publish")
    @OperationLog("人工确认校园事件版本")
    public Result<?> publish(Authentication auth,@RequestBody CampusEvents.Draft draft) {
        return Result.ok(events.publish(auth.getName(),draft));
    }

    @GetMapping("/calendar/mine")
    @PreAuthorize("hasAnyRole('STUDENT','TEACHER','ADMIN')")
    public Result<?> lessons(Authentication auth) {
        String role=auth.getAuthorities().stream().map(a->a.getAuthority()).filter(a->a.startsWith("ROLE_"))
                .findFirst().orElseThrow().substring(5);
        return Result.ok(calendar.schedule(auth.getName(),role));
    }

    @GetMapping("/calendar/history")
    public Result<?> history() { return Result.ok(calendar.history()); }

    @PostMapping("/calendar/extract")
    @OperationLog("本地提取调休草案")
    public Result<?> parse(@RequestBody Map<String,String> request) {
        return Result.ok(assistant.parse(request.getOrDefault("text",""),calendar.terms()));
    }

    @PostMapping("/calendar/preview")
    @OperationLog("核对调休影响")
    public Result<?> preview(Authentication auth,@RequestBody CalendarService.Draft draft) {
        return Result.ok(calendar.preview(auth.getName(),draft));
    }

    public record Confirmation(String token,boolean confirmed) {}
    @PostMapping("/calendar/publish")
    @OperationLog("教务员确认校历变更")
    public Result<?> confirm(Authentication auth,@RequestBody Confirmation request) {
        return Result.ok(calendar.publish(auth.getName(),request.token(),request.confirmed()));
    }
}
