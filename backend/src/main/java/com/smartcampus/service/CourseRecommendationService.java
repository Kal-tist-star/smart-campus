package com.smartcampus.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartcampus.common.ForbiddenException;
import com.smartcampus.config.CurrentSemester;
import com.smartcampus.entity.Course;
import com.smartcampus.entity.Selection;
import com.smartcampus.entity.Student;
import com.smartcampus.entity.Teacher;
import com.smartcampus.mapper.CourseMapper;
import com.smartcampus.mapper.SelectionMapper;
import com.smartcampus.mapper.StudentMapper;
import com.smartcampus.mapper.TeacherMapper;
import com.smartcampus.util.ScheduleUtils;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 选课推荐（B 层的旗舰场景）：
 * 按时间偏好、学分接近度、容量、与已选课程冲突过滤，返回最多 3 门候选 + 推荐理由。
 */
@Service
public class CourseRecommendationService {

    public CoursePlanner.Result plan(String username, long targetId, String freeSlot) {
        if (freeSlot != null && !freeSlot.isBlank()
                && !freeSlot.matches("周[一二三四五六日](1-4|5-8|9-99|1-99)节"))
            throw new IllegalArgumentException("请选择有效的预留时段");
        Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, username));
        if (student == null) throw new ForbiddenException("仅学生账号可试算课表");
        List<Course> catalog = courseMapper.selectList(new LambdaQueryWrapper<Course>()
                .eq(Course::getSemester, currentSemester.value()).orderByAsc(Course::getId));
        List<Selection> active = selectionMapper.selectList(new LambdaQueryWrapper<Selection>()
                .eq(Selection::getStudentId, student.getId())
                .and(q -> q.eq(Selection::getStatus, Selection.STATUS_ACTIVE).or().isNull(Selection::getStatus)));
        return CoursePlanner.compare(catalog, active, targetId, freeSlot);
    }

    private final StudentMapper studentMapper;
    private final SelectionMapper selectionMapper;
    private final CourseMapper courseMapper;
    private final TeacherMapper teacherMapper;
    private final CurrentSemester currentSemester;

    public CourseRecommendationService(StudentMapper studentMapper, SelectionMapper selectionMapper,
                                       CourseMapper courseMapper, TeacherMapper teacherMapper,
                                       CurrentSemester currentSemester) {
        this.studentMapper = studentMapper;
        this.selectionMapper = selectionMapper;
        this.courseMapper = courseMapper;
        this.teacherMapper = teacherMapper;
        this.currentSemester = currentSemester;
    }

    public List<Map<String, Object>> recommend(String username, String day, String time,
                                               Double credits, String keyword) {
        return recommend(username, day, time, credits, keyword, 3);
    }

    public List<Map<String, Object>> recommend(String username, String day, String time,
                                               Double credits, String keyword, int limit) {
        Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, username));
        if (student == null) {
            // 角色语义收口（T-1.9）：登录身份不是学生 → 403，而不是 HTTP 200 + code=500
            throw new ForbiddenException("仅学生账号可使用选课推荐");
        }
        // 仅统计在选记录：已退课（status=0）不应继续占用学分与时间片，也不应阻止该课被重新推荐
        List<Selection> mine = selectionMapper.selectList(new LambdaQueryWrapper<Selection>()
                .eq(Selection::getStudentId, student.getId())
                .and(q -> q.eq(Selection::getStatus, Selection.STATUS_ACTIVE).or().isNull(Selection::getStatus)));
        List<Long> selectedIds = mine.stream().map(Selection::getCourseId).toList();
        List<Course> occupied = new ArrayList<>();
        double totalCredit = 0;
        for (Selection s : mine) {
            Course c = courseMapper.selectById(s.getCourseId());
            if (c == null || !currentSemester.isCurrent(c.getSemester())) {
                continue;
            }
            occupied.add(c);
            if (c.getCredit() != null) {
                totalCredit += c.getCredit();
            }
        }

        LambdaQueryWrapper<Course> q = new LambdaQueryWrapper<Course>()
                .eq(Course::getSemester, currentSemester.value());
        if (keyword != null && !keyword.isBlank()) {
            q.like(Course::getName, keyword);
        }
        List<Course> candidates = new ArrayList<>();
        List<Course> offerings = courseMapper.selectList(q);
        if (offerings.isEmpty()) return List.of();
        var timetable = new TeachingTimetable(courseMapper, selectedIds, offerings.stream().map(Course::getId).toList());
        var cancelled = courseMapper.cancelled(currentSemester.value());
        for (Course c : offerings) {
            if (cancelled.contains(c.getId())) continue;
            if (selectedIds.contains(c.getId())) {
                continue;
            }
            int selected = c.getSelectedCount() == null ? 0 : c.getSelectedCount();
            int capacity = c.getCapacity() == null ? 0 : c.getCapacity();
            if (capacity <= 0 || selected >= capacity) {
                continue;
            }
            if (occupied.stream().anyMatch(t -> timetable.overlaps(t, c))) {
                continue;
            }
            double credit = c.getCredit() == null ? 0 : c.getCredit();
            if (totalCredit + credit > SelectionService.MAX_CREDIT) {
                continue;
            }
            candidates.add(c);
        }
        candidates.sort(Comparator
                .comparingInt((Course c) -> timeScore(c, day, time)).reversed()
                .thenComparingDouble(c -> credits == null
                        ? 0 : Math.abs((c.getCredit() == null ? 0 : c.getCredit()) - credits))
                .thenComparingInt(c -> -remaining(c)));
        return candidates.stream()
                .limit(Math.max(1, Math.min(limit, 20)))
                .map(c -> toMap(c, day, time, credits))
                .toList();
    }

    private int timeScore(Course c, String day, String time) {
        if ((day == null || day.isBlank()) && (time == null || time.isBlank())) return 0;
        if (ScheduleUtils.matchesPreference(c.getScheduleTime(), day, time)) return 2;
        return day != null && !day.isBlank() && ScheduleUtils.matchesPreference(c.getScheduleTime(), day, null)
                ? 1 : 0;
    }

    private int remaining(Course c) {
        int selected = c.getSelectedCount() == null ? 0 : c.getSelectedCount();
        int capacity = c.getCapacity() == null ? 0 : c.getCapacity();
        return Math.max(0, capacity - selected);
    }

    private Map<String, Object> toMap(Course c, String day, String time, Double credits) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("courseId", c.getId());
        m.put("name", c.getName());
        m.put("credit", c.getCredit());
        m.put("scheduleTime", c.getScheduleTime());
        m.put("semester", c.getSemester());
        m.put("selectedCount", c.getSelectedCount());
        m.put("capacity", c.getCapacity());
        if (c.getTeacherId() != null) {
            Teacher teacher = teacherMapper.selectById(c.getTeacherId());
            m.put("teacherName", teacher == null ? null : teacher.getName());
        }
        List<String> reasons = new ArrayList<>();
        reasons.add(c.getScheduleTime() == null || c.getScheduleTime().isBlank()
                ? "尚未排课，请在排课后复核时间" : "与已选课程未发现排课冲突");
        String preference = (day == null ? "" : day) + (time == null ? "" : time);
        if (!preference.isBlank()) {
            boolean matches = timeScore(c, day, time) == 2;
            m.put("matchesTimePreference", matches);
            reasons.add(matches ? "时间符合「" + preference + "」"
                    : "备选，未完全匹配「" + preference + "」");
        }
        if (credits != null && c.getCredit() != null) {
            reasons.add("本课 " + c.getCredit() + " 学分，期望 " + credits + " 学分");
        }
        reasons.add("还有 " + remaining(c) + " 个名额");
        m.put("reason", String.join("，", reasons));
        return m;
    }
}
