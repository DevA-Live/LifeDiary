package com.lifediary.app

import java.time.Duration
import java.time.LocalDateTime

/** Move both endpoints together, including when the original default crossed midnight. */
fun endAfterStartChange(previousStart: LocalDateTime, previousEnd: LocalDateTime, newStart: LocalDateTime): LocalDateTime {
    val duration = Duration.between(previousStart, previousEnd)
    return newStart.plus(if (duration.isNegative || duration.isZero) Duration.ofHours(1) else duration)
}
