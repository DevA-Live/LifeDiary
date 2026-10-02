package com.lifediary;
import org.junit.jupiter.api.Test;
import java.time.*;
import static org.junit.jupiter.api.Assertions.*;

class AiTimeConstraintsTest {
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
