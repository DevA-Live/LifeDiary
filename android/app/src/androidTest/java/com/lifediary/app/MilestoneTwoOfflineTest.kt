package com.lifediary.app

import android.app.NotificationManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*
import java.time.*

class MilestoneTwoOfflineTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private fun ready() {
        ui.waitUntil(15000){ui.onAllNodesWithTag("addEvent").fetchSemanticsNodes().isNotEmpty()}
        val automation=InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.executeShellCommand("pm grant ${ui.activity.packageName} android.permission.POST_NOTIFICATIONS").close()
        automation.executeShellCommand("appops set ${ui.activity.packageName} SCHEDULE_EXACT_ALARM allow").close()
        EndNotifications.setEnabled(ui.activity,true)
    }
    @Test fun notificationToReviewSaveAndReopenWithoutServer() {
        ready();val app=ui.activity;val db=LocalStore.get(app)
        val now=Instant.now();val date=LocalDate.now().toString()
        val event=db.saveSchedule(null,ScheduleInput("오프라인 종료 후기",now.minusSeconds(60).toString(),now.plusSeconds(5).toString(),date,notificationEnabled=true))
        val manager=app.getSystemService(NotificationManager::class.java)
        try {
            ui.onNodeWithText("새로고침").performClick()
            ui.waitUntil(30000){manager.activeNotifications.any{it.tag==event.id.toString()}}
            manager.activeNotifications.first{it.tag==event.id.toString()}.notification.contentIntent.send()
            ui.waitUntil(15000){ui.onAllNodesWithTag("quickMemo").fetchSemanticsNodes().isNotEmpty()}
            ui.onNodeWithTag("mood-POSITIVE").performClick()
            ui.onNodeWithTag("quickMemo").performTextInput("서브 연습이 즐거웠다.")
            ui.onNodeWithTag("saveReview").performScrollTo().performClick()
            ui.waitUntil(10000){db.get("review",event.id,Review::class.java)?.quickMemo=="서브 연습이 즐거웠다."}
            ui.activityRule.scenario.recreate()
            ui.onNodeWithTag("quickMemo").assertTextContains("서브 연습이 즐거웠다.")
            ui.onNodeWithTag("mood-POSITIVE").assertIsSelected()
            ui.onNodeWithTag("quickMemo").performTextReplacement("수정한 후기")
            ui.onNodeWithTag("saveReview").performScrollTo().performClick()
            ui.waitUntil(10000){db.get("review",event.id,Review::class.java)?.quickMemo=="수정한 후기"}
            EndNotifications.restore(app)
            assertFalse(app.getSharedPreferences("end_alarms",0).contains("plan-${event.id}"))
            assertTrue(manager.activeNotifications.none{it.tag==event.id.toString()})
        } finally {EndNotifications.cancel(app,event.id);db.deleteSchedule(event.id)}
    }
    @Test fun restartCatchUpIsOnceAndDeletedOrReviewedEventsStaySilent() {
        ready();val app=ui.activity;val db=LocalStore.get(app);val manager=app.getSystemService(NotificationManager::class.java)
        val now=Instant.now();val event=db.saveSchedule(null,ScheduleInput("놓친 종료 알림",now.minusSeconds(120).toString(),now.minusSeconds(30).toString(),LocalDate.now().toString(),notificationEnabled=true))
        try {
            EndNotifications.setEnabled(app,false);EndNotifications.restore(app)
            assertTrue(manager.activeNotifications.none{it.tag==event.id.toString()})
            EndNotifications.setEnabled(app,true)
            ui.waitUntil(10000){manager.activeNotifications.any{it.tag==event.id.toString()}}
            manager.cancel(event.id.toString(),1);EndNotifications.restore(app)
            assertTrue(manager.activeNotifications.none{it.tag==event.id.toString()})
            db.put("review",event.id,Review(event.id,event.id,Mood.NEUTRAL,"나중에 작성"))
            EndNotifications.restore(app)
            assertFalse(app.getSharedPreferences("end_alarms",0).contains("plan-${event.id}"))
            db.deleteSchedule(event.id);EndNotifications.deliver(app,event.id)
            assertTrue(manager.activeNotifications.none{it.tag==event.id.toString()})
        }finally{EndNotifications.cancel(app,event.id);db.deleteSchedule(event.id);EndNotifications.setEnabled(app,true)}
    }
}
