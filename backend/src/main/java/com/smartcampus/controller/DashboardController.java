package com.smartcampus.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.smartcampus.common.Result;
import com.smartcampus.entity.AiChatLog;
import com.smartcampus.entity.Course;
import com.smartcampus.entity.Selection;
import com.smartcampus.entity.Teacher;
import com.smartcampus.entity.User;
import com.smartcampus.mapper.AiChatLogMapper;
import com.smartcampus.mapper.CourseMapper;
import com.smartcampus.mapper.NoticeMapper;
import com.smartcampus.mapper.SelectionMapper;
import com.smartcampus.mapper.TeacherMapper;
import com.smartcampus.mapper.UserMapper;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 数据看板聚合接口:平台规模、成绩分布、热门课程与 AI 调用趋势
 */
@RestController
@RequestMapping("/api/dashboard")
public class DashboardController {

    private final UserMapper userMapper;
    private final CourseMapper courseMapper;
    private final SelectionMapper selectionMapper;
    private final NoticeMapper noticeMapper;
    private final AiChatLogMapper aiChatLogMapper;
    private final TeacherMapper teacherMapper;

    public DashboardController(UserMapper userMapper, CourseMapper courseMapper,
                               SelectionMapper selectionMapper, NoticeMapper noticeMapper,
                               AiChatLogMapper aiChatLogMapper, TeacherMapper teacherMapper) {
        this.userMapper = userMapper;
        this.courseMapper = courseMapper;
        this.selectionMapper = selectionMapper;
        this.noticeMapper = noticeMapper;
        this.aiChatLogMapper = aiChatLogMapper;
        this.teacherMapper = teacherMapper;
    }

    @GetMapping("/summary")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Map<String, Object>> summary() {
        Map<String, Object> data = new LinkedHashMap<>();

        // 平台规模
        data.put("userCount", userMapper.selectCount(null));
        data.put("courseCount", courseMapper.selectCount(null));
        data.put("selectionCount", selectionMapper.selectCount(new QueryWrapper<Selection>()
                .eq("status", Selection.STATUS_ACTIVE)));
        data.put("noticeCount", noticeMapper.selectCount(null));
        List<Map<String, Object>> roleRows = userMapper.selectMaps(new QueryWrapper<User>()
                .select("role, COUNT(*) AS cnt").groupBy("role"));
        Map<String, Long> roleCounts = new LinkedHashMap<>();
        for (Map<String, Object> row : roleRows) {
            roleCounts.put(String.valueOf(row.get("role")),
                    ((Number) row.get("cnt")).longValue());
        }
        data.put("roleCounts", roleCounts);

        // 成绩分布(分档)
        List<Map<String, Object>> scoreRows = selectionMapper.selectMaps(new QueryWrapper<Selection>()
                .select("CASE WHEN score >= 90 THEN '90-100' WHEN score >= 85 THEN '85-89' "
                        + "WHEN score >= 80 THEN '80-84' WHEN score >= 70 THEN '70-79' "
                        + "WHEN score >= 60 THEN '60-69' ELSE '60以下' END AS bucket, "
                        + "COUNT(*) AS cnt")
                .isNotNull("score")
                .groupBy("bucket"));
        data.put("scoreDist", scoreRows);

        // 热门课程(按已选人数 Top5)
        List<Course> hot = courseMapper.selectList(new QueryWrapper<Course>()
                .select("name", "selected_count")
                .gt("selected_count", 0)
                .orderByDesc("selected_count")
                .last("LIMIT 5"));
        data.put("hotCourses", hot);

        // AI 调用趋势(近 14 天,按天计数)
        List<Map<String, Object>> trend = aiChatLogMapper.selectMaps(new QueryWrapper<AiChatLog>()
                .select("DATE(create_time) AS day, COUNT(*) AS cnt")
                .groupBy("day")
                .orderByAsc("day")
                .last("LIMIT 14"));
        data.put("aiTrend", trend);
        return Result.ok(data);
    }

    /**
     * 教师端成绩分布看板:教师只看本人授课课程,管理员查看全部课程
     * 统计口径:status=1 的有效选课计入选课人数,score 非空计入已录成绩人数
     */
    @GetMapping("/teacher")
    @PreAuthorize("hasAnyRole('ADMIN','TEACHER')")
    public Result<Map<String, Object>> teacher(Authentication authentication) {
        // 先确定可见课程范围:管理员查看全部,教师按工号定位本人
        LambdaQueryWrapper<Course> courseQuery = new LambdaQueryWrapper<Course>()
                .orderByAsc(Course::getId);
        if (!isAdmin(authentication)) {
            Teacher teacher = teacherMapper.selectOne(new LambdaQueryWrapper<Teacher>()
                    .eq(Teacher::getTeacherNo, authentication.getName()));
            if (teacher == null) {
                return Result.ok(emptyTeacherDashboard());
            }
            courseQuery.eq(Course::getTeacherId, teacher.getId());
        }
        List<Course> courses = courseMapper.selectList(courseQuery);

        // 有效选课一次取出后按课程分组,避免逐课查询;只取统计需要的两列
        Map<Long, List<Selection>> selectionByCourse = new HashMap<>();
        if (!courses.isEmpty()) {
            List<Long> courseIds = courses.stream().map(Course::getId).toList();
            List<Selection> selections = selectionMapper.selectList(new LambdaQueryWrapper<Selection>()
                    .select(Selection::getCourseId, Selection::getScore)
                    .in(Selection::getCourseId, courseIds)
                    .eq(Selection::getStatus, Selection.STATUS_ACTIVE));
            for (Selection selection : selections) {
                selectionByCourse.computeIfAbsent(selection.getCourseId(), key -> new ArrayList<>())
                        .add(selection);
            }
        }

        List<Map<String, Object>> courseViews = new ArrayList<>();
        double passRateSum = 0;
        int coursesWithScores = 0;  // 有成绩的课程数
        long totalStudents = 0;
        long scoredStudents = 0;
        for (Course course : courses) {
            List<Selection> rows = selectionByCourse.getOrDefault(course.getId(), List.of());
            int total = rows.size();
            int scored = 0;
            int passed = 0;
            int bucket90 = 0;
            int bucket80 = 0;
            int bucket70 = 0;
            int bucket60 = 0;
            int bucketLow = 0;
            double scoreSum = 0;
            for (Selection row : rows) {
                if (row.getScore() == null) {
                    continue;
                }
                double score = row.getScore().doubleValue();
                scored++;
                scoreSum += score;
                if (score >= 60) {
                    passed++;
                }
                if (score >= 90) {
                    bucket90++;
                } else if (score >= 80) {
                    bucket80++;
                } else if (score >= 70) {
                    bucket70++;
                } else if (score >= 60) {
                    bucket60++;
                } else {
                    bucketLow++;
                }
            }

            // 均分保留 1 位小数,无人有成绩时返回 null
            Double avgScore = scored == 0 ? null : Math.round(scoreSum / scored * 10) / 10.0;
            // 及格率用 0~1 小数,保留 4 位,无人有成绩时记 0
            double passRate = scored == 0 ? 0.0
                    : Math.round((double) passed / scored * 10000) / 10000.0;

            Map<String, Integer> distribution = new LinkedHashMap<>();
            distribution.put("90-100", bucket90);
            distribution.put("80-89", bucket80);
            distribution.put("70-79", bucket70);
            distribution.put("60-69", bucket60);
            distribution.put("below60", bucketLow);

            Map<String, Object> view = new LinkedHashMap<>();
            view.put("courseId", course.getId());
            view.put("courseName", course.getName());
            view.put("semester", course.getSemester());
            view.put("totalStudents", total);
            view.put("scoredStudents", scored);
            view.put("avgScore", avgScore);
            view.put("passRate", passRate);
            view.put("distribution", distribution);
            courseViews.add(view);

            // 只统计有成绩的课程的及格率
            if (scored > 0) {
                passRateSum += passRate;
                coursesWithScores++;
            }
            totalStudents += total;
            scoredStudents += scored;
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("courseCount", courseViews.size());
        // 平均及格率只统计有成绩的课程
        summary.put("avgPassRate", coursesWithScores == 0 ? 0.0
                : Math.round(passRateSum / coursesWithScores * 10000) / 10000.0);
        summary.put("totalStudents", totalStudents);
        summary.put("scoredStudents", scoredStudents);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("summary", summary);
        data.put("courses", courseViews);
        return Result.ok(data);
    }

    /** 判断当前登录用户是否为管理员,与 SelectionController 的身份校验保持一致 */
    private boolean isAdmin(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch("ROLE_ADMIN"::equals);
    }

    /** 教师档案不存在时的空看板,课程列表必须是空数组而非 null */
    private Map<String, Object> emptyTeacherDashboard() {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("courseCount", 0);
        summary.put("avgPassRate", 0.0);
        summary.put("totalStudents", 0);
        summary.put("scoredStudents", 0);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("summary", summary);
        data.put("courses", new ArrayList<>());
        return data;
    }
}
