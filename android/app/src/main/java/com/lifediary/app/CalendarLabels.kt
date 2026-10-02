package com.lifediary.app

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

fun relativeDayLabel(selected: LocalDate, today: LocalDate = LocalDate.now()): String =
    when (ChronoUnit.DAYS.between(today, selected)) {
        -2L -> "그저께"
        -1L -> "어제"
        0L -> "오늘"
        1L -> "내일"
        2L -> "모레"
        else -> "${selected.monthValue}/${selected.dayOfMonth}"
    }

fun relativeMonthLabel(selected: YearMonth, today: LocalDate = LocalDate.now()): String =
    when (val offset = ChronoUnit.MONTHS.between(YearMonth.from(today), selected)) {
        -1L -> "지난달"
        0L -> "이번 달"
        1L -> "다음 달"
        else -> if (offset < 0) "${-offset}개월 전" else "${offset}개월 후"
    }

// Match the calendar grid's Sunday-to-Saturday week, including year boundaries.
fun relativeWeekLabel(selected: LocalDate, today: LocalDate = LocalDate.now()): String {
    fun weekStart(date: LocalDate) = date.minusDays((date.dayOfWeek.value % 7).toLong())
    return when (val offset = ChronoUnit.WEEKS.between(weekStart(today), weekStart(selected))) {
        -1L -> "지난주"
        0L -> "이번 주"
        1L -> "다음 주"
        else -> if (offset < 0) "${-offset}주 전" else "${offset}주 후"
    }
}
