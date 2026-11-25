package com.lifediary.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.time.*

class WeeklyTimesTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    @Test fun mergingLegacyNamePreservesReviewedOccurrence() {
        val db=LocalStore.get(ui.activity);val start=LocalDate.now().plusWeeks(1)
        val a=db.saveRoutine(null,RoutineInput(title="통합 검증",startsOn=start.toString(),endsOn=start.plusWeeks(1).toString(),times=listOf(RoutineTime(1,900,975))))
        val b=db.saveRoutine(null,a.input().copy(times=listOf(RoutineTime(3,990,1035))))
        val retained=db.schedules().first{it.routineId==b.id}
        db.put("review",retained.id,Review(retained.id,retained.id,Mood.POSITIVE,"보존할 후기"))
        try {
            db.saveRoutineGroup(a.id,a.input().copy(times=a.input().weeklyTimes()+b.input().weeklyTimes()))
            assertEquals(1,db.routines().count{it.title=="통합 검증"})
            assertEquals(a.id,db.get("schedule",retained.id,Schedule::class.java)?.routineId)
            assertEquals("보존할 후기",db.get("review",retained.id,Review::class.java)?.quickMemo)
        }finally{db.deleteSchedule(retained.id);db.deleteRoutine(a.id);db.deleteRoutine(b.id)}
    }
    @Test fun hiddenRoutineConflictRequiresConfirmationBeforeSaving() {
        ui.waitUntil(15000){ui.onAllNodesWithTag("addEvent").fetchSemanticsNodes().isNotEmpty()}
        val db=LocalStore.get(ui.activity);val now=Instant.now()
        val existing=db.saveSchedule(null,ScheduleInput("숨긴 고정 수업",now.minusSeconds(600).toString(),now.plusSeconds(7200).toString(),LocalDate.now().toString())).copy(routineId=123)
        db.put("schedule",existing.id,existing)
        try {
            ui.onNodeWithText("새로고침").performClick();ui.onNodeWithTag("addEvent").performClick()
            ui.onNodeWithTag("titleInput").performTextInput("겹치는 약속")
            ui.onNodeWithTag("saveEvent").performClick()
            ui.onNodeWithText("겹치는 일정이 있어요").assertExists()
            assertFalse(db.schedules().any{it.title=="겹치는 약속"})
            ui.onNodeWithText("돌아가서 수정").performClick()
            ui.onNodeWithTag("titleInput").assertTextContains("겹치는 약속")
            ui.onNodeWithTag("saveEvent").performClick();ui.onNodeWithTag("saveDespiteConflict").performClick()
            ui.waitUntil(10000){db.schedules().any{it.title=="겹치는 약속"}}
        }finally{db.deleteSchedule(existing.id);db.schedules().filter{it.title=="겹치는 약속"}.forEach{db.deleteSchedule(it.id)}}
    }
    @Test fun calendarVisibilityPersistsWithoutDeletingRoutineEvents() {
        ui.waitUntil(15000){ui.onAllNodesWithTag("showTimetable").fetchSemanticsNodes().isNotEmpty()}
        val db=LocalStore.get(ui.activity)
        val regular=db.saveSchedule(null,ScheduleInput("일반 약속",null,null,LocalDate.now().toString()))
        val repeated=db.saveSchedule(null,ScheduleInput("고정 수업",null,null,LocalDate.now().toString())).copy(routineId=9999)
        db.put("schedule",repeated.id,repeated)
        try {
            ui.onNodeWithText("새로고침").performClick();ui.onNodeWithTag("mode-DAY").performClick()
            ui.onNodeWithTag("showTimetable").assertIsOff()
            ui.onNodeWithTag("event-${repeated.id}").assertDoesNotExist()
            ui.onNodeWithTag("calendarList").performScrollToNode(hasTestTag("event-${regular.id}"))
            ui.onNodeWithTag("showTimetable").performClick()
            ui.onNodeWithTag("calendarList").performScrollToNode(hasTestTag("event-${repeated.id}"))
            ui.activityRule.scenario.recreate()
            ui.onNodeWithTag("showTimetable").assertIsOn()
            assertTrue(ui.activity.getSharedPreferences("calendar_display",0).getBoolean("show_timetable",false))
            ui.onNodeWithTag("showTimetable").performClick()
            ui.onNodeWithTag("event-${repeated.id}").assertDoesNotExist()
            assertEquals(repeated,db.get("schedule",repeated.id,Schedule::class.java))
        }finally{db.deleteSchedule(regular.id);db.deleteSchedule(repeated.id);ui.activity.getSharedPreferences("calendar_display",0).edit().clear().commit()}
    }
    @Test fun differentWeekdayTimesPersistAndOldRecordsStillWork() {
        val db=LocalStore.get(ui.activity)
        val start=LocalDate.now().plusWeeks(1).with(java.time.DayOfWeek.MONDAY)
        val input=RoutineInput(title="데구설",startsOn=start.toString(),endsOn=start.plusDays(6).toString(),times=listOf(RoutineTime(1,900,975),RoutineTime(3,990,1035)))
        val rule=db.saveRoutine(null,input)
        try {
            val events=db.schedules().filter{it.routineId==rule.id}.sortedBy{it.startAt}
            assertEquals(2,events.size)
            assertEquals(listOf(LocalTime.of(15,0),LocalTime.of(16,30)),events.map{Instant.parse(it.startAt).atZone(ZoneId.systemDefault()).toLocalTime()})
            assertEquals(listOf(75L,45L),events.map{Duration.between(Instant.parse(it.startAt),Instant.parse(it.endAt)).toMinutes()})
            assertEquals(input.times,db.routines().single{it.id==rule.id}.input().weeklyTimes())
            db.saveRoutine(rule.id,input.copy(times=listOf(RoutineTime(1,900,975),RoutineTime(3,1380,1500))))
            val updated=db.schedules().filter{it.routineId==rule.id}
            assertEquals(2,updated.size)
            assertTrue(updated.any{it.occursOn(start.plusDays(4))})
            val json=Gson().toJsonTree(rule).asJsonObject.apply{remove("times")}
            val legacy=Gson().fromJson(json,WeeklyRoutine::class.java)
            assertEquals(listOf(1,3),legacy.input().weeklyTimes().map{it.day})
            try {db.saveRoutine(rule.id,input.copy(times=listOf(RoutineTime(1,900,800))));fail("invalid interval saved")}catch(_:IllegalArgumentException){}
            assertEquals(updated,db.schedules().filter{it.routineId==rule.id})
        }finally{db.deleteRoutine(rule.id)}
    }
    @Test fun editorKeepsOneRoutineAndCategoryDotsOnlyForMixedCategories() {
        ui.waitUntil(15000){ui.onAllNodesWithTag("openTimetable").fetchSemanticsNodes().isNotEmpty()}
        val db=LocalStore.get(ui.activity)
        val day=LocalDate.now().plusWeeks(1)
        val rule=db.saveRoutine(null,RoutineInput(title="데구설",category=Category.SCHOOL,startsOn=day.toString(),endsOn=day.plusWeeks(2).toString(),times=listOf(RoutineTime(1,900,975))))
        val legacySecond=db.saveRoutine(null,rule.input().copy(times=listOf(RoutineTime(3,990,1035))))
        var other:WeeklyRoutine?=null
        try {
            ui.onNodeWithTag("openTimetable").performClick()
            ui.onNodeWithText("데구설 · 관리").performClick();ui.onNodeWithText("수정").performClick()
            ui.onNodeWithText("시작 15:00").assertExists();ui.onNodeWithText("종료 16:15").assertExists()
            ui.onNodeWithText("시작 16:30").assertExists();ui.onNodeWithText("종료 17:15").assertExists()
            ui.onNodeWithTag("saveRoutine").performClick();ui.onNodeWithTag("confirmRoutineSave").performClick()
            ui.waitUntil(15000){ui.onAllNodesWithTag("addRoutine").fetchSemanticsNodes().isNotEmpty()}
            assertEquals(1,db.routines().count{it.title=="데구설"})
            ui.onNodeWithTag("routineCategory-${rule.id}-1",useUnmergedTree=true).assertDoesNotExist()
            other=db.saveRoutine(null,RoutineInput(title="알바",category=Category.WORK,startsOn=day.toString(),endsOn=day.plusWeeks(2).toString()))
            ui.onNodeWithText("새로고침").performClick();ui.waitForIdle()
            ui.onNodeWithTag("routineCategory-${rule.id}-1",useUnmergedTree=true).assertExists()
            ui.onNodeWithTag("routineCategory-${rule.id}-3",useUnmergedTree=true).assertExists()
        }finally{db.deleteRoutine(rule.id);db.deleteRoutine(legacySecond.id);other?.let{db.deleteRoutine(it.id)}}
    }
}

