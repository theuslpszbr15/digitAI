package com.harnessmobile.app.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.harnessmobile.app.HarnessApp

/** Wires [ScheduleRules] to AlarmManager: one alarm per task, always for the task's next run. */
object Scheduler {
    const val ACTION_RUN = "com.harnessmobile.app.SCHEDULE_RUN"
    private const val EXTRA_ID = "id"
    private const val BUSY_RETRY_MS = 5 * 60_000L

    private fun exactAllowed(alarms: AlarmManager) = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()

    fun canScheduleExact(context: Context): Boolean = exactAllowed(context.getSystemService(AlarmManager::class.java))

    fun openExactAlarmSettings(context: Context) {
        if (Build.VERSION.SDK_INT < 31) return
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /**
     * [catchUp] is for boot and clock changes, where a task that came due while the phone was off should still run.
     * At normal app start it is false: past-due alarms are already queued by the system and re-arming them would run the task twice.
     */
    fun rescheduleAll(context: Context, catchUp: Boolean = true) {
        val app = context.applicationContext as HarnessApp
        val now = System.currentTimeMillis()
        app.schedule.tasks.value.forEach { task ->
            val next = ScheduleRules.nextRun(task, now)
            if (catchUp || next == null || next > now + 1_000) arm(context, task, next)
        }
    }

    fun reschedule(context: Context, task: ScheduledTask) = arm(context, task, ScheduleRules.nextRun(task, System.currentTimeMillis()))

    fun cancel(context: Context, id: String) {
        context.getSystemService(AlarmManager::class.java).cancel(pending(context, id))
    }

    private fun pending(context: Context, id: String): PendingIntent =
        PendingIntent.getBroadcast(
            context, id.hashCode(),
            Intent(context, ScheduleReceiver::class.java).setAction(ACTION_RUN).putExtra(EXTRA_ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun arm(context: Context, task: ScheduledTask, at: Long?) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val pi = pending(context, task.id)
        if (at == null) { alarms.cancel(pi); return }
        // Without the exact-alarm permission Android may delay this by several minutes, which is fine for most tasks.
        if (exactAllowed(alarms)) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    /** Called when an alarm goes off. */
    fun fire(context: Context, id: String) {
        val app = context.applicationContext as HarnessApp
        val task = app.schedule.get(id) ?: return
        if (!task.enabled) return
        // A duplicate delivery (alarm re-armed during boot, retry racing the original) must not run the task twice.
        if (System.currentTimeMillis() - task.lastRunAt < 30_000) return
        if (task.repeat == ScheduledTask.ONCE && task.lastRunAt >= task.at) return
        if (app.session.running.value) {
            // The agent is busy with something the user asked for; try again shortly instead of interrupting it.
            val at = System.currentTimeMillis() + BUSY_RETRY_MS
            context.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending(context, id))
            return
        }
        val started = task.copy(lastRunAt = System.currentTimeMillis())
        app.schedule.put(started)
        reschedule(context, started)
        app.session.runScheduled(started.title, started.prompt)
    }
}

class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Scheduler.ACTION_RUN -> intent.getStringExtra("id")?.let { Scheduler.fire(context, it) }
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED, AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> {
                Scheduler.rescheduleAll(context)
                com.harnessmobile.app.routines.RoutineEngine.rescheduleAll(context)
                if (intent.action == Intent.ACTION_BOOT_COMPLETED) com.harnessmobile.app.hibernate.Hibernator.afterBoot(context)
            }
        }
    }
}
