package com.harnessmobile.app.schedule

import com.harnessmobile.app.schedule.ScheduledTask.Companion.DAILY
import com.harnessmobile.app.schedule.ScheduledTask.Companion.INTERVAL
import com.harnessmobile.app.schedule.ScheduledTask.Companion.ONCE
import com.harnessmobile.app.schedule.ScheduledTask.Companion.WEEKDAYS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class ScheduleRulesTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int) = ZonedDateTime.of(y, mo, d, h, mi, 0, 0, zone).toInstant().toEpochMilli()
    private fun task(repeat: String, block: ScheduledTask.() -> ScheduledTask = { this }) =
        ScheduledTask("1", "t", "p", repeat = repeat, createdAt = at(2026, 12, 7, 8, 0)).block()

    // 2026-12-07 is a Monday.
    @Test
    fun `daily picks today when the time is still ahead and tomorrow otherwise`() {
        val t = task(DAILY) { copy(timeMinutes = 9 * 60 + 30) }
        assertEquals(at(2026, 12, 7, 9, 30), ScheduleRules.nextRun(t, at(2026, 12, 7, 9, 0), zone))
        assertEquals(at(2026, 12, 8, 9, 30), ScheduleRules.nextRun(t, at(2026, 12, 7, 9, 30), zone))
    }

    @Test
    fun `weekdays skip the weekend`() {
        val t = task(WEEKDAYS) { copy(timeMinutes = 7 * 60) }
        // Friday after 07:00 -> Monday.
        assertEquals(at(2026, 12, 14, 7, 0), ScheduleRules.nextRun(t, at(2026, 12, 11, 8, 0), zone))
    }

    @Test
    fun `a one-off runs once and a late one is dropped`() {
        val when_ = at(2026, 12, 7, 12, 0)
        val t = task(ONCE) { copy(at = when_) }
        assertEquals(when_, ScheduleRules.nextRun(t, at(2026, 12, 7, 10, 0), zone))
        // Phone was off for a while: still runs shortly after boot.
        assertEquals(when_, ScheduleRules.nextRun(t, when_ + 30 * 60_000, zone))
        assertNull(ScheduleRules.nextRun(t, when_ + 3 * 3_600_000L, zone))
        assertNull(ScheduleRules.nextRun(t.copy(lastRunAt = when_), when_ + 1_000, zone))
    }

    @Test
    fun `interval counts from the last run and never goes below the minimum`() {
        val t = task(INTERVAL) { copy(intervalMinutes = 1, lastRunAt = at(2026, 12, 7, 9, 0)) }
        assertEquals(at(2026, 12, 7, 9, 15), ScheduleRules.nextRun(t, at(2026, 12, 7, 9, 1), zone))
    }

    @Test
    fun `disabled tasks never fire`() {
        assertNull(ScheduleRules.nextRun(task(DAILY) { copy(enabled = false) }, 0, zone))
    }

    @Test
    fun `parses clock times and builds one-off timestamps`() {
        assertEquals(7 * 60 + 30, ScheduleRules.parseTime("07:30"))
        assertEquals(7 * 60 + 30, ScheduleRules.parseTime("7h30"))
        assertEquals(18 * 60, ScheduleRules.parseTime("18h"))
        assertNull(ScheduleRules.parseTime("25:00"))
        assertNull(ScheduleRules.parseTime("amanhã"))
        val now = at(2026, 12, 7, 10, 0)
        assertEquals(at(2026, 12, 8, 9, 0), ScheduleRules.oneOffAt(null, 9 * 60, now, zone))
        assertEquals(at(2026, 12, 7, 18, 0), ScheduleRules.oneOffAt(null, 18 * 60, now, zone))
        assertEquals(at(2026, 12, 25, 8, 0), ScheduleRules.oneOffAt("2026-12-25", 8 * 60, now, zone))
        assertTrue(ScheduleRules.describe(task(DAILY) { copy(timeMinutes = 90) }, zone).contains("01:30"))
    }
}
