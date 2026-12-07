package com.harnessmobile.app.schedule

import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

@Serializable
data class ScheduledTask(
    val id: String,
    val title: String,
    val prompt: String,
    /** once | daily | weekdays | interval */
    val repeat: String = ONCE,
    /** Epoch millis, only for [ONCE]. */
    val at: Long = 0,
    /** Minutes after midnight (local time), for [DAILY] and [WEEKDAYS]. */
    val timeMinutes: Int = 0,
    val intervalMinutes: Int = 0,
    val enabled: Boolean = true,
    val createdAt: Long = 0,
    val lastRunAt: Long = 0,
) {
    companion object {
        const val ONCE = "once"
        const val DAILY = "daily"
        const val WEEKDAYS = "weekdays"
        const val INTERVAL = "interval"
        const val MIN_INTERVAL_MINUTES = 15
        val repeats = listOf(ONCE, DAILY, WEEKDAYS, INTERVAL)
    }
}

/** Pure scheduling rules, kept free of Android so they can be unit tested. */
object ScheduleRules {
    /** A one-off task missed because the phone was off still runs if it is at most this late. */
    const val GRACE_MS = 2 * 60 * 60 * 1000L

    /** When [task] should fire next, or null when it never will again (finished one-off, disabled, too late). */
    fun nextRun(task: ScheduledTask, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        if (!task.enabled) return null
        return when (task.repeat) {
            ScheduledTask.ONCE -> if (task.lastRunAt >= task.at || now - task.at > GRACE_MS) null else task.at
            ScheduledTask.DAILY -> nextClock(task.timeMinutes, now, zone, skipWeekend = false)
            ScheduledTask.WEEKDAYS -> nextClock(task.timeMinutes, now, zone, skipWeekend = true)
            ScheduledTask.INTERVAL -> {
                val every = task.intervalMinutes.coerceAtLeast(ScheduledTask.MIN_INTERVAL_MINUTES) * 60_000L
                val base = (if (task.lastRunAt > 0) task.lastRunAt else task.createdAt) + every
                maxOf(base, now + 1_000)
            }
            else -> null
        }
    }

    private fun nextClock(minutes: Int, now: Long, zone: ZoneId, skipWeekend: Boolean): Long {
        val time = LocalTime.of((minutes / 60).coerceIn(0, 23), (minutes % 60).coerceIn(0, 59))
        var day: LocalDate = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        // Eight days is enough to find a weekday even across a weekend.
        repeat(8) {
            val candidate: ZonedDateTime = ZonedDateTime.of(day, time, zone)
            val weekend = candidate.dayOfWeek == DayOfWeek.SATURDAY || candidate.dayOfWeek == DayOfWeek.SUNDAY
            if (candidate.toInstant().toEpochMilli() > now && !(skipWeekend && weekend)) return candidate.toInstant().toEpochMilli()
            day = day.plusDays(1)
        }
        return now + 24 * 60 * 60 * 1000L
    }

    /** Parses "07:30" (also "7h30" or "7:30"); null when it is not a valid time. */
    fun parseTime(text: String): Int? {
        val m = Regex("^\\s*(\\d{1,2})\\s*[:hH]\\s*(\\d{2})?\\s*$").find(text) ?: return null
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].ifEmpty { "0" }.toInt()
        return if (h in 0..23 && min in 0..59) h * 60 + min else null
    }

    /** First occurrence of [timeMinutes] on [date] (yyyy-MM-dd), or today/tomorrow when [date] is blank. */
    fun oneOffAt(date: String?, timeMinutes: Int, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val time = LocalTime.of(timeMinutes / 60, timeMinutes % 60)
        if (!date.isNullOrBlank()) {
            return ZonedDateTime.of(LocalDate.parse(date.trim()), time, zone).toInstant().toEpochMilli()
        }
        val today = ZonedDateTime.of(Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), time, zone)
        val at = if (today.toInstant().toEpochMilli() > now) today else today.plusDays(1)
        return at.toInstant().toEpochMilli()
    }

    fun describe(task: ScheduledTask, zone: ZoneId = ZoneId.systemDefault()): String {
        fun clock(m: Int) = "%02d:%02d".format(m / 60, m % 60)
        return when (task.repeat) {
            ScheduledTask.ONCE -> Instant.ofEpochMilli(task.at).atZone(zone).let { "uma vez, %02d/%02d/%d às %02d:%02d".format(it.dayOfMonth, it.monthValue, it.year, it.hour, it.minute) }
            ScheduledTask.DAILY -> "todo dia às ${clock(task.timeMinutes)}"
            ScheduledTask.WEEKDAYS -> "de segunda a sexta às ${clock(task.timeMinutes)}"
            ScheduledTask.INTERVAL -> "a cada ${task.intervalMinutes.coerceAtLeast(ScheduledTask.MIN_INTERVAL_MINUTES)} min"
            else -> task.repeat
        }
    }
}
