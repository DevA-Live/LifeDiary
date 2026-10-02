package com.lifediary.app
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.Assert.*
import kotlinx.coroutines.runBlocking
import java.time.*

@RunWith(AndroidJUnit4::class)
class OfflineStoreTest {
    @Test fun offlineRecordsAndOvernightRoutineSurviveDatabaseReopen()=runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val db=LocalStore.get(context);val journal=DeviceJournal(context)
        val day=LocalDate.now().plusDays(1)
        val r=db.saveRoutine(null,RoutineInput("야간 근무",1 shl(day.dayOfWeek.value-1),1320,1560,day.toString(),day.plusWeeks(1).toString(),ZoneId.systemDefault().id))
        try {
            val occurrences=db.schedules().filter{it.routineId==r.id};assertEquals(2,occurrences.size)
            val event=occurrences.first();assertEquals(Duration.ofHours(4),Duration.between(Instant.parse(event.startAt),Instant.parse(event.endAt)))
            assertTrue(event.occursOn(event.startDate().plusDays(1)))
            journal.saveReview(event.id,ReviewInput(Mood.POSITIVE,"후기 원문"))
            journal.saveDiary(day.toString(),DiaryInput("일기","오프라인 본문",null,false))
            MemoReminders.save(context,event.id,Instant.now().plusSeconds(3600))
            db.close()
            assertEquals("후기 원문",journal.review(event.id).review?.quickMemo)
            assertEquals("오프라인 본문",journal.diaries().first{it.date==day.toString()}.content)
            journal.saveReview(event.id,ReviewInput(Mood.NEUTRAL,"수정 후기"))
            assertEquals("수정 후기",journal.review(event.id).review?.quickMemo)
            db.saveRoutine(r.id,r.input().copy(title="변경 근무"))
            assertEquals(event,db.get("schedule",event.id,Schedule::class.java)) // Reviewed occurrence preserved.
            db.deleteRoutine(r.id)
            assertEquals(1,db.schedules().count{it.routineId==r.id})
        } finally {
            db.schedules().filter{it.routineId==r.id}.forEach{MemoReminders.cancel(context,it.id);db.deleteSchedule(it.id)}
            db.remove("routine",r.id);journal.deleteDiary(day.toString())
        }
    }
}
