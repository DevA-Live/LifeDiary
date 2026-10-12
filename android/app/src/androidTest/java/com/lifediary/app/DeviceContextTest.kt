package com.lifediary.app

import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.google.gson.JsonObject
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Assert.*
import java.io.IOException
import java.time.LocalDate

class DeviceContextTest {
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    @Test fun eventReviewAndDiarySendOnlyRelevantMoodAndContent()=runBlocking {
        val db=LocalStore.get(context);val day=LocalDate.of(2077,6,10)
        val a=db.saveSchedule(null,ScheduleInput("대상 일정",null,null,day.toString()))
        val b=db.saveSchedule(null,ScheduleInput("다른 날 일정",null,null,day.plusDays(1).toString()))
        val chats=mutableListOf<Long>();var captured: DeviceAiInput?=null
        val fake=object:DeviceAiApi {
            override suspend fun chat(input: DeviceAiInput):JsonObject {captured=input;return JsonObject().apply{addProperty("reply","기록을 확인했어요.")}}
            override suspend fun draft(input: DeviceAiInput):DiaryEntry {captured=input;return DiaryEntry(date=input.date,title="초안",content="초안 본문")}
        }
        val api=DeviceJournal(context,fake)
        try {
            api.saveReview(a.id,ReviewInput(Mood.POSITIVE,"대상 후기"));api.saveReview(b.id,ReviewInput(Mood.NEGATIVE,"다른 날 후기"))
            chats+=api.chat(ChatInput(null,AiContext("EVENT_REVIEW",day.toString(),a.id),"이 일정 이야기하자")).conversation.id
            assertEquals(a.id,captured!!.eventId);assertEquals("EVENT_REVIEW",captured!!.contextType)
            assertEquals(listOf(a.id),captured!!.reviews.map{it.eventId});assertEquals(Mood.POSITIVE,captured!!.confirmedMood)
            api.saveDiary(day.toString(),DiaryInput("저장한 제목","이미 저장한 본문",null,false))
            chats+=api.chat(ChatInput(null,AiContext("DIARY",day.toString()),"이 일기 이야기하자")).conversation.id
            assertEquals("이미 저장한 본문",captured!!.diary?.content)
            api.draft(DraftInput(AiContext("DIARY",day.toString()),null))
            assertEquals("이미 저장한 본문",api.diaries().first{it.date==day.toString()}.content)
        }finally{chats.forEach{db.remove("chat",it)};db.deleteSchedule(a.id);db.deleteSchedule(b.id);api.deleteDiary(day.toString())}
    }
    @Test fun concurrentEditAndFailedFollowUpCannotApplyOldProposal()=runBlocking {
        val db=LocalStore.get(context);val day=LocalDate.now().toString()
        val event=db.saveSchedule(null,ScheduleInput("원래 일정",null,null,day));var offline=false
        val fake=object:DeviceAiApi {
            override suspend fun chat(input: DeviceAiInput):JsonObject {
                if(offline)throw IOException("offline")
                db.saveSchedule(event.id,event.input().copy(title="기다리는 동안 수정"))
                return JsonObject().apply {
                    addProperty("reply","변경안")
                    add("proposal",JsonObject().apply{addProperty("action","UPDATE");addProperty("eventId",event.id);add("input",Gson().toJsonTree(event.input().copy(title="AI 변경")))})
                }
            }
            override suspend fun draft(input: DeviceAiInput):DiaryEntry=throw IOException("offline")
        }
        val api=DeviceJournal(context,fake);var chat:ChatResult?=null
        try {
            val result=api.chat(ChatInput(null,AiContext("CALENDAR",day),"제목 수정해줘"));chat=result
            try {api.confirm(result.proposals.single().id,ConfirmInput(true));fail("stale proposal applied")}catch(_:IllegalArgumentException){}
            assertEquals("기다리는 동안 수정",db.get("schedule",event.id,Schedule::class.java)?.title)
            offline=true
            try {api.chat(ChatInput(result.conversation.id,AiContext("CALENDAR",day),"수정하지 마"));fail("request should fail")}catch(_:IOException){}
            assertEquals("SUPERSEDED",api.conversation(result.conversation.id).proposals.single().state)
            assertEquals(result.messages,api.conversation(result.conversation.id).messages)
        }finally{chat?.let{db.remove("chat",it.conversation.id);it.proposals.forEach{p->db.remove("pending",p.id)}};db.deleteSchedule(event.id)}
    }
}
