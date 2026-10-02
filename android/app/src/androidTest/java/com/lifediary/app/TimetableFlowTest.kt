package com.lifediary.app
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import android.graphics.Bitmap
import java.io.File
import okhttp3.*
import org.json.JSONArray
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*

class TimetableFlowTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private fun waitFor(tag: String){ui.waitUntil(30000){ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()}}
    @Test fun weeklyGridCreatesEditsAndDeletesRealOccurrences() {
        waitFor("openTimetable")
        val client=ui.activity.getSharedPreferences("installation",0).getString("clientId",null)!!
        val http=OkHttpClient()
        fun request(path: String,delete: Boolean=false): String {
            val b=Request.Builder().url("http://10.0.2.2:8080/api$path").header("X-Client-Id",client)
            if(delete)b.delete()
            return http.newCall(b.build()).execute().use{check(it.isSuccessful);it.body()?.string().orEmpty()}
        }
        val title="시간표검사${System.currentTimeMillis()}"
        try {
            ui.onNodeWithTag("openTimetable").performClick();waitFor("addRoutine")
            ui.waitUntil(30000){!ui.onNodeWithTag("addRoutine").fetchSemanticsNode().config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled)}
            val visibleDay=ui.onNodeWithTag("timetable-day-0").fetchSemanticsNode().boundsInRoot
            ui.onRoot().performTouchInput {click(visibleDay.center)}
            waitFor("routineTitle");ui.onNodeWithTag("routineTitle").performTextInput(title)
            ui.onNodeWithTag("routineWeekday-2").performClick()
            ui.onNodeWithTag("saveRoutine").performClick();waitFor("addRoutine")
            val rules=JSONArray(request("/routines"));assertEquals(1,rules.length())
            val rule=rules.getJSONObject(0);val id=rule.getLong("id")
            assertEquals(5,rule.getInt("daysMask"))
            val events=JSONArray(request("/schedules"));assertTrue(events.length()>=30)
            for(i in 0 until events.length())assertEquals(id,events.getJSONObject(i).getLong("routineId"))
            File(ui.activity.getExternalFilesDir(null),"timetable.png").outputStream().use{
                ui.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG,100,it)
            }
            val block=ui.onNodeWithTag("routine-$id-0").fetchSemanticsNode().boundsInRoot
            ui.onRoot().performTouchInput {down(block.center);advanceEventTime(650);moveBy(Offset(0f,80f));advanceEventTime(100);up()}
            waitFor("routineTitle");ui.onNodeWithTag("routineTitle").performTextReplacement("$title 수정")
            ui.onNodeWithTag("saveRoutine").performClick();ui.onNodeWithTag("confirmRoutineSave").performClick();waitFor("addRoutine")
            assertEquals(events.length(),JSONArray(request("/schedules")).length())
            val updated=JSONArray(request("/routines")).getJSONObject(0)
            assertNotEquals(rule.getInt("startMinute"),updated.getInt("startMinute"))
            ui.onNodeWithText("$title 수정 · 관리").performClick();ui.onNodeWithTag("deleteRoutine").performClick()
            ui.waitUntil(30000){ui.onAllNodesWithText("$title 수정 · 관리").fetchSemanticsNodes().isEmpty()}
            assertEquals(0,JSONArray(request("/schedules")).length())
            // A long drag on the empty grid selects a range and opens the same editor.
            val visibleAgain=ui.onNodeWithTag("timetable-day-0").fetchSemanticsNode().boundsInRoot
            ui.onRoot().performTouchInput {down(visibleAgain.center);advanceEventTime(650);moveBy(Offset(0f,80f));advanceEventTime(100);up()}
            waitFor("routineTitle")
        } finally {
            val rules=JSONArray(request("/routines"))
            for(i in 0 until rules.length())request("/routines/${rules.getJSONObject(i).getLong("id")}",true)
        }
    }
}
