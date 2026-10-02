package com.lifediary.app
import android.app.NotificationManager
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.Assert.*
import java.time.*

class MemoReminderTest {
    @Test fun reminderAlarmDeliversStoredMemo() {
        val instrumentation=InstrumentationRegistry.getInstrumentation();val app=instrumentation.targetContext
        instrumentation.uiAutomation.executeShellCommand("pm grant ${app.packageName} android.permission.POST_NOTIFICATIONS").close()
        instrumentation.uiAutomation.executeShellCommand("appops set ${app.packageName} SCHEDULE_EXACT_ALARM allow").close()
        val db=LocalStore.get(app);val event=db.saveSchedule(null,ScheduleInput("리마인드 검사",null,null,LocalDate.now().toString(),memo="라켓 준비"))
        val manager=app.getSystemService(NotificationManager::class.java)
        try {
            MemoReminders.save(app,event.id,Instant.now().plusSeconds(3))
            val deadline=System.currentTimeMillis()+30000
            while(System.currentTimeMillis()<deadline&&manager.activeNotifications.none{it.tag=="memo-${event.id}"})Thread.sleep(200)
            val notification=manager.activeNotifications.firstOrNull{it.tag=="memo-${event.id}"}
            assertNotNull(notification)
            assertEquals("라켓 준비",notification!!.notification.extras.getCharSequence("android.text").toString())
            assertNull(db.get("reminder",event.id,MemoReminder::class.java))
        }finally {MemoReminders.cancel(app,event.id);manager.cancel("memo-${event.id}",2);db.deleteSchedule(event.id)}
    }
}
