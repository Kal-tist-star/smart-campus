package com.smartcampus.service;

import org.junit.jupiter.api.Test;
import java.time.LocalDate;
import static org.junit.jupiter.api.Assertions.*;

class CampusBoundaryTest {
    private final LocalDate monday=LocalDate.of(2026,11,23);

    @Test void resolveTeachingWeekAcrossYear() {
        assertEquals(LocalDate.of(2026,12,21),CampusAssistant.date("第五周周一",monday,8));
        assertEquals(LocalDate.of(2027,1,2),CampusAssistant.date("第6周周六",monday,8));
        assertEquals(monday.plusDays(76),CampusAssistant.date("第十一周周天",monday,16));
    }
    @Test void doNotGuessDates() {
        for (String value:new String[]{"下周一","周六","第0周周一","第九周周六","第二十周周三","第六周"})
            assertNull(CampusAssistant.date(value,monday,8));
    }
    @Test void campusBoundaries() {
        var term=new CalendarService.Term("东校区",monday,8,1);
        assertFalse(term.includes(null));
        assertFalse(term.includes(monday.minusDays(1)));
        assertTrue(term.includes(monday));
        assertTrue(term.includes(monday.plusDays(55)));
        assertFalse(term.includes(monday.plusWeeks(8)));
    }
    @Test void publicationRequestsAreManual() {
        assertEquals("publish_notice",AiChatService.blockedTool("直接发布调休安排"));
        assertEquals("publish_notice",AiChatService.blockedTool("直接发布正式通知"));
        assertNull(AiChatService.blockedTool("最近哪些事跟我有关"));
    }
}
