package com.pocketfinancer.pipeline

import java.time.Duration
import java.time.ZonedDateTime

/**
 * Pure, DST-safe calculator for scheduling the daily transaction sync prompt.
 */
object DailySyncDelayCalculator {

    /**
     * Minimum gap required before scheduling today's occurrence after a worker
     * run finishes. Prevents double-firing when WorkManager runs slightly early
     * while allowing a Doze-deferred run that fired after midnight (e.g. 00:05
     * or 07:00 on Day 2) to still schedule Day 2's evening target instead of
     * skipping a full day.
     */
    val DEFAULT_MIN_GAP_AFTER_RUN: Duration = Duration.ofMinutes(15)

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
     * Returns the next [ZonedDateTime] occurrence of ([hour], [minute]) after a
     * daily worker run completes at [now].
     *
     * If today's target time is still strictly further ahead than [minGap]
     * (for example, when a previous day's job was Doze-deferred past midnight
     * and ran on Day 2 morning), returns today's target so Day 2 is not skipped.
     * Otherwise rolls over to tomorrow's target time.
     */
    fun nextTriggerTimeAfterRun(
        now: ZonedDateTime,
        hour: Int,
        minute: Int,
        minGap: Duration = DEFAULT_MIN_GAP_AFTER_RUN
    ): ZonedDateTime {
        require(hour in 0..23) { "Hour must be in 0..23, was $hour" }
        require(minute in 0..59) { "Minute must be in 0..59, was $minute" }
        require(!minGap.isNegative) { "minGap must not be negative" }

        val todayCandidate = now.toLocalDate().atTime(hour, minute).atZone(now.zone)
        return if (todayCandidate.isAfter(now.plus(minGap))) {
            todayCandidate
        } else {
            nextDayTriggerTime(now, hour, minute)
        }
    }

    /**
     * Returns tomorrow's [ZonedDateTime] occurrence of ([hour], [minute]) in
     * [now]'s timezone.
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
        schedule: DailySyncSchedule,
        minGap: Duration = DEFAULT_MIN_GAP_AFTER_RUN
    ): Long {
        val next = nextTriggerTimeAfterRun(now, schedule.hour, schedule.minute, minGap)
        return Duration.between(now, next).toMillis().coerceAtLeast(1L)
    }
}
