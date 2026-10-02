package com.lifediary.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.*
import java.util.UUID
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

enum class Category(val label: String) { SCHOOL("학교"), WORK("업무"), APPOINTMENT("약속"), EXERCISE("운동"), PERSONAL("개인"), OTHER("기타") }
enum class EventStatus(val label: String) { UPCOMING("예정"), IN_PROGRESS("진행 중"), COMPLETED("완료"), CANCELED("취소됨") }
data class Schedule(val id: Long, val title: String, val startAt: String?, val endAt: String?,
    val date: String?, val location: String?, val memo: String?, val category: Category = Category.OTHER,
    val status: EventStatus = EventStatus.UPCOMING, val notificationEnabled: Boolean = false, val routineId: Long? = null) {
    fun startDate(): LocalDate = startAt?.let { Instant.parse(it).atZone(ZoneId.systemDefault()).toLocalDate() } ?: LocalDate.parse(date)
    fun occursOn(day: LocalDate): Boolean {
        if (startAt == null || endAt == null) return startDate() == day
        val zone = ZoneId.systemDefault()
        return Instant.parse(startAt) < day.plusDays(1).atStartOfDay(zone).toInstant() && Instant.parse(endAt) > day.atStartOfDay(zone).toInstant()
    }
    fun timeLabel(): String {
        val format = DateTimeFormatter.ofPattern("M/d HH:mm")
        fun local(value: String) = Instant.parse(value).atZone(ZoneId.systemDefault()).format(format)
        return startAt?.let { local(it) + (endAt?.let { end -> " – ${local(end)}" } ?: " · 종료 미정") } ?: "시간 미지정"
    }
    fun input() = ScheduleInput(title, startAt, endAt, date ?: startDate().toString(), location.orEmpty(), memo.orEmpty(), category, status, notificationEnabled)
    fun statusLabel(): String = when {
        status==EventStatus.COMPLETED||status==EventStatus.CANCELED->status.label
        endAt!=null&&Instant.parse(endAt)<=Instant.now()->"종료 · 완료 확인 대기"
        startAt!=null&&Instant.parse(startAt)<=Instant.now()->"진행 중"
        else->"예정"
    }
}
data class ScheduleInput(val title: String, val startAt: String?, val endAt: String?, val date: String,
    val location: String = "", val memo: String = "", val category: Category = Category.OTHER,
    val status: EventStatus = EventStatus.UPCOMING, val notificationEnabled: Boolean = false)
interface ScheduleApi {
    @GET("api/schedules") suspend fun list(): List<Schedule>
    @POST("api/schedules") suspend fun create(@Body input: ScheduleInput): Schedule
    @PUT("api/schedules/{id}") suspend fun update(@Path("id") id: Long, @Body input: ScheduleInput): Schedule
    @DELETE("api/schedules/{id}") suspend fun delete(@Path("id") id: Long): retrofit2.Response<Unit>
}
data class ScheduleState(val items: List<Schedule> = emptyList(), val busy: Boolean = false, val error: String? = null, val initialized: Boolean = false, val notice: String? = null)
class ScheduleViewModel(application: Application) : AndroidViewModel(application) {
    private val preferences = application.getSharedPreferences("installation", 0)
    private val clientId = preferences.getString("clientId", null) ?: UUID.randomUUID().toString().also {
        preferences.edit().putString("clientId", it).apply()
    }
    private val api = Retrofit.Builder().baseUrl(BuildConfig.API_BASE_URL)
        .client(OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("X-Client-Id", clientId).build())
        }.build()).addConverterFactory(GsonConverterFactory.create()).build().create(ScheduleApi::class.java)
    private val mutable = MutableStateFlow(ScheduleState())
    private val local=LocalStore.get(application)
    val state = mutable.asStateFlow()
    init { refresh() }
    fun refresh() = execute {
        mutable.value = mutable.value.copy(items = local.schedules())
        EndNotifications.sync(getApplication(), mutable.value.items)
    }
    fun clearError() { mutable.value = mutable.value.copy(error = null) }
    fun save(id: Long?, input: ScheduleInput, onSaved: () -> Unit) = execute {
        val saved = local.saveSchedule(id,input)
        mutable.value = mutable.value.copy(items = mutable.value.items.filterNot { it.id == saved.id } + saved)
        EndNotifications.sync(getApplication(), mutable.value.items)
        onSaved()
    }
    fun delete(id: Long, onDeleted: () -> Unit) = execute {
        MemoReminders.cancel(getApplication(),id)
        local.deleteSchedule(id)
        mutable.value = mutable.value.copy(items = mutable.value.items.filterNot { it.id == id })
        EndNotifications.cancel(getApplication(), id)
        onDeleted()
    }
    fun importServer() = execute {
        val journal=ApiClient.create(getApplication()).create(JournalApi::class.java)
        val remote=api.list()
        val routines=ApiClient.create(getApplication()).create(RoutineApi::class.java).list()
        val diaries=journal.diaries()
        val reviews=remote.mapNotNull{journal.review(it.id).review?.takeIf{r->r.eventId!=null}}
        val chats=journal.conversations().map{journal.conversation(it.id)}
        local.transaction {
            fun <T> merge(kind: String,id: Any,value: T,type: Class<T>) {if(local.get("imported","$kind:$id",String::class.java)==null) {if(local.get(kind,id,type)==null) local.put(kind,id,value as Any);local.put("imported","$kind:$id","done")}}
            remote.forEach{merge("schedule",it.id,it,Schedule::class.java)}
            routines.forEach{merge("routine",it.id,it,WeeklyRoutine::class.java)}
            diaries.forEach{merge("diary",it.date,it,DiaryEntry::class.java)}
            reviews.forEach{merge("review",it.eventId!!,it,Review::class.java)}
            chats.forEach{merge("chat",it.conversation.id,it.copy(proposals=it.proposals.map{p->p.copy(state=if(p.state=="PENDING")"SUPERSEDED" else p.state)}),ChatResult::class.java)}
        }
        mutable.value=mutable.value.copy(items=local.schedules())
        EndNotifications.sync(getApplication(),mutable.value.items)
        mutable.value=mutable.value.copy(notice="서버 기록을 기기로 가져왔습니다. 기존 기기 기록은 덮어쓰지 않았습니다.")
    }
    private fun execute(action: suspend () -> Unit) {
        if (mutable.value.busy) return
        mutable.value = mutable.value.copy(busy = true, error = null, notice = null)
        viewModelScope.launch {
            try {
                action()
                mutable.value = mutable.value.copy(busy = false, initialized = true)
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (error: Exception) {
                val message = when (error) {
                    is java.io.IOException -> "서버에 연결할 수 없습니다. 연결을 확인하고 다시 시도하세요."
                    is retrofit2.HttpException -> if (error.code() == 404) "일정을 찾을 수 없습니다. 새로고침해 주세요." else "저장 내용을 확인해 주세요. (오류 ${error.code()})"
                    else -> "요청을 처리하지 못했습니다. 다시 시도해 주세요."
                }
                mutable.value = mutable.value.copy(busy = false, initialized = true, error = message)
            }
        }
    }
}
