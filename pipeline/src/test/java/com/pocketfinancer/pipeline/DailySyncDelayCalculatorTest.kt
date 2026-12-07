package com.pocketfinancer.pipeline

import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test

class DailySyncDelayCalculatorTest {

    @Test
    fun `same day future time returns exact delay`() {
        val zone = ZoneId.of("Asia/Kolkata")
        val now = ZonedDateTime.of(2026, 6, 15, 18, 30, 0, 0, zone)

        val next = DailySyncDelayCalculator.nextTriggerTime(now, hour = 21, minute = 0)
        val delay = DailySyncDelayCalculator.calculateDelayMillis(now, hour = 21, minute = 0)

        assertEquals(ZonedDateTime.of(2026, 6, 15, 21, 0, 0, 0, zone), next)
        assertEquals(2 * 3_600_000L + 30 * 60_000L, delay)
    }

    @Test
    fun `seconds before target minute stays on same day`() {
        val zone = ZoneId.of("UTC")
        val now = ZonedDateTime.of(2026, 6, 15, 20, 59, 30, 0, zone)

        val delay = DailySyncDelayCalculator.calculateDelayMillis(now, hour = 21, minute = 0)

        assertEquals(30_000L, delay)
    }

    @Test
    fun `past time today rolls over to tomorrow`() {
        val zone = ZoneId.of("UTC")
        val now = ZonedDateTime.of(2026, 6, 15, 22, 15, 0, 0, zone)

        val next = DailySyncDelayCalculator.nextTriggerTime(now, hour = 21, minute = 0)
        val delay = DailySyncDelayCalculator.calculateDelayMillis(now, hour = 21, minute = 0)

        assertEquals(ZonedDateTime.of(2026, 6, 16, 21, 0, 0, 0, zone), next)
        assertEquals(22 * 3_600_000L + 45 * 60_000L, delay)
    }

    @Test
    fun `exact current minute rolls over to tomorrow`() {
        val zone = ZoneId.of("UTC")
        val exactMinuteStart = ZonedDateTime.of(2026, 6, 15, 21, 0, 0, 0, zone)
        val midCurrentMinute = ZonedDateTime.of(2026, 6, 15, 21, 0, 45, 0, zone)

        assertEquals(
            ZonedDateTime.of(2026, 6, 16, 21, 0, 0, 0, zone),
            DailySyncDelayCalculator.nextTriggerTime(exactMinuteStart, hour = 21, minute = 0)
        )
        assertEquals(
            24 * 3_600_000L,
            DailySyncDelayCalculator.calculateDelayMillis(exactMinuteStart, hour = 21, minute = 0)
        )
        assertEquals(
            ZonedDateTime.of(2026, 6, 16, 21, 0, 0, 0, zone),
            DailySyncDelayCalculator.nextTriggerTime(midCurrentMinute, hour = 21, minute = 0)
        )
        assertEquals(
            24 * 3_600_000L - 45_000L,
            DailySyncDelayCalculator.calculateDelayMillis(midCurrentMinute, hour = 21, minute = 0)
        )
    }

    @Test
    fun `spring forward DST transition computes 23 hour delay`() {
        val zone = ZoneId.of("America/New_York")
        // Clocks spring forward on 2026-03-08 at 02:00 EST -> 03:00 EDT.
        val now = ZonedDateTime.of(2026, 3, 7, 21, 0, 0, 0, zone)

        val next = DailySyncDelayCalculator.nextTriggerTime(now, hour = 21, minute = 0)
        val delay = DailySyncDelayCalculator.calculateDelayMillis(now, hour = 21, minute = 0)

        assertEquals(ZonedDateTime.of(2026, 3, 8, 21, 0, 0, 0, zone), next)
        assertEquals(23 * 3_600_000L, delay)
    }

    @Test
    fun `fall back DST transition computes 25 hour delay`() {
        val zone = ZoneId.of("America/New_York")
        // Clocks fall back on 2026-11-01 at 02:00 EDT -> 01:00 EST.
        val now = ZonedDateTime.of(2026, 10, 31, 21, 0, 0, 0, zone)

        val next = DailySyncDelayCalculator.nextTriggerTime(now, hour = 21, minute = 0)
        val delay = DailySyncDelayCalculator.calculateDelayMillis(now, hour = 21, minute = 0)

        assertEquals(ZonedDateTime.of(2026, 11, 1, 21, 0, 0, 0, zone), next)
        assertEquals(25 * 3_600_000L, delay)
    }

    @Test
    fun `spring forward nonexistent local time resolves cleanly without error`() {
        val zone = ZoneId.of("America/New_York")
        val now = ZonedDateTime.of(2026, 3, 8, 1, 0, 0, 0, zone)

        val next = DailySyncDelayCalculator.nextTriggerTime(now, hour = 2, minute = 30)
        val delay = DailySyncDelayCalculator.calculateDelayMillis(now, hour = 2, minute = 30)

        assertEquals(3, next.hour)
        assertEquals(30, next.minute)
        assertTrue(delay > 0L)
    }

    @Test
    fun `next day helper rolls to tomorrow when run slightly early within anti-double-fire guard`() {
        val zone = ZoneId.of("UTC")
        val earlyRun = ZonedDateTime.of(2026, 6, 15, 20, 59, 50, 0, zone)

        val delay = DailySyncDelayCalculator.calculateNextDayDelayMillis(
            now = earlyRun,
            schedule = DailySyncSchedule(hour = 21, minute = 0)
        )

        assertEquals(24 * 3_600_000L + 10_000L, delay)
    }

    @Test
    fun `after midnight Doze deferral schedules today instead of skipping a full day`() {
        val zone = ZoneId.of("Asia/Kolkata")
        val afterMidnightRun = ZonedDateTime.of(2026, 6, 16, 0, 5, 0, 0, zone)

        val next = DailySyncDelayCalculator.nextTriggerTimeAfterRun(
            now = afterMidnightRun,
            hour = 21,
            minute = 0
        )
        val delay = DailySyncDelayCalculator.calculateNextDayDelayMillis(
            now = afterMidnightRun,
            schedule = DailySyncSchedule(hour = 21, minute = 0)
        )

        assertEquals(ZonedDateTime.of(2026, 6, 16, 21, 0, 0, 0, zone), next)
        assertEquals(20 * 3_600_000L + 55 * 60_000L, delay)
    }

    @Test
    fun `morning Doze deferral for late-night schedule still schedules same day`() {
        val zone = ZoneId.of("UTC")
        val morningRun = ZonedDateTime.of(2026, 6, 16, 7, 0, 0, 0, zone)

        val next = DailySyncDelayCalculator.nextTriggerTimeAfterRun(
            now = morningRun,
            hour = 23,
            minute = 30
        )

        assertEquals(ZonedDateTime.of(2026, 6, 16, 23, 30, 0, 0, zone), next)
    }

    @Test
    fun `after run respects anti-double-fire guard boundary`() {
        val zone = ZoneId.of("UTC")
        val withinGuard = ZonedDateTime.of(2026, 6, 16, 20, 50, 0, 0, zone)
        val outsideGuard = ZonedDateTime.of(2026, 6, 16, 20, 44, 0, 0, zone)
        val afterTarget = ZonedDateTime.of(2026, 6, 16, 21, 5, 0, 0, zone)

        assertEquals(
            ZonedDateTime.of(2026, 6, 17, 21, 0, 0, 0, zone),
            DailySyncDelayCalculator.nextTriggerTimeAfterRun(withinGuard, hour = 21, minute = 0)
        )
        assertEquals(
            ZonedDateTime.of(2026, 6, 16, 21, 0, 0, 0, zone),
            DailySyncDelayCalculator.nextTriggerTimeAfterRun(outsideGuard, hour = 21, minute = 0)
        )
        assertEquals(
            ZonedDateTime.of(2026, 6, 17, 21, 0, 0, 0, zone),
            DailySyncDelayCalculator.nextTriggerTimeAfterRun(afterTarget, hour = 21, minute = 0)
        )
    }
}
