package com.lifediary.app

import android.view.View
import android.widget.DatePicker
import android.widget.TimePicker
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.matcher.ViewMatchers.*
import org.hamcrest.Matcher
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import okhttp3.*
import org.json.JSONArray
import java.time.*

class EveningEventsTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private fun awaitCalendar() { ui.waitUntil(20000) { ui.onAllNodesWithTag("addEvent").fetchSemanticsNodes().isNotEmpty() } }
    private fun date(day: Int) {
        ui.onNodeWithTag("datePicker").performScrollTo().performClick()
        onView(isAssignableFrom(DatePicker::class.java)).perform(object : ViewAction {
            override fun getConstraints(): Matcher<View> = isAssignableFrom(DatePicker::class.java)
            override fun getDescription() = "Select September $day"
            override fun perform(controller: UiController, view: View) { (view as DatePicker).updateDate(2026, 8, day) }
        })
        onView(withId(android.R.id.button1)).perform(click())
    }
    private fun time(tag: String, hour: Int, minute: Int = 0) {
        ui.onNodeWithTag(tag).performScrollTo().performClick()
        onView(isAssignableFrom(TimePicker::class.java)).perform(object : ViewAction {
            override fun getConstraints(): Matcher<View> = isAssignableFrom(TimePicker::class.java)
            override fun getDescription() = "Select $hour:$minute"
            override fun perform(controller: UiController, view: View) {
                // Let the native clock finish opening before changing its selected values.
                controller.loopMainThreadForAtLeast(350)
                (view as TimePicker).hour = hour
                view.minute = minute
                controller.loopMainThreadUntilIdle()
                assertEquals(hour, view.hour)
                assertEquals(minute, view.minute)
            }
        })
        onView(withId(android.R.id.button1)).perform(click())
    }
    @Test fun consecutiveEveningEventsDoNotLeakIntoNextDay() {
        awaitCalendar()
        val prefix = "Evening-${System.currentTimeMillis()}"
        val clientId = ui.activity.getSharedPreferences("installation", 0).getString("clientId", null)!!
        val http = OkHttpClient()
        fun request(id: Long? = null): String {
            val request = Request.Builder().url("http://10.0.2.2:8080/api/schedules" + (id?.let { "/$it" } ?: "")).header("X-Client-Id", clientId)
            if (id != null) request.delete()
            return http.newCall(request.build()).execute().use { check(it.isSuccessful); it.body()?.string().orEmpty() }
        }
        try {
            ui.onNodeWithTag("addEvent").performClick()
            ui.onNodeWithTag("titleInput").performTextInput("$prefix-A")
            date(14); time("startTime", 20); time("endTime", 22)
            ui.onNodeWithTag("saveEvent").performClick(); awaitCalendar()
            ui.onNodeWithTag("addEvent").performClick()
            ui.onNodeWithTag("titleInput").performTextInput("$prefix-B")
            // First cross midnight, then move backward: the old implementation retained tomorrow's end.
            date(15); time("startTime", 23, 30); date(14); time("startTime", 22)
            ui.onNodeWithTag("timeRangeSummary").performScrollTo().assertTextEquals("9월 14일 22:00 → 9월 14일 23:00")
            ui.onNodeWithTag("saveEvent").performClick(); awaitCalendar()
            val array = JSONArray(request())
            val events = (0 until array.length()).map { array.getJSONObject(it) }.filter { it.getString("title").startsWith(prefix) }
            assertEquals(2, events.size)
            events.forEach {
                assertEquals(LocalDate.parse("2026-09-14"), Instant.parse(it.getString("startAt")).atZone(ZoneId.systemDefault()).toLocalDate())
                assertEquals(LocalDate.parse("2026-09-14"), Instant.parse(it.getString("endAt")).atZone(ZoneId.systemDefault()).toLocalDate())
            }
        } finally {
            val array = JSONArray(request())
            for (i in 0 until array.length()) { val event = array.getJSONObject(i); if (event.getString("title").startsWith(prefix)) request(event.getLong("id")) }
        }
    }
}
