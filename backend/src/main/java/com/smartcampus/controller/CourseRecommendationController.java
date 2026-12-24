package com.smartcampus.controller;

import com.smartcampus.common.Result;
import com.smartcampus.service.CourseRecommendationService;
import com.smartcampus.service.CoursePlanner;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
public class CourseRecommendationController {
    private final CourseRecommendationService recommendations;

    public CourseRecommendationController(CourseRecommendationService recommendations) {
        this.recommendations = recommendations;
    }

    @GetMapping("/api/ai/course-recommendations")
    @PreAuthorize("hasRole('STUDENT')")
    public Result<List<Map<String, Object>>> forStudent(
            Authentication authentication,
            @RequestParam(required = false) String day,
            @RequestParam(required = false) String time,
            @RequestParam(required = false) Double credits,
            @RequestParam(required = false) String keyword) {
        return Result.ok(recommendations.recommend(authentication.getName(), day, time, credits, keyword));
    }

    @GetMapping("/api/selection/plan")
    @PreAuthorize("hasRole('STUDENT')")
    public Result<CoursePlanner.Result> plan(Authentication authentication, @RequestParam long targetId,
                                             @RequestParam(required = false) String freeSlot) {
        return Result.ok(recommendations.plan(authentication.getName(), targetId, freeSlot));
    }
}
