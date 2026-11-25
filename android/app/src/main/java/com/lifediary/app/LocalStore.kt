package com.lifediary.app

import android.content.Context
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.google.gson.Gson
import java.time.*

/** Device-owned records. Server import is explicit and atomic; normal reads never access the network. */
class LocalStore private constructor(context: Context): SQLiteOpenHelper(context.applicationContext,"life-diary.db",null,1) {
    private val gson=Gson()
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE documents(kind TEXT NOT NULL, id TEXT NOT NULL, body TEXT NOT NULL, PRIMARY KEY(kind,id))")
        db.execSQL("CREATE TABLE sequence(id INTEGER PRIMARY KEY AUTOINCREMENT)")
    }
    override fun onUpgrade(db: SQLiteDatabase,old: Int,new: Int) = Unit
    @Synchronized fun nextId(): Long = 1_000_000_000L + writableDatabase.insertOrThrow("sequence",null,ContentValues().apply{putNull("id")})
    @Synchronized fun <T> all(kind: String,type: Class<T>): List<T> = readableDatabase.query("documents",arrayOf("body"),"kind=?",arrayOf(kind),null,null,"id").use {c->buildList {while(c.moveToNext()) add(gson.fromJson(c.getString(0),type))}}
    @Synchronized fun <T> get(kind: String,id: Any,type: Class<T>): T? = readableDatabase.query("documents",arrayOf("body"),"kind=? AND id=?",arrayOf(kind,id.toString()),null,null,null).use {if(it.moveToFirst()) gson.fromJson(it.getString(0),type) else null}
    @Synchronized fun put(kind: String,id: Any,value: Any) {writableDatabase.insertWithOnConflict("documents",null,ContentValues().apply {put("kind",kind);put("id",id.toString());put("body",gson.toJson(value))},SQLiteDatabase.CONFLICT_REPLACE).also {check(it!=-1L)}}
    @Synchronized fun remove(kind: String,id: Any) {writableDatabase.delete("documents","kind=? AND id=?",arrayOf(kind,id.toString()))}
    @Synchronized fun <T> transaction(block: ()->T): T {val db=writableDatabase;db.beginTransaction();try {val result=block();db.setTransactionSuccessful();return result}finally {db.endTransaction()}}
    fun schedules()=all("schedule",Schedule::class.java)
    fun saveSchedule(id: Long?,i: ScheduleInput): Schedule {
        require(i.title.isNotBlank()&&i.title.length<=200)
        require(i.endAt==null || (i.startAt!=null&&Instant.parse(i.endAt)>Instant.parse(i.startAt)))
        LocalDate.parse(i.date)
        val key=id?:nextId();val prior=get("schedule",key,Schedule::class.java)
        val s=Schedule(key,i.title,i.startAt,i.endAt,i.date,i.location,i.memo,i.category,i.status,i.notificationEnabled,prior?.routineId)
        put("schedule",key,s);return s
    }
    fun deleteSchedule(id: Long) = transaction {remove("schedule",id);remove("review",id);remove("reminder",id)}
    fun routines()=all("routine",WeeklyRoutine::class.java)
    fun saveRoutineGroup(id: Long?,input: RoutineInput): WeeklyRoutine = transaction {
        val oldTitle=routines().find{it.id==id}?.title?.trim()
        val group=routines().filter{it.title.trim()==input.title.trim()||(oldTitle!=null&&it.title.trim()==oldTitle)}
        val key=id?:group.firstOrNull()?.id
        // Adding another block under an existing name adds to the same group.
        val times=if(id==null) (group.flatMap{it.input().weeklyTimes()}+input.weeklyTimes()).distinct() else input.weeklyTimes()
        group.filter{it.id!=key}.forEach {old->
            removeFuture(old.id)
            schedules().filter{it.routineId==old.id}.forEach{put("schedule",it.id,it.copy(routineId=key))}
            remove("routine",old.id)
        }
        saveRoutine(key,input.copy(title=input.title.trim(),times=times))
    }
    fun saveRoutine(id: Long?,i: RoutineInput): WeeklyRoutine = transaction {
        val times=i.weeklyTimes()
        require(i.title.isNotBlank()&&i.title.length<=200&&times.isNotEmpty()){"이름과 요일을 확인하세요."}
        require(times.all{it.day in 0..6&&it.startMinute in 0..1439&&it.endMinute>it.startMinute&&it.endMinute-it.startMinute<=1440}){"요일별 시간은 시작 이후 24시간 이내로 지정하세요."}
        val first=LocalDate.parse(i.startsOn);val last=LocalDate.parse(i.endsOn)
        require(java.time.temporal.ChronoUnit.DAYS.between(first,last) in 0..730)
        val zone=ZoneId.of(i.zoneId);val key=id?:nextId()
        val r=WeeklyRoutine(key,i.title,times.fold(0){mask,t->mask or (1 shl t.day)},times.first().startMinute,times.first().endMinute,i.startsOn,i.endsOn,i.zoneId,i.location,i.memo,i.category,i.notificationEnabled,times)
        removeFuture(key)
        val retained=schedules().filter{it.routineId==key}.map{it.date}.toSet()
        var day=first
        while(day<=last) {
            times.filter{it.day==day.dayOfWeek.value-1&&day.toString() !in retained}.forEach {time->
                val start=day.atStartOfDay().plusMinutes(time.startMinute.toLong());val end=day.atStartOfDay().plusMinutes(time.endMinute.toLong())
                require(zone.rules.getValidOffsets(start).size==1&&zone.rules.getValidOffsets(end).size==1){"시간대 변경으로 모호한 시각입니다."}
                if(start.atZone(zone).toInstant()>Instant.now()) {
                    val event=saveSchedule(null,ScheduleInput(i.title,start.atZone(zone).toInstant().toString(),end.atZone(zone).toInstant().toString(),day.toString(),i.location,i.memo,i.category,EventStatus.UPCOMING,i.notificationEnabled)).copy(routineId=key)
                    put("schedule",event.id,event)
                }
            };day=day.plusDays(1)
        }
        put("routine",key,r);r
    }
    private fun removeFuture(id: Long) {schedules().filter{it.routineId==id&&it.startAt!=null&&Instant.parse(it.startAt)>Instant.now()&&it.status !in listOf(EventStatus.COMPLETED,EventStatus.CANCELED)&&get("review",it.id,Review::class.java)==null}.forEach{deleteSchedule(it.id)}}
    fun deleteRoutine(id: Long)=transaction {removeFuture(id);remove("routine",id)}
    companion object {
        @Volatile private var instance: LocalStore?=null
        fun get(context: Context): LocalStore=instance?:synchronized(this){instance?:LocalStore(context).also{instance=it}}
    }
}

