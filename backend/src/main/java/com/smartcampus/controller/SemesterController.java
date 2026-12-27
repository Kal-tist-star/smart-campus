package com.smartcampus.controller;

import com.smartcampus.common.Result;
import com.smartcampus.config.CurrentSemester;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Non-personal boot metadata; never includes student or institutional records. */
@RestController
public class SemesterController {
    private final CurrentSemester semester;

    public SemesterController(CurrentSemester semester) {
        this.semester = semester;
    }

    @GetMapping("/api/config/semester")
    public Result<Map<String, String>> current() {
        return Result.ok(Map.of("semester", semester.value()));
    }
}
