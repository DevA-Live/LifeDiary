package com.lifediary.app
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.Assert.*
import kotlinx.coroutines.runBlocking
import java.time.*
import android.app.Application

@RunWith(AndroidJUnit4::class)
class DeviceIntegrationTest {
    @Test fun importedServerScheduleIsPreservedAndNotResurrected()=runBlocking {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val api=ApiClient.create(context).create(ScheduleApi::class.java)
        val remote=api.create(ScheduleInput("import-${System.currentTimeMillis()}",null,null,LocalDate.now().toString()))
        val db=LocalStore.get(context)
        var model: ScheduleViewModel?=null
        try {
            instrumentation.runOnMainSync {model=ScheduleViewModel(context.applicationContext as Application);model!!.importServer()}
            // initial refresh is synchronous in the main coroutine; wait until import completed.
            repeat(100){if(db.get("schedule",remote.id,Schedule::class.java)==null)Thread.sleep(100)}
            assertEquals(model!!.state.value.toString(),remote,db.get("schedule",remote.id,Schedule::class.java))
            assertTrue(api.list().any{it.id==remote.id})
            db.deleteSchedule(remote.id)
            instrumentation.runOnMainSync {model!!.importServer()}
            Thread.sleep(2000)
            assertNull(db.get("schedule",remote.id,Schedule::class.java))
        }finally {api.delete(remote.id);db.deleteSchedule(remote.id)}
    }
    @Test fun actualGemmaProposalOnlyWritesDeviceAfterConfirmation()=runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val db=LocalStore.get(context);val api=DeviceJournal(context)
        val date=LocalDate.now().plusDays(1).toString();val before=db.schedules().map{it.id}.toSet()
        val c=api.chat(ChatInput(null,AiContext("CALENDAR",date),"${date} 오후 4시부터 6시까지 모델검증 테니스 일정 추가해줘. 알림은 꺼줘."))
        try {
            assertEquals(before,db.schedules().map{it.id}.toSet())
            val p=c.proposals.single{it.state=="PENDING"};api.confirm(p.id,ConfirmInput(true))
            val event=db.schedules().single{it.id !in before}
            assertEquals(date,event.date)
            assertEquals(16,Instant.parse(event.startAt).atZone(ZoneId.systemDefault()).hour)
            assertEquals(18,Instant.parse(event.endAt).atZone(ZoneId.systemDefault()).hour)
            assertEquals("APPLIED",api.conversation(c.conversation.id).proposals.first().state)
        }finally {db.schedules().filter{it.id !in before}.forEach{db.deleteSchedule(it.id)};db.remove("chat",c.conversation.id);c.proposals.forEach{db.remove("pending",it.id)}}
    }
}
