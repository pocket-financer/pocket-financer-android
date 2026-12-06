package com.pocketfinancer.pipeline

import java.time.Duration
import java.time.ZonedDateTime

/**
 * Pure, DST-safe calculator for scheduling the daily transaction sync prompt.
 */
object DailySyncDelayCalculator {

    /**
     * Returns the next local [ZonedDateTime] occurrence of ([hour], [minute])
     * strictly after [now].
     *
     * Rolls to tomorrow if today's occurrence has already passed or falls within
     * [now]'s current wall-clock minute. Uses `LocalDate.atTime(...).atZone(...)`
     * so spring-forward gaps and fall-back overlaps are resolved according to the
     * zone's DST rules.
     */
    fun nextTriggerTime(
        now: ZonedDateTime,
        hour: Int,
        minute: Int
    ): ZonedDateTime {
        require(hour in 0..23) { "Hour must be in 0..23, was $hour" }
        require(minute in 0..59) { "Minute must be in 0..59, was $minute" }

        val todayCandidate = now.toLocalDate().atTime(hour, minute).atZone(now.zone)
        val sameWallClockMinute = now.hour == hour && now.minute == minute
        return if (todayCandidate.isAfter(now) && !sameWallClockMinute) {
            todayCandidate
        } else {
            nextDayTriggerTime(now, hour, minute)
        }
    }

    fun nextTriggerTime(
        now: ZonedDateTime,
        schedule: DailySyncSchedule
    ): ZonedDateTime = nextTriggerTime(now, schedule.hour, schedule.minute)

    /**
     * Returns tomorrow's [ZonedDateTime] occurrence of ([hour], [minute]) in
     * [now]'s timezone. Used by the worker after executing a scheduled daily run.
     */
    fun nextDayTriggerTime(
        now: ZonedDateTime,
        hour: Int,
        minute: Int
    ): ZonedDateTime {
        require(hour in 0..23) { "Hour must be in 0..23, was $hour" }
        require(minute in 0..59) { "Minute must be in 0..59, was $minute" }
        return now.toLocalDate().plusDays(1).atTime(hour, minute).atZone(now.zone)
    }

    fun calculateDelayMillis(
        now: ZonedDateTime,
        hour: Int,
        minute: Int
    ): Long {
        val next = nextTriggerTime(now, hour, minute)
        return Duration.between(now, next).toMillis().coerceAtLeast(1L)
    }

    fun calculateDelayMillis(
        now: ZonedDateTime,
        schedule: DailySyncSchedule
    ): Long = calculateDelayMillis(now, schedule.hour, schedule.minute)

    fun calculateNextDayDelayMillis(
        now: ZonedDateTime,
        schedule: DailySyncSchedule
    ): Long {
        val next = nextDayTriggerTime(now, schedule.hour, schedule.minute)
        return Duration.between(now, next).toMillis().coerceAtLeast(1L)
    }
}
