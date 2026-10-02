package com.lifediary.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsProperties
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*
import okhttp3.*
import org.json.JSONArray
import java.time.Instant

class CalendarAiFlowTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    @Test fun proposalPreviewDoesNotSaveUntilUserConfirms() {
        ui.waitUntil(20000){ui.onAllNodesWithTag("calendarAi").fetchSemanticsNodes().isNotEmpty()}
        val client=ui.activity.getSharedPreferences("installation",0).getString("clientId",null)!!
        val http=OkHttpClient()
        fun request(path: String="",delete: Boolean=false): String {
            val builder=Request.Builder().url("http://10.0.2.2:8080/api/schedules$path").header("X-Client-Id",client)
            if(delete) builder.delete()
            return http.newCall(builder.build()).execute().use{check(it.isSuccessful);it.body()?.string().orEmpty()}
        }
        val title="확인테스트${System.currentTimeMillis()}"
        val before=JSONArray(request()).length()
        try {
            ui.onNodeWithTag("calendarAi").performClick()
            ui.onNodeWithTag("chatInput").performTextInput("2026년 10월 4일 오후 3시부터 4시까지 제목이 '$title'인 개인 일정을 추가해줘. 알림은 꺼줘.")
            ui.onNodeWithTag("sendChat").performClick()
            ui.waitUntil(175000){
                !ui.onNodeWithTag("generateDiary").fetchSemanticsNode().config.contains(SemanticsProperties.Disabled)
            }
            ui.onNodeWithTag("journalError").assertDoesNotExist()
            assertEquals(before,JSONArray(request()).length())
            ui.onNodeWithTag("chatList").performScrollToNode(hasTestTag("acceptProposal"))
            ui.onNodeWithTag("acceptProposal").performClick()
            ui.onNodeWithTag("confirmProposal").assertExists()
            assertEquals(before,JSONArray(request()).length())
            ui.onNodeWithTag("confirmProposal").performClick()
            ui.waitUntil(20000){ui.onAllNodesWithText("반영 완료").fetchSemanticsNodes().isNotEmpty()}
            val items=JSONArray(request())
            assertEquals(before+1,items.length())
            val created=(0 until items.length()).map{items.getJSONObject(it)}.single{it.getString("title")==title}
            assertEquals("2026-10-04",created.getString("date"))
            assertTrue(Instant.parse(created.getString("endAt")).isAfter(Instant.parse(created.getString("startAt"))))
        } finally {
            val items=JSONArray(request())
            (0 until items.length()).map{items.getJSONObject(it)}.filter{it.getString("title")==title}
                .forEach{request("/${it.getLong("id")}",true)}
        }
    }
}
