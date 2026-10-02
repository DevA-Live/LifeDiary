package com.lifediary.app
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.util.TimeZone

class ScheduleDatesTest {
    @Test fun midnightAndMultiDaySchedulesUseDeviceDateAndExclusiveEnd() {
        val previous = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"))
            val event = Schedule(1, "밤 일정", "2026-10-03T14:00:00Z", "2026-10-04T15:00:00Z", null, null, null)
            assertTrue(event.occursOn(LocalDate.parse("2026-10-03")))
            assertTrue(event.occursOn(LocalDate.parse("2026-10-04")))
            assertFalse(event.occursOn(LocalDate.parse("2026-10-05")))
            val untimed = event.copy(startAt = null, endAt = null, date = "2026-10-04")
            assertTrue(untimed.occursOn(LocalDate.parse("2026-10-04")))
            assertFalse(untimed.occursOn(LocalDate.parse("2026-10-03")))
        } finally { TimeZone.setDefault(previous) }
    }
}
