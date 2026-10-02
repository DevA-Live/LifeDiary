package com.lifediary.app
import retrofit2.http.*
import retrofit2.Response
import java.time.ZoneId
enum class Mood(val label: String) { POSITIVE("😊 좋았어요"), NEUTRAL("😐 보통이에요"), NEGATIVE("😞 아쉬웠어요") }
data class Review(val id: Long? = null, val eventId: Long? = null, val mood: Mood? = null, val quickMemo: String? = null)
data class ReviewEnvelope(val review: Review?)
data class ReviewInput(val mood: Mood, val quickMemo: String)
data class DiaryEntry(val id: Long? = null, val date: String, val title: String, val content: String, val mood: Mood? = null, val generatedByAi: Boolean = false)
data class DiaryInput(val title: String, val content: String, val mood: Mood?, val generatedByAi: Boolean)
data class AiContext(val type: String, val date: String, val eventId: Long? = null, val zoneId: String = ZoneId.systemDefault().id)
data class ConversationItem(val id: Long, val contextType: String, val date: String, val eventId: Long?, val zoneId: String)
data class ChatMessage(val id: Long, val role: String, val content: String)
data class Proposal(val id: Long, val action: String, val eventId: Long?, val inputJson: String?, val state: String)
data class ChatResult(val conversation: ConversationItem, val messages: List<ChatMessage>, val proposals: List<Proposal>)
data class ChatInput(val conversationId: Long?, val context: AiContext, val message: String)
data class DraftInput(val context: AiContext, val conversationId: Long?)
data class ConfirmInput(val confirmed: Boolean)
interface JournalApi {
    @GET("api/schedules/{id}/review") suspend fun review(@Path("id") id: Long): ReviewEnvelope
    @PUT("api/schedules/{id}/review") suspend fun saveReview(@Path("id") id: Long, @Body input: ReviewInput): Review
    @GET("api/diaries") suspend fun diaries(@Query("q") query: String = ""): List<DiaryEntry>
    @PUT("api/diaries/{date}") suspend fun saveDiary(@Path("date") date: String, @Body input: DiaryInput): DiaryEntry
    @DELETE("api/diaries/{date}") suspend fun deleteDiary(@Path("date") date: String): Response<Unit>
    @GET("api/ai/conversations") suspend fun conversations(): List<ConversationItem>
    @GET("api/ai/conversations/{id}") suspend fun conversation(@Path("id") id: Long): ChatResult
    @POST("api/ai/chat") suspend fun chat(@Body input: ChatInput): ChatResult
    @POST("api/ai/diary-draft") suspend fun draft(@Body input: DraftInput): DiaryEntry
    @POST("api/ai/proposals/{id}/confirm") suspend fun confirm(@Path("id") id: Long, @Body input: ConfirmInput): Proposal
}

