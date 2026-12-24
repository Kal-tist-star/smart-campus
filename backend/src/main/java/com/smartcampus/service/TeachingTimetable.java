package com.smartcampus.service;

import com.smartcampus.entity.Course;
import com.smartcampus.mapper.CourseMapper;
import com.smartcampus.mapper.CourseMapper.Session;
import com.smartcampus.util.ScheduleUtils;
import java.util.*;
import java.util.stream.Collectors;

/** 双方均有实际课次时以校历为准，否则保留固定课表校验。 */
public class TeachingTimetable {
    private final Map<Long, List<Session>> byCourse;

    public TeachingTimetable(CourseMapper mapper, Collection<Long> selected, Collection<Long> targets) {
        var ids = new ArrayList<>(selected);
        ids.addAll(targets);
        byCourse = mapper.sessions(ids).stream().collect(Collectors.groupingBy(Session::courseId));
    }

    public boolean overlaps(Course a, Course b) {
        var left = byCourse.get(a.getId());
        var right = byCourse.get(b.getId());
        if (left == null || right == null) return ScheduleUtils.conflicts(a.getScheduleTime(), b.getScheduleTime());
        for (var x : left) for (var y : right) {
            if (x.active() && y.active() && x.date().equals(y.date())
                    && ScheduleUtils.conflicts(slot(x), slot(y))) return true;
        }
        return false;
    }

    private String slot(Session session) {
        return "周" + "一二三四五六日".charAt(session.date().getDayOfWeek().getValue() - 1)
                + session.section().replace("节", "") + "节";
    }
}
