package com.lifediary.app
import android.app.NotificationManager
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import java.time.*

class ManyEndNotificationsTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    @Test fun hundredsOfOccurrencesStillDeliverNextAlarm() {
        val app=ui.activity
        val automation=InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.executeShellCommand("pm grant ${app.packageName} android.permission.POST_NOTIFICATIONS").close()
        automation.executeShellCommand("appops set ${app.packageName} SCHEDULE_EXACT_ALARM allow").close()
        val now=Instant.now()
        val entries=(0..519).map {index->Schedule(id=900000L+index,title="반복 알림 검사",startAt=now.minusSeconds(60).toString(),
            endAt=(if(index==0)now.plusSeconds(15) else now.plusSeconds(86400L+index*60L)).toString(),
            date=LocalDate.now().toString(),location="",memo="",notificationEnabled=true)}
        try {
            entries.forEach{LocalStore.get(app).put("schedule",it.id,it)}
            ui.waitUntil(20000){!ui.activity.isFinishing}
            EndNotifications.sync(app,entries)
            val manager=app.getSystemService(NotificationManager::class.java)
            ui.waitUntil(45000){manager.activeNotifications.any{it.tag=="900000"}}
        } finally {entries.forEach{EndNotifications.cancel(app,it.id);LocalStore.get(app).deleteSchedule(it.id)}}
    }
}
