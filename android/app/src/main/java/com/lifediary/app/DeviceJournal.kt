package com.lifediary.app

import android.content.Context
import com.google.gson.Gson
import com.google.gson.JsonObject
import retrofit2.Response
import retrofit2.http.*
import java.time.*

data class DeviceTurn(val role: String,val content: String)
data class DeviceAiInput(val date: String,val zoneId: String,val message: String?,val events: List<Schedule>,val reviews: List<Review>,val history: List<DeviceTurn>,val confirmedMood: Mood?)
interface DeviceAiApi {
    @POST("api/ai/device/chat") suspend fun chat(@Body input: DeviceAiInput): JsonObject
    @POST("api/ai/device/draft") suspend fun draft(@Body input: DeviceAiInput): DiaryEntry
}
data class PendingLocal(val createdAt: String,val expected: Schedule?)
class DeviceJournal(context: Context): JournalApi {
    private val app=context.applicationContext
    private val db=LocalStore.get(app)
    private val ai=ApiClient.create(app,180).create(DeviceAiApi::class.java)
    private val gson=Gson()
    override suspend fun review(id: Long)=ReviewEnvelope(db.get("review",id,Review::class.java))
    override suspend fun saveReview(id: Long,input: ReviewInput): Review {
        require(db.get("schedule",id,Schedule::class.java)!=null){"일정을 찾을 수 없습니다."}
        require(input.quickMemo.length<=4000)
        return Review(id,id,input.mood,input.quickMemo).also{db.put("review",id,it)}
    }
    override suspend fun diaries(query: String)=db.all("diary",DiaryEntry::class.java).filter{it.title.contains(query)||it.content.contains(query)}.sortedByDescending{it.date}
    override suspend fun saveDiary(date: String,input: DiaryInput): DiaryEntry {
        LocalDate.parse(date);require(input.title.isNotBlank()&&input.title.length<=200&&input.content.isNotBlank()&&input.content.length<=12000)
        return DiaryEntry(db.get("diary",date,DiaryEntry::class.java)?.id?:db.nextId(),date,input.title,input.content,input.mood,input.generatedByAi).also{db.put("diary",date,it)}
    }
    override suspend fun deleteDiary(date: String): Response<Unit> {db.remove("diary",date);return Response.success(Unit)}
    override suspend fun conversations()=db.all("chat",ChatResult::class.java).map{it.conversation}.sortedByDescending{it.id}
    override suspend fun conversation(id: Long)=requireNotNull(db.get("chat",id,ChatResult::class.java)){"대화를 찾을 수 없습니다."}
    private fun payload(ctx: AiContext,text: String?,messages: List<ChatMessage>,daily: Boolean): DeviceAiInput {
        val events=db.schedules().filter{if(daily) it.occursOn(LocalDate.parse(ctx.date)) else kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(it.startDate(),LocalDate.parse(ctx.date)))<=7}.take(60)
        val ids=events.map{it.id}.toSet()
        val reviews=db.all("review",Review::class.java).filter{it.eventId in ids}
        val moods=reviews.mapNotNull{it.mood}.distinct()
        val confirmed=messages.filter{it.role=="user"}.mapNotNull{when(it.content.trim()){ "좋음","좋았어요"->Mood.POSITIVE;"보통","보통이에요"->Mood.NEUTRAL;"아쉬움","아쉬웠어요"->Mood.NEGATIVE;else->null}}.lastOrNull()
        return DeviceAiInput(ctx.date,ctx.zoneId,text,events,reviews,messages.takeLast(40).map{DeviceTurn(it.role,it.content)},confirmed?:moods.singleOrNull())
    }
    override suspend fun chat(input: ChatInput): ChatResult {
        val prior=input.conversationId?.let{conversation(it)}
        val c=prior?.conversation?:ConversationItem(db.nextId(),input.context.type,input.context.date,input.context.eventId,input.context.zoneId)
        val history=prior?.messages.orEmpty()
        val answer=ai.chat(payload(input.context,input.message,history,false))
        val proposals=prior?.proposals.orEmpty().map{if(it.state=="PENDING")it.copy(state="SUPERSEDED")else it}.toMutableList()
        val raw=answer.get("proposal")?.takeIf{it.isJsonObject}?.asJsonObject
        if(raw!=null) {
            val id=db.nextId();val target=raw.get("eventId")?.takeUnless{it.isJsonNull}?.asLong
            val expected=target?.let{db.get("schedule",it,Schedule::class.java)}
            val action=raw.get("action").asString
            val body=if(action=="DELETE")gson.toJson(expected?.input())else raw.get("input").toString()
            proposals.add(Proposal(id,action,target,body,"PENDING"));db.put("pending",id,PendingLocal(Instant.now().toString(),expected))
        }
        val messages=history+ChatMessage(db.nextId(),"user",input.message)+ChatMessage(db.nextId(),"assistant",answer.get("reply").asString)
        return ChatResult(c,messages,proposals).also{db.put("chat",c.id,it)}
    }
    override suspend fun draft(input: DraftInput): DiaryEntry {
        val history=db.all("chat",ChatResult::class.java).filter{it.conversation.date==input.context.date}.flatMap{it.messages}
        return ai.draft(payload(input.context,null,history,true))
    }
    override suspend fun confirm(id: Long,input: ConfirmInput): Proposal = db.transaction {
        val chat=requireNotNull(db.all("chat",ChatResult::class.java).find{it.proposals.any{p->p.id==id}})
        val p=chat.proposals.first{it.id==id};require(p.state=="PENDING"){"이미 처리되거나 이전 대화의 제안입니다."}
        if(input.confirmed) {
            val pending=requireNotNull(db.get("pending",id,PendingLocal::class.java))
            require(Instant.parse(pending.createdAt).plusSeconds(900)>Instant.now()){ "만료된 제안입니다. 다시 요청하세요." }
            if(p.action!="CREATE")require(pending.expected!=null&&db.get("schedule",p.eventId!!,Schedule::class.java)==pending.expected){"일정이 변경되었습니다. 다시 요청하세요."}
            when(p.action){
                "CREATE"->db.saveSchedule(null,gson.fromJson(p.inputJson,ScheduleInput::class.java))
                "UPDATE"->db.saveSchedule(p.eventId,gson.fromJson(p.inputJson,ScheduleInput::class.java))
                "DELETE"->db.deleteSchedule(p.eventId!!)
                else->error("지원하지 않는 변경입니다.")
            }
        }
        val updated=p.copy(state=if(input.confirmed)"APPLIED" else "CANCELED")
        db.put("chat",chat.conversation.id,chat.copy(proposals=chat.proposals.map{if(it.id==id)updated else it}))
        EndNotifications.sync(app,db.schedules());updated
    }
}
