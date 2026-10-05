package com.lifediary;
import org.junit.jupiter.api.Test;
import java.time.*;
import static org.junit.jupiter.api.Assertions.*;

class AiTimeConstraintsTest {
    @Test void hourRangesAreNotDates() {
        var today=LocalDate.of(2026,10,5);
        var hours=AiTimeConstraints.from("16-18시 테니스 추가해줘",today);
        assertNull(hours.date);assertEquals(LocalTime.of(16,0),hours.start);
        var tomorrow=AiTimeConstraints.from("내일 10-12시 테니스 추가해줘",today);
        assertEquals(today.plusDays(1),tomorrow.date);
        var explicit=AiTimeConstraints.from("10/7 16-18시 테니스",today);
        assertEquals(LocalDate.of(2026,10,7),explicit.date);
    }
    @Test void colonRangeAndOvernightKeepExplicitTimes() {
        var c=AiTimeConstraints.from("내일 22:30-02:15까지 근무 추가해줘",LocalDate.of(2026,10,5));
        var fields=new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
        c.applyExplicitRange(fields);
        assertEquals("2026-10-06T22:30",fields.path("startLocal").asText());
        assertEquals("2026-10-07T02:15",fields.path("endLocal").asText());
        assertFalse(c.dateOnly);
    }
    @Test void equalTimesAreNotAnImplicit24HourEvent() {
        assertThrows(IllegalArgumentException.class,()->AiTimeConstraints.from("내일 10-10시",LocalDate.of(2026,10,5)));
    }
    @Test void screenshotSundayAndHoursAreResolvedFromToday() {
        var result=AiTimeConstraints.from("다음 일정은 이번주 일요일 16-18시가 될거같아!",LocalDate.of(2026,9,17));
        assertEquals(LocalDate.of(2026,9,20),result.date);
        assertEquals(LocalTime.of(16,0),result.start);
        assertEquals(LocalTime.of(18,0),result.end);
        var wrong=new AiController.LocalInput("테니스",LocalDate.of(2026,9,17),LocalDateTime.of(2026,9,17,10,0),LocalDateTime.of(2026,9,17,12,0),"","",Schedule.Category.EXERCISE,Schedule.Status.UPCOMING,false);
        assertThrows(IllegalArgumentException.class,()->result.validate(wrong));
        var fields=new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
        fields.put("date","2026-09-17").put("startLocal","10:00").put("endLocal","12:00");
        result.applyExplicitRange(fields);
        assertEquals("2026-09-20T16:00",fields.path("startLocal").asText());
        assertEquals("2026-09-20T18:00",fields.path("endLocal").asText());
    }
    @Test void sundayAndYearBoundaryUseMondayBasedWeek() {
        assertEquals(LocalDate.of(2026,9,20),AiTimeConstraints.from("이번 주 일요일",LocalDate.of(2026,9,20)).date);
        assertEquals(LocalDate.of(2027,1,4),AiTimeConstraints.from("다음주 월요일",LocalDate.of(2026,12,31)).date);
        assertEquals(LocalTime.of(16,0),AiTimeConstraints.from("오후 4-6시",LocalDate.of(2026,9,17)).start);
    }
}
