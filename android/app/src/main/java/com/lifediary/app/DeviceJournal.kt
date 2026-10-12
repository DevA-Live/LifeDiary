package com.lifediary.app

import android.content.Context
import com.google.gson.Gson
import com.google.gson.JsonObject
import retrofit2.Response
import retrofit2.http.*
import java.time.*

data class DeviceTurn(val role: String,val content: String)
data class DeviceAiInput(val date: String,val zoneId: String,val message: String?,val events: List<Schedule>,val reviews: List<Review>,val history: List<DeviceTurn>,val confirmedMood: Mood?,val contextType: String="GENERAL",val eventId: Long?=null,val diary: DiaryEntry?=null)
interface DeviceAiApi {
    @POST("api/ai/device/chat") suspend fun chat(@Body input: DeviceAiInput): JsonObject
    @POST("api/ai/device/draft") suspend fun draft(@Body input: DeviceAiInput): DiaryEntry
}
data class PendingLocal(val createdAt: String,val expected: Schedule?)
class DeviceJournal(context: Context,private val ai: DeviceAiApi=ApiClient.create(context,180).create(DeviceAiApi::class.java)): JournalApi {
    private val app=context.applicationContext
    private val db=LocalStore.get(app)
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
        val day=LocalDate.parse(ctx.date)
        val all=db.schedules()
        val events=all.filter{if(daily) it.occursOn(day) else it.id==ctx.eventId || kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(it.startDate(),day))<=7}.sortedBy{if(it.id==ctx.eventId)0 else 1}.take(60)
        if(!daily&&ctx.type=="EVENT_REVIEW")require(events.any{it.id==ctx.eventId}){"대화할 일정을 찾을 수 없습니다."}
        val ids=events.filter{if(!daily&&ctx.type=="EVENT_REVIEW")it.id==ctx.eventId else it.occursOn(day)}.map{it.id}.toSet()
        val reviews=db.all("review",Review::class.java).filter{it.eventId in ids}
        val moods=reviews.mapNotNull{it.mood}.distinct()
        val confirmed=(messages.filter{it.role=="user"}.map{it.content}+listOfNotNull(text)).mapNotNull{when(it.trim()){ "좋음","좋았어요"->Mood.POSITIVE;"보통","보통이에요"->Mood.NEUTRAL;"아쉬움","아쉬웠어요"->Mood.NEGATIVE;else->null}}.lastOrNull()
        val diary=if(ctx.type=="DIARY"||daily)db.get("diary",ctx.date,DiaryEntry::class.java) else null
        return DeviceAiInput(ctx.date,ctx.zoneId,text,events,reviews,messages.takeLast(40).map{DeviceTurn(it.role,it.content)},confirmed?:moods.singleOrNull(),if(daily)"DIARY" else ctx.type,if(daily)null else ctx.eventId,diary)
    }
    override suspend fun chat(input: ChatInput): ChatResult {
        val prior=input.conversationId?.let{conversation(it)}
        val c=prior?.conversation?:ConversationItem(db.nextId(),input.context.type,input.context.date,input.context.eventId,input.context.zoneId)
        val history=prior?.messages.orEmpty()
        val proposals=prior?.proposals.orEmpty().map{if(it.state=="PENDING")it.copy(state="SUPERSEDED")else it}.toMutableList()
        // A new instruction invalidates old cards even if this request subsequently fails.
        if(prior!=null) db.put("chat",c.id,prior.copy(proposals=proposals))
        val ctx=AiContext(c.contextType,c.date,c.eventId,c.zoneId)
        val request=payload(ctx,input.message,history,false)
        val answer=ai.chat(request)
        require(answer.get("reply")?.takeUnless{it.isJsonNull}?.asString?.isNotBlank()==true){"AI 응답이 비어 있습니다. 다시 시도하세요."}
        return db.transaction {
        val raw=answer.get("proposal")?.takeIf{it.isJsonObject}?.asJsonObject
        if(raw!=null) {
            val id=db.nextId();val target=raw.get("eventId")?.takeUnless{it.isJsonNull}?.asLong
            val expected=request.events.find{it.id==target}
            val action=raw.get("action").asString
            val body=if(action=="DELETE")gson.toJson(expected?.input())else raw.get("input").toString()
            proposals.add(Proposal(id,action,target,body,"PENDING"));db.put("pending",id,PendingLocal(Instant.now().toString(),expected))
        }
        val messages=history+ChatMessage(db.nextId(),"user",input.message)+ChatMessage(db.nextId(),"assistant",answer.get("reply").asString)
        ChatResult(c,messages,proposals).also{db.put("chat",c.id,it)}
        }
    }
    override suspend fun draft(input: DraftInput): DiaryEntry {
        val history=db.all("chat",ChatResult::class.java).filter{it.conversation.date==input.context.date}.flatMap{it.messages}.sortedBy{it.id}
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
