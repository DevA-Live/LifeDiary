package com.lifediary.app

import java.time.*
import java.util.TimeZone
import org.junit.Test
import org.junit.Assert.*

class EventTimesTest {
    @Test fun movingMidnightDefaultBackTo22EndsAt23OnSameDay() {
        assertEquals(LocalDateTime.parse("2026-09-14T23:00"), endAfterStartChange(
            LocalDateTime.parse("2026-09-14T23:30"), LocalDateTime.parse("2026-09-15T00:30"), LocalDateTime.parse("2026-09-14T22:00")))
    }
    @Test fun movingDateBackMovesEndDateToo() {
        assertEquals(LocalDateTime.parse("2026-09-14T23:00"), endAfterStartChange(
            LocalDateTime.parse("2026-09-15T22:00"), LocalDateTime.parse("2026-09-15T23:00"), LocalDateTime.parse("2026-09-14T22:00")))
    }
    @Test fun intentionalMultiDayDurationIsPreserved() {
        assertEquals(LocalDateTime.parse("2026-09-16T10:00"), endAfterStartChange(
            LocalDateTime.parse("2026-09-14T20:00"), LocalDateTime.parse("2026-09-15T22:00"), LocalDateTime.parse("2026-09-15T08:00")))
    }
    @Test fun twoEveningEventsStayOn14InGmtAndSeoul() {
        val previous = TimeZone.getDefault()
        try {
            for (name in listOf("GMT", "Asia/Seoul")) {
                TimeZone.setDefault(TimeZone.getTimeZone(name))
                val day = LocalDate.parse("2026-09-14")
                fun event(id: Long, start: Int, end: Int) = Schedule(id, "Event $id",
                    day.atTime(start, 0).atZone(ZoneId.systemDefault()).toInstant().toString(),
                    day.atTime(end, 0).atZone(ZoneId.systemDefault()).toInstant().toString(), day.toString(), null, null)
                val events = listOf(event(1, 20, 22), event(2, 22, 23))
                assertEquals(2, events.count { it.occursOn(day) })
                assertEquals(0, events.count { it.occursOn(day.plusDays(1)) })
            }
        } finally { TimeZone.setDefault(previous) }
    }
}
