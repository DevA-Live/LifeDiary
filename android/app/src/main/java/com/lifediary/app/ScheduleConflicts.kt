package com.lifediary.app

import java.time.Instant

/** Adjacent intervals do not overlap. Untimed or open-ended events cannot establish a definite conflict. */
fun scheduleConflicts(input: ScheduleInput,events: List<Schedule>,editingId: Long?=null): List<Schedule> {
    if(input.startAt==null||input.endAt==null||input.status==EventStatus.CANCELED)return emptyList()
    val start=Instant.parse(input.startAt);val end=Instant.parse(input.endAt)
    return events.filter{it.id!=editingId&&it.status!=EventStatus.CANCELED&&it.startAt!=null&&it.endAt!=null&&
        start<Instant.parse(it.endAt)&&end>Instant.parse(it.startAt)}.sortedBy{it.startAt}
}
