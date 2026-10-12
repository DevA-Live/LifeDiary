package com.lifediary.app
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import retrofit2.HttpException
import org.json.JSONObject
import java.time.LocalDate

data class JournalState(
    val page: String = "list", val context: AiContext = AiContext("DIARY", LocalDate.now().toString()),
    val review: Review? = null, val chat: ChatResult? = null, val draft: DiaryEntry? = null,
    val diaries: List<DiaryEntry> = emptyList(), val conversations: List<ConversationItem> = emptyList(),
    val busy: Boolean = false, val error: String? = null, val notice: String? = null, val revision: Int = 0
)
class JournalViewModel(app: Application) : AndroidViewModel(app) {
    private val api: JournalApi=DeviceJournal(app)
    private val mutable=MutableStateFlow(JournalState())
    val state=mutable.asStateFlow()
    fun clearError() {mutable.value=mutable.value.copy(error=null,notice=null)}
    fun open(page: String, context: AiContext) {
        if(mutable.value.busy) return
        mutable.value=JournalState(page=page,context=context)
        when(page) {
            "review" -> loadReview()
            "list" -> loadDiaries()
            "history" -> loadHistory()
        }
    }
    fun loadReview() = run {
        val id=mutable.value.context.eventId ?: return@run
        mutable.value=mutable.value.copy(review=api.review(id).review)
    }
    fun saveReview(mood: Mood, memo: String, chat: Boolean) = run {
        val id=mutable.value.context.eventId ?: return@run
        val review=api.saveReview(id,ReviewInput(mood,memo))
        EndNotifications.cancel(getApplication(),id)
        mutable.value=mutable.value.copy(review=review,page=if(chat) "chat" else "review",
            notice=if(chat) null else "감정과 메모를 저장했습니다.")
    }
    fun loadDiaries() = run {mutable.value=mutable.value.copy(diaries=api.diaries())}
    fun loadHistory() = run {mutable.value=mutable.value.copy(conversations=api.conversations())}
    fun openDiary(entry: DiaryEntry) {
        mutable.value=mutable.value.copy(page="detail",draft=entry,context=AiContext("DIARY",entry.date),error=null,notice=null)
    }
    fun editDiary() {mutable.value=mutable.value.copy(page="edit",revision=mutable.value.revision+1)}
    fun newDiary(date: String) {
        val existing=mutable.value.diaries.find{it.date==date}
        mutable.value=mutable.value.copy(page="edit",context=AiContext("DIARY",date),
            draft=existing ?: DiaryEntry(date=date,title="",content=""),revision=mutable.value.revision+1)
    }
    fun diaryChat() {mutable.value=mutable.value.copy(page="chat",chat=null)}
    fun openConversation(id: Long) = run {
        val chat=api.conversation(id);val c=chat.conversation
        mutable.value=mutable.value.copy(page="chat",chat=chat,context=AiContext(c.contextType,c.date,c.eventId,c.zoneId))
    }
    fun send(text: String, sent: () -> Unit) = run {
        val id=mutable.value.chat?.conversation?.id
        try {
            val chat=api.chat(ChatInput(id,mutable.value.context,text))
            mutable.value=mutable.value.copy(chat=chat);sent()
        } catch(e: Exception) {
            if(id!=null) mutable.value=mutable.value.copy(chat=api.conversation(id))
            throw e
        }
    }
    fun confirm(proposal: Proposal, accept: Boolean, changed: () -> Unit) = run {
        api.confirm(proposal.id,ConfirmInput(accept))
        mutable.value=mutable.value.copy(chat=api.conversation(mutable.value.chat!!.conversation.id))
        if(accept) changed()
    }
    fun generate() = run {
        val draft=api.draft(DraftInput(mutable.value.context,mutable.value.chat?.conversation?.id))
        val existing=api.diaries().find{it.date==draft.date}
        mutable.value=mutable.value.copy(draft=draft.copy(id=existing?.id),page="edit",revision=mutable.value.revision+1,notice="아직 저장되지 않은 AI 초안입니다.")
    }
    fun saveDiary(title: String,content: String,mood: Mood?) = run {
        val d=mutable.value.draft!!
        val saved=api.saveDiary(d.date,DiaryInput(title,content,mood,d.generatedByAi))
        mutable.value=mutable.value.copy(draft=saved,page="detail",notice="일기를 저장했습니다.")
    }
    fun deleteDiary() = run {
        val response=api.deleteDiary(mutable.value.draft!!.date)
        if(!response.isSuccessful) throw HttpException(response)
        mutable.value=mutable.value.copy(page="list",draft=null,diaries=api.diaries(),notice="일기를 삭제했습니다.")
    }
    fun backToList() { mutable.value=mutable.value.copy(page="list",error=null,notice=null);loadDiaries() }
    private fun run(action: suspend () -> Unit) {
        if(mutable.value.busy) return
        mutable.value=mutable.value.copy(busy=true,error=null,notice=null)
        viewModelScope.launch {
            try {action()} catch(e: CancellationException){throw e}
            catch(e: Exception) {
                val error=if(e is HttpException) runCatching {
                    JSONObject(e.response()?.errorBody()?.string().orEmpty()).optString("message").takeIf{it.isNotBlank()}
                }.getOrNull() ?: "요청에 실패했습니다. (오류 ${e.code()})"
                else if(e is IllegalArgumentException || e is IllegalStateException) e.message ?: "입력을 확인하세요." else "AI 서버 연결을 확인해 주세요. 기기 기록과 입력 내용은 유지됩니다."
                mutable.value=mutable.value.copy(error=error)
            } finally {mutable.value=mutable.value.copy(busy=false)}
        }
    }
}
