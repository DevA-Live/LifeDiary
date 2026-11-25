package com.lifediary.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import retrofit2.http.*
import java.time.*

data class RoutineTime(val day: Int,val startMinute: Int,val endMinute: Int)
data class RoutineInput(val title: String="",val daysMask: Int=1,val startMinute: Int=540,val endMinute: Int=600,
    val startsOn: String=LocalDate.now().toString(),val endsOn: String=LocalDate.now().plusWeeks(16).toString(),
    val zoneId: String=ZoneId.systemDefault().id,val location: String="",val memo: String="",
    val category: Category=Category.OTHER,val notificationEnabled: Boolean=false,val times: List<RoutineTime>?=null) {
    fun weeklyTimes()=times ?: (0..6).filter{daysMask and (1 shl it)!=0}.map{RoutineTime(it,startMinute,endMinute)}
}
data class WeeklyRoutine(val id: Long,val title: String,val daysMask: Int,val startMinute: Int,val endMinute: Int,
    val startsOn: String,val endsOn: String,val zoneId: String,val location: String?,val memo: String?,
    val category: Category,val notificationEnabled: Boolean,val times: List<RoutineTime>?=null) {
    fun input()=RoutineInput(title,daysMask,startMinute,endMinute,startsOn,endsOn,zoneId,location.orEmpty(),memo.orEmpty(),category,notificationEnabled,times)
}
interface RoutineApi {
    @GET("api/routines") suspend fun list(): List<WeeklyRoutine>
    @POST("api/routines") suspend fun create(@Body input: RoutineInput): WeeklyRoutine
    @PUT("api/routines/{id}") suspend fun update(@Path("id") id: Long,@Body input: RoutineInput): WeeklyRoutine
    @DELETE("api/routines/{id}") suspend fun delete(@Path("id") id: Long): retrofit2.Response<Unit>
}
data class TimetableState(val items: List<WeeklyRoutine> = emptyList(),val busy: Boolean=false,val error: String?=null)
class TimetableViewModel(app: Application): AndroidViewModel(app) {
    private val local=LocalStore.get(app)
    private val mutable=MutableStateFlow(TimetableState())
    val state=mutable.asStateFlow()
    init {refresh()}
    fun refresh()=run {mutable.value=mutable.value.copy(items=local.routines())}
    fun save(id: Long?,input: RoutineInput,done: ()->Unit)=run {
        local.saveRoutineGroup(id,input)
        mutable.value=mutable.value.copy(items=local.routines());EndNotifications.sync(getApplication(),local.schedules());done()
    }
    fun delete(id: Long,done: ()->Unit)=run {
        val title=local.routines().find{it.id==id}?.title?.trim()
        local.transaction {local.routines().filter{it.title.trim()==title}.forEach{local.deleteRoutine(it.id)}}
        mutable.value=mutable.value.copy(items=local.routines());EndNotifications.sync(getApplication(),local.schedules());done()
    }
    private fun run(block: suspend ()->Unit) {
        if(mutable.value.busy)return
        mutable.value=mutable.value.copy(busy=true,error=null)
        viewModelScope.launch {
            try {block()} catch(e: CancellationException){throw e}
            catch(e: Exception){mutable.value=mutable.value.copy(error=if(e is retrofit2.HttpException)
                "저장하지 못했습니다. 시간·기간을 확인하고 다시 시도하세요. (${e.code()})" else e.message ?: "기기에 저장하지 못했습니다. 다시 시도하세요.")}
            finally {mutable.value=mutable.value.copy(busy=false)}
        }
    }
}
fun minuteLabel(minute: Int)=(if(minute>1440)"다음날 " else "")+"%02d:%02d".format(if(minute>1440)(minute%1440)/60 else minute/60,minute%60)
fun snapMinute(y: Float,height: Float)=((y/height*1440/15).toInt()*15).coerceIn(0,1425)
