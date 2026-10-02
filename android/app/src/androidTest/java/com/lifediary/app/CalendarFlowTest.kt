package com.lifediary.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*
import okhttp3.*
import org.json.JSONArray
import java.time.LocalDate
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.action.ViewActions.click
import androidx.compose.ui.graphics.asAndroidBitmap
import android.graphics.Bitmap
import java.io.File

/** Runs against the real local Spring/MySQL server; only removes its own uniquely named data. */
class CalendarFlowTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private fun waitFor(tag: String) {
        ui.waitUntil(20000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    }
    @Test fun calendarCreatePersistEditCompleteAndDelete() {
        val title = "M1-${System.currentTimeMillis()}"
        val http = OkHttpClient()
        val clientId = ui.activity.getSharedPreferences("installation", 0).getString("clientId", null)!!
        fun request(path: String = "", delete: Boolean = false): String {
            val builder = Request.Builder().url("http://10.0.2.2:8080/api/schedules$path").header("X-Client-Id", clientId)
            if (delete) builder.delete()
            return http.newCall(builder.build()).execute().use { response -> check(response.isSuccessful); response.body()?.string().orEmpty() }
        }
        try {
            waitFor("addEvent")
            ui.onNodeWithTag("addEvent").performClick()
            ui.onNodeWithTag("saveEvent").performClick()
            ui.onNodeWithTag("formError").assertExists()
            ui.onNodeWithTag("titleInput").performTextInput(title)
            ui.onNodeWithTag("timedSwitch").performScrollTo().performClick()
            ui.onNodeWithText("운동").performScrollTo().performClick()
            ui.onNodeWithTag("locationInput").performScrollTo().performTextInput("Seoul")
            ui.onNodeWithTag("memoInput").performScrollTo().performTextInput("MySQL calendar test")
            ui.activityRule.scenario.recreate()
            ui.onNodeWithTag("titleInput").assertTextContains(title)
            ui.onNodeWithTag("saveEvent").performClick()
            waitFor("addEvent")
            val list = JSONArray(request())
            val saved = (0 until list.length()).map { list.getJSONObject(it) }.single { it.getString("title") == title }
            val id = saved.getLong("id")
            assertEquals(LocalDate.now().toString(), saved.getString("date"))
            assertTrue(saved.isNull("startAt")); assertEquals("EXERCISE", saved.getString("category"))
            ui.onNodeWithTag("calendarList").performScrollToNode(hasTestTag("event-$id"))
            ui.onNodeWithTag("event-$id").performClick()
            ui.onNodeWithTag("editEvent").performClick()
            ui.onNodeWithTag("titleInput").performTextReplacement("$title-edited")
            ui.onNodeWithTag("saveEvent").performClick()
            waitFor("addEvent")
            ui.onNodeWithTag("calendarList").performScrollToNode(hasTestTag("event-$id"))
            ui.onNodeWithTag("event-$id").performClick()
            ui.onNodeWithText("완료로 표시").performScrollTo().performClick()
            ui.waitUntil(10000) { ui.onAllNodesWithText("상태 · 완료").fetchSemanticsNodes().isNotEmpty() }
            assertEquals("COMPLETED", org.json.JSONObject(request("/$id")).getString("status"))
            ui.onNodeWithTag("deleteEvent").performScrollTo().performClick()
            ui.onNodeWithTag("confirmDelete").performClick()
            waitFor("addEvent")
            assertFalse(request().contains(title))
            ui.onNodeWithTag("previousPeriod").performClick()
            ui.onNodeWithTag("nextPeriod").performClick()
            val tomorrow = LocalDate.now().plusDays(1)
            ui.onNodeWithTag("day-$tomorrow").performClick()
            ui.onNodeWithTag("addEvent").performClick()
            ui.onNodeWithTag("titleInput").performTextInput("$title-timed")
            ui.onNodeWithTag("datePicker").performClick()
            onView(withId(android.R.id.button1)).perform(click())
            ui.onNodeWithTag("startTime").performScrollTo().performClick()
            onView(withId(android.R.id.button1)).perform(click())
            val preview = File(ui.activity.getExternalFilesDir(null), "editor-preview.png")
            preview.outputStream().use { ui.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
            ui.onNodeWithTag("saveEvent").performClick()
            waitFor("addEvent")
            val timedList = JSONArray(request())
            val timed = (0 until timedList.length()).map { timedList.getJSONObject(it) }.single { it.getString("title") == "$title-timed" }
            assertEquals(tomorrow.toString(), timed.getString("date"))
            assertTrue(java.time.Instant.parse(timed.getString("endAt")).isAfter(java.time.Instant.parse(timed.getString("startAt"))))
            val timedId = timed.getLong("id")
            ui.onNodeWithTag("calendarList").performScrollToNode(hasTestTag("event-$timedId"))
            ui.onNodeWithTag("event-$timedId").performClick()
            ui.onNodeWithText("일정 취소").performScrollTo().performClick()
            ui.waitUntil(10000) { ui.onAllNodesWithText("상태 · 취소됨").fetchSemanticsNodes().isNotEmpty() }
            assertEquals("CANCELED", org.json.JSONObject(request("/$timedId")).getString("status"))
            ui.onNodeWithTag("deleteEvent").performScrollTo().performClick()
            ui.onNodeWithTag("confirmDelete").performClick()
            waitFor("addEvent")
            ui.onNodeWithTag("mode-WEEK").performClick()
            ui.onNodeWithTag("mode-DAY").performClick()
        } finally {
            val remaining = JSONArray(request())
            for (i in 0 until remaining.length()) {
                val item = remaining.getJSONObject(i)
                if (item.getString("title").startsWith(title)) request("/${item.getLong("id")}", true)
            }
        }
    }
}
