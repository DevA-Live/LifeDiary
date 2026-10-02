package com.lifediary.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate

class CalendarNavigationTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun dayNavigationUpdatesLabelAndReturnsToToday() {
        ui.waitUntil(20000) { ui.onAllNodesWithTag("mode-DAY").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("mode-DAY").performClick()
        ui.onNodeWithTag("todayNavigation").assertTextEquals("오늘")
        ui.onNodeWithTag("previousPeriod").performClick()
        ui.onNodeWithTag("todayNavigation").assertTextEquals("어제")
        ui.onNodeWithTag("previousPeriod").performClick()
        ui.onNodeWithTag("todayNavigation").assertTextEquals("그저께")
        ui.onNodeWithTag("todayNavigation").performClick()
        ui.onNodeWithTag("todayNavigation").assertTextEquals("오늘")
        ui.onNodeWithTag("nextPeriod").performClick()
        ui.onNodeWithTag("todayNavigation").assertTextEquals("내일")
        ui.onNodeWithTag("nextPeriod").performClick()
        ui.onNodeWithTag("todayNavigation").assertTextEquals("모레")
        ui.onNodeWithTag("nextPeriod").performClick()
        val later = LocalDate.now().plusDays(3)
        ui.onNodeWithTag("todayNavigation").assertTextEquals("${later.monthValue}/${later.dayOfMonth}")
        ui.onNodeWithTag("mode-MONTH").performClick()
        ui.onNodeWithTag("todayNavigation").performClick()
        ui.onNodeWithTag("todayNavigation").assertTextEquals("이번 달")
        for ((mode, current, previous, next, distant) in listOf(
            listOf("MONTH", "이번 달", "지난달", "다음 달", "2개월 후"),
            listOf("WEEK", "이번 주", "지난주", "다음 주", "2주 후")
        )) {
            ui.onNodeWithTag("mode-$mode").performClick()
            ui.onNodeWithTag("todayNavigation").performClick()
            ui.onNodeWithTag("todayNavigation").assertTextEquals(current)
            ui.onNodeWithTag("previousPeriod").performClick()
            ui.onNodeWithTag("todayNavigation").assertTextEquals(previous)
            ui.onNodeWithTag("nextPeriod").performClick()
            ui.onNodeWithTag("nextPeriod").performClick()
            ui.onNodeWithTag("todayNavigation").assertTextEquals(next)
            ui.onNodeWithTag("nextPeriod").performClick()
            ui.onNodeWithTag("todayNavigation").assertTextEquals(distant)
            ui.onNodeWithTag("todayNavigation").performClick()
            ui.onNodeWithTag("todayNavigation").assertTextEquals(current)
        }
    }
}
