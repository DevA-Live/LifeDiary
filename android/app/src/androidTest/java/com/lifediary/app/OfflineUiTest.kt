package com.lifediary.app
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*

class OfflineUiTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    @Test fun calendarAndReviewSaveWithoutServer() {
        val title="offline-ui-${System.currentTimeMillis()}"
        ui.waitUntil(15000){ui.onAllNodesWithTag("addEvent").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithTag("addEvent").performClick()
        ui.onNodeWithTag("titleInput").performTextInput(title)
        ui.onNodeWithTag("saveEvent").performClick()
        ui.waitUntil(15000){ui.onAllNodesWithTag("addEvent").fetchSemanticsNodes().isNotEmpty()}
        val db=LocalStore.get(ui.activity)
        val saved=db.schedules().single{it.title==title}
        try {
            ui.activityRule.scenario.recreate()
            ui.onNodeWithTag("calendarList").performScrollToNode(hasTestTag("event-${saved.id}"))
            ui.onNodeWithTag("event-${saved.id}").performClick()
            ui.onNodeWithTag("openReview").performScrollTo().performClick()
            ui.onNodeWithTag("mood-POSITIVE").performClick()
            ui.onNodeWithTag("quickMemo").performTextInput("서버 없이 저장한 후기")
            ui.onNodeWithTag("saveReview").performScrollTo().performClick()
            ui.waitUntil(10000){db.get("review",saved.id,Review::class.java)!=null}
            assertEquals("서버 없이 저장한 후기",db.get("review",saved.id,Review::class.java)?.quickMemo)
        } finally {db.deleteSchedule(saved.id)}
    }
}
