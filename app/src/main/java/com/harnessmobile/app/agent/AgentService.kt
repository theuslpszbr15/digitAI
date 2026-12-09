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
import android.os.Build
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
    private var voiceLoop: VoiceLoop? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannels(this)
        val notification = progressNotification("Iniciando…")
        val app = application as HarnessApp
        val voice = app.settings.settings.value.voiceMode &&
            checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        // The special-use type only exists from Android 14; earlier versions reject an undeclared type.
        // Continuous voice adds the microphone type, which Android needs to let the mic work while another app is in front.
        if (Build.VERSION.SDK_INT >= 34) {
            val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or (if (voice) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
            runCatching { startForeground(NOTIF_PROGRESS, notification, type) }
                .onFailure { startForeground(NOTIF_PROGRESS, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) }
        } else startForeground(NOTIF_PROGRESS, notification)
        if (voice) voiceLoop = VoiceLoop(this) { app.session.voiceCommand(it) }.also { it.start() }
        val session = (application as HarnessApp).session
        val nm = getSystemService(NotificationManager::class.java)
        scope.launch {
            combine(session.running, session.status, session.pendingApproval, session.question) { running, status, approval, question ->
                Quad(running, status, approval, question)
            }.collect { (running, status, approval, question) ->
                if (!running) {
                    nm.cancel(NOTIF_APPROVAL)
                    nm.cancel(NOTIF_QUESTION)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return@collect
                }
                nm.notify(NOTIF_PROGRESS, progressNotification(status))
                if (approval != null) nm.notify(NOTIF_APPROVAL, approvalNotification(approval)) else nm.cancel(NOTIF_APPROVAL)
                if (question != null) nm.notify(NOTIF_QUESTION, questionNotification(question)) else nm.cancel(NOTIF_QUESTION)
            }
        }
        // The title follows what the agent says it is doing; the bar, the step; paused/resumed swaps the button.
        scope.launch {
            combine(session.intent, session.paused, session.tokens) { _, _, _ -> }.collect {
                if (session.running.value) nm.notify(NOTIF_PROGRESS, progressNotification(session.status.value))
            }
        }
    }

    private data class Quad(val running: Boolean, val status: String, val approval: ApprovalRequest?, val question: QuestionRequest?)

    private fun questionNotification(q: QuestionRequest): Notification {
        val builder = Notification.Builder(this, CHANNEL_APPROVAL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("O Digit perguntou")
            .setContentText(q.question)
            .setStyle(Notification.BigTextStyle().bigText(q.question))
            .setOngoing(true)
            .setContentIntent(openAppIntent())
        q.options.take(3).forEachIndexed { i, option ->
            val intent = PendingIntent.getBroadcast(
                this, 10 + i,
                Intent(this, AgentActionReceiver::class.java).setAction(ACTION_ANSWER).putExtra(EXTRA_ID, q.id).putExtra(EXTRA_TEXT, option),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            builder.addAction(Notification.Action.Builder(null, option.take(24), intent).build())
        }
        return builder.build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_NOT_STICKY

    override fun onDestroy() {
        voiceLoop?.stop()
        voiceLoop = null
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

    private fun progressNotification(status: String): Notification {
        val session = (application as HarnessApp).session
        val max = (application as HarnessApp).settings.settings.value.maxSteps.coerceAtLeast(1)
        val step = session.currentStep.coerceIn(0, max)
        val paused = session.paused.value
        val tokens = session.tokens.value
        val builder = Notification.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(session.intent.value ?: "Agente trabalhando")
            .setContentText(status)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent())
            .addAction(Notification.Action.Builder(null, "Parar", actionIntent(ACTION_STOP, 1)).build())
            .addAction(Notification.Action.Builder(null, if (paused) "Continuar" else "Pausar", actionIntent(if (paused) ACTION_RESUME else ACTION_PAUSE, 4)).build())
        if (step > 0) builder.setProgress(max, step, false).setSubText("Passo $step de $max" + if (tokens > 0) " · ${tokenText(tokens)}" else "")
        else builder.setProgress(0, 0, true)
        return builder.build()
    }

    private fun tokenText(t: Int) = if (t >= 1_000_000) "%.1f mi tokens".format(t / 1_000_000.0) else "${(t + 500) / 1000} mil tokens"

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
        const val CHANNEL_MESSAGES = "agent_messages"
        const val NOTIF_PROGRESS = 1
        const val NOTIF_APPROVAL = 2
        const val NOTIF_QUESTION = 3
        const val ACTION_STOP = "com.harnessmobile.app.STOP"
        const val ACTION_ALLOW = "com.harnessmobile.app.ALLOW"
        const val ACTION_DENY = "com.harnessmobile.app.DENY"
        const val ACTION_ANSWER = "com.harnessmobile.app.ANSWER"
        const val ACTION_PAUSE = "com.harnessmobile.app.PAUSE"
        const val ACTION_RESUME = "com.harnessmobile.app.RESUME"
        const val EXTRA_ID = "id"
        const val EXTRA_TEXT = "text"
        private val messageIds = java.util.concurrent.atomic.AtomicInteger(100)

        fun createChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL_PROGRESS, "Progresso do agente", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CHANNEL_APPROVAL, "Aprovações e perguntas", NotificationManager.IMPORTANCE_HIGH))
            nm.createNotificationChannel(NotificationChannel(CHANNEL_MESSAGES, "Avisos do agente", NotificationManager.IMPORTANCE_DEFAULT))
        }

        /** Used by the notify tool. */
        fun postMessage(context: Context, title: String, text: String) {
            createChannels(context)
            val open = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val notification = Notification.Builder(context, CHANNEL_MESSAGES)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(open)
                .build()
            context.getSystemService(NotificationManager::class.java).notify(messageIds.incrementAndGet(), notification)
        }
    }
}

class AgentActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val session = (context.applicationContext as HarnessApp).session
        val id = intent.getLongExtra(AgentService.EXTRA_ID, 0)
        when (intent.action) {
            AgentService.ACTION_STOP -> session.stop()
            AgentService.ACTION_PAUSE -> session.pause(true)
            AgentService.ACTION_RESUME -> session.pause(false)
            AgentService.ACTION_ALLOW -> session.resolveApproval(id, true)
            AgentService.ACTION_DENY -> session.resolveApproval(id, false)
            AgentService.ACTION_ANSWER -> session.answerQuestion(id, intent.getStringExtra(AgentService.EXTRA_TEXT).orEmpty())
        }
    }
}
