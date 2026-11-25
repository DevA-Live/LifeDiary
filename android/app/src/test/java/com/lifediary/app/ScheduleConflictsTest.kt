package com.lifediary.app
import org.junit.Assert.*
import org.junit.Test

class ScheduleConflictsTest {
    private val event=Schedule(1,"숨긴 시간표","2026-11-23T23:00:00Z","2026-11-24T01:00:00Z","2026-11-23","","",routineId=9)
    @Test fun overlapAcrossMidnightIncludesHiddenRoutineButNotAdjacentOrSelf() {
        val input=ScheduleInput("약속","2026-11-24T00:30:00Z","2026-11-24T02:00:00Z","2026-11-24")
        assertEquals(listOf(event),scheduleConflicts(input,listOf(event)))
        assertTrue(scheduleConflicts(input.copy(startAt=event.endAt),listOf(event)).isEmpty())
        assertTrue(scheduleConflicts(input,listOf(event),event.id).isEmpty())
        assertTrue(scheduleConflicts(input,listOf(event.copy(status=EventStatus.CANCELED))).isEmpty())
    }
    @Test fun unknownTimesDoNotClaimDefiniteOverlap() {
        assertTrue(scheduleConflicts(ScheduleInput("미정",null,null,"2026-11-23"),listOf(event)).isEmpty())
    }
}
