package com.lifediary.app

import android.app.NotificationManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.time.*

class StabilizationTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private fun ready() {
        ui.waitUntil(20000){ui.onAllNodesWithTag("calendarAi").fetchSemanticsNodes().isNotEmpty()}
        val automation=InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.executeShellCommand("pm grant ${ui.activity.packageName} android.permission.POST_NOTIFICATIONS").close()
        automation.executeShellCommand("appops set ${ui.activity.packageName} SCHEDULE_EXACT_ALARM allow").close()
    }
    @Test fun unsentChatRequiresDiscardAndSurvivesRecreation() {
        ready();ui.onNodeWithTag("calendarAi").performClick()
        ui.onNodeWithTag("chatInput").performTextInput("아직 보내지 않은 이야기")
        ui.onNodeWithTag("generateDiary").assertIsNotEnabled()
        ui.onNodeWithText("달력").performClick()
        ui.onNodeWithText("작성 내용을 버릴까요?").assertExists()
        ui.onNodeWithText("계속 작성").performClick()
        ui.activityRule.scenario.recreate()
        ui.onNodeWithTag("chatInput").assertTextContains("아직 보내지 않은 이야기")
        ui.onNodeWithText("달력").performClick();ui.onNodeWithText("버리기").performClick()
        ui.onNodeWithTag("calendarAi").performClick()
        assertEquals("",ui.onNodeWithTag("chatInput").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text)
        ui.onNodeWithTag("generateDiary").assertIsEnabled()
    }
    @Test fun lateCanceledAndCompletedRemindersStaySilent() {
        ready();val app=ui.activity;val db=LocalStore.get(app)
        val manager=app.getSystemService(NotificationManager::class.java)
        val events=(1..3).map{db.saveSchedule(null,ScheduleInput("리마인드 검증 $it",null,null,LocalDate.now().toString()))}
        try {
            events.forEach{db.put("reminder",it.id,MemoReminder(it.id,Instant.now().minusSeconds(10).toString()))}
            db.saveSchedule(events[0].id,events[0].input().copy(status=EventStatus.CANCELED))
            db.saveSchedule(events[1].id,events[1].input().copy(status=EventStatus.COMPLETED))
            events.take(2).forEach{MemoReminders.deliver(app,it.id)}
            assertTrue(manager.activeNotifications.none{n->events.take(2).any{n.tag=="memo-${it.id}"}})
            events.take(2).forEach{assertNull(db.get("reminder",it.id,MemoReminder::class.java))}
            MemoReminders.deliver(app,events[2].id)
            ui.waitUntil(10000){manager.activeNotifications.any{it.tag=="memo-${events[2].id}"}}
            assertNull(db.get("reminder",events[2].id,MemoReminder::class.java))
            MemoReminders.cancel(app,events[2].id)
            ui.waitUntil(5000){manager.activeNotifications.none{it.tag=="memo-${events[2].id}"}}
        }finally{events.forEach{MemoReminders.cancel(app,it.id);db.deleteSchedule(it.id)}}
    }
    @Test fun reminderQueueReconcilesDeletionAndDeliversNextOfMany() {
        ready();val app=ui.activity;val db=LocalStore.get(app)
        val prefs=app.getSharedPreferences("memo_alarms",0)
        val manager=app.getSystemService(NotificationManager::class.java)
        val events=(0..104).map{db.saveSchedule(null,ScheduleInput("예약 검사 $it",null,null,LocalDate.now().toString()))}
        try {
            events.forEachIndexed{index,event->db.put("reminder",event.id,MemoReminder(event.id,Instant.now().plusSeconds(86400+index.toLong()).toString()))}
            MemoReminders.restore(app);assertEquals(100,prefs.all.size)
            db.deleteSchedule(events.first().id)
            val next=events.last()
            db.put("reminder",next.id,MemoReminder(next.id,Instant.now().plusSeconds(10).toString()))
            MemoReminders.restore(app)
            assertEquals(100,prefs.all.size);assertFalse(prefs.contains(events.first().id.toString()));assertTrue(prefs.contains(next.id.toString()))
            ui.waitUntil(35000){manager.activeNotifications.any{it.tag=="memo-${next.id}"}}
            // Posting is visible before the receiver finishes refilling the alarm window.
            ui.waitUntil(10000){db.get("reminder",next.id,MemoReminder::class.java)==null&&prefs.all.size==100}
            assertNull(db.get("reminder",next.id,MemoReminder::class.java))
            assertEquals(100,prefs.all.size)
        }finally{events.forEach{MemoReminders.cancel(app,it.id);db.deleteSchedule(it.id)}}
    }
}
