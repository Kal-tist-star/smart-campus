package com.smartcampus.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ApprovalRoutingServiceTest {

    private final ApprovalRoutingService svc = new ApprovalRoutingService();

    @Test
    void leave_short_uses_only_counselor() {
        var plans = svc.resolveForTest("LEAVE", new ApprovalRoutingService.Ctx(
                null, null, null, null, LocalDate.of(2026, 10, 27),
                LocalDate.of(2026, 10, 29), 3, false, false));
        assertEquals(1, plans.size());
        assertEquals("CLASS_COUNSELOR", plans.get(0).approverType());
    }

    @Test
    void leave_long_adds_admin() {
        var plans = svc.resolveForTest("LEAVE", new ApprovalRoutingService.Ctx(
                null, null, null, null, LocalDate.of(2026, 10, 27),
                LocalDate.of(2026, 11, 2), 7, false, false));
        assertEquals(2, plans.size());
        assertEquals("ADMIN", plans.get(1).approverType());
    }

    @Test
    void drop_when_window_closed_adds_admin() {
        var plans = svc.resolveForTest("COURSE_DROP", new ApprovalRoutingService.Ctx(
                1L, 1L, null, null, null, null, 0, true, false));
        assertEquals(2, plans.size());
    }

    @Test
    void add_when_full_adds_admin() {
        var plans = svc.resolveForTest("COURSE_ADD", new ApprovalRoutingService.Ctx(
                1L, 1L, null, null, null, null, 0, false, true));
        assertEquals(2, plans.size());
    }
}
