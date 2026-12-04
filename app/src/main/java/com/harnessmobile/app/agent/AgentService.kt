package com.harnessmobile.app.agent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.harnessmobile.app.HarnessApp
import com.harnessmobile.app.R
import com.harnessmobile.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Keeps the process alive while the agent operates other apps, shows live progress and
 * lets the user approve/deny sensitive actions or stop the agent from the notification.
 */
class AgentService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannels(this)
        startForeground(NOTIF_PROGRESS, progressNotification("Iniciando…"), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        val session = (application as HarnessApp).session
        val nm = getSystemService(NotificationManager::class.java)
        scope.launch {
            combine(session.running, session.status, session.pendingApproval) { running, status, approval ->
                Triple(running, status, approval)
            }.collect { (running, status, approval) ->
                if (!running) {
                    nm.cancel(NOTIF_APPROVAL)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return@collect
                }
                nm.notify(NOTIF_PROGRESS, progressNotification(status))
                if (approval != null) nm.notify(NOTIF_APPROVAL, approvalNotification(approval)) else nm.cancel(NOTIF_APPROVAL)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_NOT_STICKY

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun openAppIntent() = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun actionIntent(action: String, requestCode: Int, approvalId: Long = 0) = PendingIntent.getBroadcast(
        this, requestCode,
        Intent(this, AgentActionReceiver::class.java).setAction(action).putExtra(EXTRA_ID, approvalId),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun progressNotification(status: String): Notification =
        Notification.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Agente trabalhando")
            .setContentText(status)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent())
            .addAction(Notification.Action.Builder(null, "Parar", actionIntent(ACTION_STOP, 1)).build())
            .build()

    private fun approvalNotification(request: ApprovalRequest): Notification =
        Notification.Builder(this, CHANNEL_APPROVAL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Permitir ${request.toolName}?")
            .setContentText(request.summary.lineSequence().firstOrNull().orEmpty())
            .setStyle(Notification.BigTextStyle().bigText(request.summary))
            .setCategory(Notification.CATEGORY_CALL)
            .setOngoing(true)
            .setContentIntent(openAppIntent())
            .addAction(Notification.Action.Builder(null, "Permitir", actionIntent(ACTION_ALLOW, 2, request.id)).build())
            .addAction(Notification.Action.Builder(null, "Negar", actionIntent(ACTION_DENY, 3, request.id)).build())
            .build()

    companion object {
        const val CHANNEL_PROGRESS = "agent_progress"
        const val CHANNEL_APPROVAL = "agent_approval"
        const val NOTIF_PROGRESS = 1
        const val NOTIF_APPROVAL = 2
        const val ACTION_STOP = "com.harnessmobile.app.STOP"
        const val ACTION_ALLOW = "com.harnessmobile.app.ALLOW"
        const val ACTION_DENY = "com.harnessmobile.app.DENY"
        const val EXTRA_ID = "id"

        fun createChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL_PROGRESS, "Progresso do agente", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CHANNEL_APPROVAL, "Aprovações", NotificationManager.IMPORTANCE_HIGH))
        }
    }
}

class AgentActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val session = (context.applicationContext as HarnessApp).session
        val id = intent.getLongExtra(AgentService.EXTRA_ID, 0)
        when (intent.action) {
            AgentService.ACTION_STOP -> session.stop()
            AgentService.ACTION_ALLOW -> session.resolveApproval(id, true)
            AgentService.ACTION_DENY -> session.resolveApproval(id, false)
        }
    }
}
