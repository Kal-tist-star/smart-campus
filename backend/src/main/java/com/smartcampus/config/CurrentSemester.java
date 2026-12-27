package com.smartcampus.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 当前学期配置。
 *
 * 选课、退课、补选只对当前学期课程开放；历史学期课程保留查询和成绩，
 * 但不能再产生新的选课/退课行为。默认值与演示库种子一致。
 */
@Component
public class CurrentSemester {

    private final String semester;

    public CurrentSemester(@Value("${app.current-semester:2026-2027-1}") String semester) {
        if (semester == null || !semester.matches("\\d{4}-\\d{4}-[12]")
                || Integer.parseInt(semester.substring(5, 9)) != Integer.parseInt(semester.substring(0, 4)) + 1)
            throw new IllegalArgumentException("CURRENT_SEMESTER 必须为连续学年与学期（示例：2026-2027-1）");
        this.semester = semester;
    }

    public String value() {
        return semester;
    }

    public boolean isCurrent(String courseSemester) {
        return semester.equals(courseSemester);
    }
}
