package com.lifediary.app
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test

/** Run with the Spring server stopped. */
class AiOfflineInputTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    @Test fun failedSendPreservesUserText() {
        ui.waitUntil(15000){ui.onAllNodesWithTag("calendarAi").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithTag("calendarAi").performClick()
        ui.onNodeWithTag("chatInput").performTextInput("연결이 없어도 이 문장은 남아야 해.")
        ui.onNodeWithTag("sendChat").performClick()
        ui.waitUntil(175000){ui.onAllNodesWithTag("journalError").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithTag("chatInput").assertTextContains("연결이 없어도 이 문장은 남아야 해.")
        ui.onNodeWithTag("sendChat").assertIsEnabled()
        ui.activityRule.scenario.recreate()
        ui.onNodeWithTag("chatInput").assertTextContains("연결이 없어도 이 문장은 남아야 해.")
    }
}
