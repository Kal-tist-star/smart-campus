package com.smartcampus.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScheduleUtilsTest {

    @Test
    void requestedWeekdayAndPeriodMustMatchOneSlot() {
        assertTrue(ScheduleUtils.matchesPreference("周三5-6节", "星期三", "下午"));
        assertFalse(ScheduleUtils.matchesPreference("周三1-2节", "周三", "下午"));
        assertFalse(ScheduleUtils.matchesPreference("周三1-2节,周四5-6节", "周三", "下午"));
        assertTrue(ScheduleUtils.matchesPreference("周一9-10节", null, "晚上"));
        assertTrue(ScheduleUtils.matchesPreference("周一5-6节", null, "5-6节"));
        assertFalse(ScheduleUtils.matchesPreference(null, "周三", "下午"));
    }

    @Test
    void sameSlotConflicts() {
        assertTrue(ScheduleUtils.conflicts("周一1-2节", "周一1-2节"));
    }

    @Test
    void overlappingPeriodRangeConflicts() {
        assertTrue(ScheduleUtils.conflicts("周一1-3节", "周一1-2节"));
        assertTrue(ScheduleUtils.conflicts("周一2-4节", "周一3-5节"));
    }

    @Test
    void adjacentPeriodsDoNotConflict() {
        assertFalse(ScheduleUtils.conflicts("周一1-2节", "周一3-4节"));
    }

    @Test
    void differentDaysDoNotConflict() {
        assertFalse(ScheduleUtils.conflicts("周一1-2节", "周二1-2节"));
    }

    @Test
    void multipleSegmentsAreComparedIndividually() {
        assertTrue(ScheduleUtils.conflicts("周一1-2节,周三5-6节", "周三5-6节"));
        assertFalse(ScheduleUtils.conflicts("周一1-2节,周三5-6节", "周二3-4节"));
    }

    @Test
    void unparseableFormatFallsBackToExactMatch() {
        assertTrue(ScheduleUtils.conflicts("周一上午", "周一上午"));
        assertFalse(ScheduleUtils.conflicts("周一上午", "周二上午"));
    }
}
