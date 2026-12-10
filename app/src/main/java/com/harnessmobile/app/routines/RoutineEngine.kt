package com.harnessmobile.app.routines

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import com.harnessmobile.app.HarnessApp
import com.harnessmobile.app.agent.AgentService

/** Fires routines: alarms for "time", and calls from the trigger and notification watchers for the rest. */
object RoutineEngine {
    private const val ACTION = "com.harnessmobile.app.ROUTINE_RUN"
    private val last = mutableMapOf<String, Long>()

    private fun pending(context: Context, id: String) = PendingIntent.getBroadcast(
        context, ("routine:$id").hashCode(), Intent(context, RoutineReceiver::class.java).setAction(ACTION).putExtra("id", id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Arms the next alarm of every active "time" routine and cancels the rest. Called after every change and at boot. */
    fun rescheduleAll(context: Context) {
        val app = context.applicationContext as HarnessApp
        val alarms = context.getSystemService(AlarmManager::class.java)
        app.settings.settings.value.routines.forEach { r ->
            val pi = pending(context, r.id)
            val at = if (r.enabled) RoutineRules.nextTime(r.trigger, System.currentTimeMillis()) else null
            if (at == null) alarms.cancel(pi)
            else if (com.harnessmobile.app.schedule.Scheduler.canScheduleExact(context)) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    fun cancel(context: Context, id: String) = context.getSystemService(AlarmManager::class.java).cancel(pending(context, id))

    /** Events from [com.harnessmobile.app.device.TriggerWatcher]: "charging", "headset", "wifi". */
    fun onEvent(context: Context, event: String) {
        val app = context.applicationContext as HarnessApp
        app.settings.settings.value.routines.filter { it.enabled && it.trigger.kind == event }.forEach { r ->
            if (event == "wifi" && r.trigger.ssid.isNotBlank() && !onSsid(context, r.trigger.ssid)) return@forEach
            run(context, r, RoutineRules.describeTrigger(r.trigger))
        }
    }

    fun onNotification(context: Context, pkg: String, label: String, content: String) {
        val app = context.applicationContext as HarnessApp
        app.settings.settings.value.routines.filter { it.enabled && RoutineRules.matchesNotification(it.trigger, pkg, label, content) }
            .forEach { run(context, it, "Notificação de $label") }
    }

    /**
     * The network name needs location access on Android; without it (or with location off) the name reads as
     * "<unknown ssid>" and a routine tied to a name does not fire rather than firing on the wrong network.
     */
    @Suppress("DEPRECATION")
    fun onSsid(context: Context, ssid: String): Boolean = runCatching {
        val current = context.applicationContext.getSystemService(WifiManager::class.java).connectionInfo?.ssid?.trim('"').orEmpty()
        current.equals(ssid.trim(), ignoreCase = true)
    }.getOrDefault(false)

    fun run(context: Context, r: Routine, why: String) {
        val app = context.applicationContext as HarnessApp
        val now = System.currentTimeMillis()
        if (now - (last[r.id] ?: 0) < 60_000) return
        if (app.session.running.value) {
            AgentService.postMessage(context, "Rotina ${r.name} não rodou", "O Digit estava fazendo outra tarefa ($why).")
            return
        }
        last[r.id] = now
        app.settings.update { s -> s.copy(routines = s.routines.map { if (it.id == r.id) it.copy(lastRunAt = now) else it }) }
        app.session.runRoutine(r, why)
    }

    fun fire(context: Context, id: String) {
        val app = context.applicationContext as HarnessApp
        val r = app.settings.settings.value.routines.firstOrNull { it.id == id } ?: return
        rescheduleAll(context)
        if (r.enabled) run(context, r, RoutineRules.describeTrigger(r.trigger))
    }

    const val ACTION_RUN = ACTION
}

class RoutineReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == RoutineEngine.ACTION_RUN) intent.getStringExtra("id")?.let { RoutineEngine.fire(context, it) }
    }
}
