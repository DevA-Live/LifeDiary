package com.lifediary.app
import android.app.NotificationManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*
import okhttp3.*
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.io.File

class JournalFlowTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private fun waitFor(tag: String, timeout: Long=20000) {
        ui.waitUntil(timeout){ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()}
    }
    @Test fun notificationReviewLocalAiPreviewEditSaveAndDelete() {
        waitFor("addEvent")
        val app=ui.activity
        val automation=InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.executeShellCommand("pm grant ${app.packageName} android.permission.POST_NOTIFICATIONS").close()
        automation.executeShellCommand("appops set ${app.packageName} SCHEDULE_EXACT_ALARM allow").close()
        val client=app.getSharedPreferences("installation",0).getString("clientId",null)!!
        val http=OkHttpClient()
        fun request(path: String, method: String="GET", body: String?=null): String {
            val builder=Request.Builder().url("http://10.0.2.2:8080/api$path").header("X-Client-Id",client)
            if(method!="GET") builder.method(method,body?.let { RequestBody.create(MediaType.parse("application/json"),it) })
            return http.newCall(builder.build()).execute().use{check(it.isSuccessful){"${it.code()} ${it.body()?.string()}"};it.body()?.string().orEmpty()}
        }
        val now=Instant.now()
        val date=LocalDate.now().toString()
        val payload=JSONObject().put("title","M23 테니스").put("date",date).put("startAt",now.minusSeconds(60).toString())
            .put("endAt",now.plusSeconds(12).toString()).put("notificationEnabled",true).toString()
        val created=JSONObject(request("/schedules","POST",payload))
        val id=created.getLong("id")
        try {
            ui.onNodeWithText("새로고침").performClick()
            val notifications=app.getSystemService(NotificationManager::class.java)
            ui.waitUntil(60000){notifications.activeNotifications.any{it.tag==id.toString()}}
            val notification=notifications.activeNotifications.single{it.tag==id.toString()}
            notification.notification.contentIntent.send()
            waitFor("quickMemo")
            ui.waitUntil(20000){!ui.onNodeWithTag("quickMemo").fetchSemanticsNode().config.contains(SemanticsProperties.Disabled)}
            ui.onNodeWithTag("mood-POSITIVE").performClick()
            ui.onNodeWithTag("quickMemo").performTextInput("백핸드는 좋았고 서브가 아쉬웠다.")
            ui.onNodeWithTag("saveReview").performScrollTo().performClick()
            ui.waitUntil(20000){ui.onAllNodesWithText("감정과 메모를 저장했습니다.").fetchSemanticsNodes().isNotEmpty()}
            assertEquals("POSITIVE",JSONObject(request("/schedules/$id/review")).getJSONObject("review").getString("mood"))
            ui.onNodeWithTag("reviewChat").performScrollTo().performClick()
            waitFor("chatInput")
            ui.onNodeWithTag("chatInput").performTextInput("내 기록을 바탕으로 짧게 공감해줘.")
            ui.onNodeWithTag("sendChat").performClick()
            ui.waitUntil(175000){ui.onAllNodesWithTag("generateDiary").fetchSemanticsNodes().firstOrNull()?.let{
                !it.config.contains(SemanticsProperties.Disabled)
            } ?: false}
            ui.onNodeWithTag("journalError").assertDoesNotExist()
            assertTrue(request("/ai/conversations").contains("EVENT_REVIEW"))
            assertEquals("[]",request("/diaries"))
            ui.onNodeWithTag("generateDiary").performClick()
            waitFor("diaryEditor",175000)
            assertEquals("[]",request("/diaries"))
            ui.onNodeWithTag("diaryTitle").performTextReplacement("테니스 회고 테스트")
            ui.onNodeWithTag("diaryEditor").performScrollTo().performTextReplacement("오늘 백핸드가 좋았다. 다음에는 서브를 연습하자.")
            ui.onNodeWithTag("saveDiary").performScrollTo().performClick()
            waitFor("diaryContent")
            assertTrue(request("/diaries/$date").contains("다음에는 서브"))
            File(app.getExternalFilesDir(null),"journal-preview.png").outputStream().use {
                ui.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG,100,it)
            }
            ui.onNodeWithTag("deleteDiary").performScrollTo().performClick()
            ui.onNodeWithTag("confirmDiaryDelete").performClick()
            waitFor("newDiary")
            assertEquals("[]",request("/diaries"))
        } finally {
            request("/schedules/$id","DELETE")
            EndNotifications.cancel(app,id)
            runCatching{request("/diaries/$date","DELETE")}
        }
    }
}
