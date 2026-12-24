package com.smartcampus.service;

import com.smartcampus.entity.Course;
import com.smartcampus.entity.Selection;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class CoursePlannerTest {
    static Course course(long id, String name, String slot, double credit) {
        Course c = new Course();
        c.setId(id);
        c.setName(name);
        c.setCredit(credit);
        c.setScheduleTime(slot);
        c.setSemester("2026-2027-1");
        c.setCapacity(10);
        c.setSelectedCount(1);
        return c;
    }

    static Selection held(long id, Integer score) {
        Selection row = new Selection();
        row.setCourseId(id);
        row.setStatus(Selection.STATUS_ACTIVE);
        if (score != null) row.setScore(BigDecimal.valueOf(score));
        return row;
    }

    @Test
    void comparesDirectSwapAndDropWithSeparateApprovalFlags() {
        Course old = course(1, "英语", "周一1-2节", 3);
        Course alt = course(2, "英语", "周四1-2节", 3);
        alt.setCapacity(1);
        Course target = course(3, "绘画", "周一2-3节", 2);
        Course alternateTarget = course(4, "绘画", "周五5-6节", 2);
        var catalog = List.of(old, alt, target, alternateTarget);
        var held = List.of(held(1, null));
        var result = CoursePlanner.compare(catalog, held, 3, null);
        assertThat(result.plans()).hasSize(3);
        assertThat(result.plans().get(0).target()).isEqualTo(alternateTarget);
        assertThat(result.plans().get(0).remove()).isNull();
        var swap = result.plans().get(1);
        assertThat(swap.remove()).isEqualTo(old);
        assertThat(swap.replacement()).isEqualTo(alt);
        assertThat(swap.replacementNeedsApproval()).isTrue();
        assertThat(swap.creditsAfter()).isEqualTo(5);
        assertThat(result.plans().get(2).creditsAfter()).isEqualTo(2);
        assertThat(CoursePlanner.compare(catalog, held, 3, "周五5-8节").plans()).hasSize(2);
    }

    @Test
    void scoredCoursesAndMultipleBlockersCannotBeRemoved() {
        var target = course(3, "绘画", "周一1-4节", 2);
        var heldCourse = course(1, "英语", "周一1-2节", 2);
        var result = CoursePlanner.compare(List.of(target, heldCourse), List.of(held(1, 0)), 3, null);
        assertThat(result.plans()).isEmpty();
        assertThat(result.reasons().get(0)).contains("已出成绩");
        var second = course(2, "数学", "周一3-4节", 2);
        result = CoursePlanner.compare(List.of(target, heldCourse, second),
                List.of(held(1, null), held(2, null)), 3, null);
        assertThat(result.plans()).isEmpty();
        assertThat(result.reasons().get(0)).contains("至少需要调整 2 门");
    }

    @Test
    void creditCapAndUnknownScheduleAreRespected() {
        var target = course(2, "绘画", "周二3-4节", 3);
        target.setCapacity(0);
        var old = course(1, "英语", "周一1-2节", 28);
        var result = CoursePlanner.compare(List.of(target, old), List.of(held(1, null)), 2, null);
        assertThat(result.plans()).hasSize(1);
        assertThat(result.plans().get(0).remove()).isEqualTo(old);
        assertThat(result.plans().get(0).targetNeedsApproval()).isTrue();
        target.setScheduleTime("待定");
        assertThat(CoursePlanner.compare(List.of(target), List.of(), 2, null).plans()).isEmpty();
    }
}
