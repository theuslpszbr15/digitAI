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
import com.harnessmobile.app.agent.DigitActions

/** Home screen widget: ask, talk, "O que é isso?" and the three most used shortcuts, without opening the app first. */
class DigitWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refresh(context)

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_EXPLAIN -> DigitActions.explainScreen(context)
            ACTION_SHORTCUT -> intent.getStringExtra(EXTRA_NAME)?.let { DigitActions.runShortcut(context, it) }
        }
    }

    companion object {
        private const val ACTION_EXPLAIN = "ai.digit.widget.EXPLAIN"
        private const val ACTION_SHORTCUT = "ai.digit.widget.SHORTCUT"
        private const val EXTRA_NAME = "name"
        private val SLOTS = intArrayOf(R.id.w_sc1, R.id.w_sc2, R.id.w_sc3)

        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, DigitWidget::class.java))
            if (ids.isEmpty()) return
            val views = RemoteViews(context.packageName, R.layout.widget_digit)
            fun open(code: Int, extra: String) = PendingIntent.getActivity(
                context, code, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(extra, true),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            fun broadcast(code: Int, action: String, name: String? = null) = PendingIntent.getBroadcast(
                context, code, Intent(context, DigitWidget::class.java).setAction(action).apply { name?.let { putExtra(EXTRA_NAME, it) } },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            views.setOnClickPendingIntent(R.id.w_ask, open(10, MainActivity.EXTRA_QUICK))
            views.setOnClickPendingIntent(R.id.w_voice, open(11, MainActivity.EXTRA_VOICE))
            views.setOnClickPendingIntent(R.id.w_explain, broadcast(12, ACTION_EXPLAIN))
            val shortcuts = (context.applicationContext as HarnessApp).shortcuts.all.value
                .sortedWith(compareByDescending<com.harnessmobile.app.agent.Shortcut> { it.uses }.thenByDescending { it.lastUsed }).take(SLOTS.size)
            SLOTS.forEachIndexed { i, id ->
                val s = shortcuts.getOrNull(i)
                views.setViewVisibility(id, if (s == null) View.GONE else View.VISIBLE)
                if (s != null) { views.setTextViewText(id, s.name); views.setOnClickPendingIntent(id, broadcast(20 + i, ACTION_SHORTCUT, s.name)) }
            }
            views.setViewVisibility(R.id.w_empty, if (shortcuts.isEmpty()) View.VISIBLE else View.GONE)
            manager.updateAppWidget(ids, views)
        }
    }
}
