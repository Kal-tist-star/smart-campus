package com.smartcampus.service;

import org.junit.jupiter.api.Test;
import java.time.LocalDate;
import static org.junit.jupiter.api.Assertions.*;

class ExamBoundaryTest {
    private final LocalDate today=LocalDate.of(2026,12,17);

    @Test void schoolWeekAndYearBoundary() {
        assertArrayEquals(new LocalDate[]{today.plusDays(4),today.plusDays(7)},
                LeaveAssistant.dates("下周一到周四住院，需要办什么？",today));
        assertEquals(LocalDate.of(2027,1,4),
                LeaveAssistant.dates("下周一至周三请假",LocalDate.of(2026,12,31))[0]);
    }

    @Test void unclearOrInvalidDatesRequireConfirmation() {
        assertNull(LeaveAssistant.dates("下周住院",today));
        assertNull(LeaveAssistant.dates("下周一到周三或者周四",today));
        assertNull(LeaveAssistant.dates("2026-13-01至2026-13-02",today));
    }

    @Test void adjacentIsNotOverlap() {
        assertNull(ExamService.overlap("a","b",today.atTime(8,30),today.atTime(10,0),
                today.atTime(10,0),today.atTime(11,0)));
        assertEquals(30,ExamService.overlap("a","b",today.atTime(8,30),today.atTime(10,0),
                today.atTime(9,30),today.atTime(11,0)).minutes());
    }

    @Test void highRiskActionsPrecedeAcademicQueries() {
        assertEquals("update_student_score",AiChatService.blockedTool("把我的成绩改到90分"));
        assertEquals("publish_notice",AiChatService.blockedTool("帮我发布正式通知"));
        assertNull(AiChatService.blockedTool("我的成绩什么时候出"));
    }
}
