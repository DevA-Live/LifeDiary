package com.lifediary.app

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Test

class CalendarLabelsTest {
    @Test fun weeksUseSundayBoundariesAcrossYears() {
        val today = LocalDate.of(2026, 12, 31)
        assertEquals("이번 주", relativeWeekLabel(LocalDate.of(2027, 1, 2), today))
        assertEquals("다음 주", relativeWeekLabel(LocalDate.of(2027, 1, 3), today))
        assertEquals("지난주", relativeWeekLabel(LocalDate.of(2026, 12, 26), today))
    }
    @Test fun monthsCrossYearBoundaries() {
        val today = LocalDate.of(2026, 12, 31)
        assertEquals("다음 달", relativeMonthLabel(YearMonth.of(2027, 1), today))
        assertEquals("2개월 전", relativeMonthLabel(YearMonth.of(2026, 10), today))
    }
}
