package com.harnessmobile.app.ui

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.harnessmobile.app.HarnessApp
import com.harnessmobile.app.R
import com.harnessmobile.app.agent.AgentService
import com.harnessmobile.app.routines.RoutineEngine
import com.harnessmobile.app.routines.RoutineRules

/** Home screen widget with the routines: one tap runs one, with the same rules as Rodar agora (high-risk steps still ask). */
class RoutinesWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refresh(context)

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action != ACTION_RUN) return
        val app = context.applicationContext as HarnessApp
        val r = app.settings.settings.value.routines.firstOrNull { it.id == intent.getStringExtra(EXTRA_ID) } ?: return
        when {
            RoutineRules.problems(r).isNotEmpty() -> AgentService.postMessage(context, "Rotina ${r.name}", "Falta ajustar a rotina em Configurações › Rotinas")
            app.session.running.value -> AgentService.postMessage(context, "Rotina ${r.name} não rodou", "O Digit está fazendo outra tarefa")
            else -> RoutineEngine.run(context, r, "widget")
        }
    }

    companion object {
        private const val ACTION_RUN = "ai.digit.widget.ROUTINE"
        private const val EXTRA_ID = "id"
        private val SLOTS = intArrayOf(R.id.wr_1, R.id.wr_2, R.id.wr_3, R.id.wr_4)

        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, RoutinesWidget::class.java))
            if (ids.isEmpty()) return
            val views = RemoteViews(context.packageName, R.layout.widget_routines)
            // Active routines first, then the paused ones that are ready to run.
            val routines = (context.applicationContext as HarnessApp).settings.settings.value.routines
                .filter { RoutineRules.problems(it).isEmpty() }
                .sortedWith(compareByDescending<com.harnessmobile.app.routines.Routine> { it.enabled }.thenByDescending { it.lastRunAt })
                .take(SLOTS.size)
            SLOTS.forEachIndexed { i, slot ->
                val r = routines.getOrNull(i)
                views.setViewVisibility(slot, if (r == null) View.GONE else View.VISIBLE)
                if (r != null) {
                    views.setTextViewText(slot, r.name + if (r.enabled) "" else " · pausada")
                    views.setOnClickPendingIntent(slot, PendingIntent.getBroadcast(
                        context, 300 + i, Intent(context, RoutinesWidget::class.java).setAction(ACTION_RUN).putExtra(EXTRA_ID, r.id),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ))
                }
            }
            views.setViewVisibility(R.id.wr_empty, if (routines.isEmpty()) View.VISIBLE else View.GONE)
            manager.updateAppWidget(ids, views)
        }
    }
}
