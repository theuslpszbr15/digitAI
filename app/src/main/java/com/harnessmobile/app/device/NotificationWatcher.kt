package com.harnessmobile.app.device

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.harnessmobile.app.HarnessApp

/**
 * Automação por notificação: when an app the user chose posts a notification, the agent either writes a short summary
 * (posted as a Digit notification) or runs the routine the user wrote for that app, unattended (anything that would
 * ask for approval is refused). Every case is recorded in the run history. Needs Android's "Acesso a notificações".
 */
class NotificationWatcher : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val n = sbn ?: return
        if (n.packageName == packageName || n.isOngoing || (n.notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        val extras = n.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return
        val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(n.packageName, 0)).toString() }.getOrDefault(n.packageName)
        runCatching { com.harnessmobile.app.routines.RoutineEngine.onNotification(this, n.packageName, label, "$title\n$text") }
        runCatching { com.harnessmobile.app.car.CarMode.onNotification(this, n, label, title, text) }
        (application as? HarnessApp)?.session?.onNotification(n.packageName, label, title, text)
    }

    companion object {
        fun isEnabled(context: android.content.Context): Boolean =
            androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
    }
}
