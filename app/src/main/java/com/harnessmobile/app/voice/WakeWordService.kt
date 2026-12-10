package com.harnessmobile.app.voice

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.harnessmobile.app.HarnessApp
import com.harnessmobile.app.R
import com.harnessmobile.app.agent.AgentService
import com.harnessmobile.app.device.HarnessAccessibilityService

/**
 * "Ok Digit". Listens with Android's on-device recognizer only (no audio leaves the phone to spot the phrase); on
 * phones without one the feature stays off. After the phrase it listens for the request and shows it on screen with
 * Fazer / Cancelar: nothing runs before the user confirms. Paused while the agent works.
 */
class WakeWordService : Service() {
    private enum class Phase { WAKE, REQUEST, CONFIRM }

    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var phase = Phase.WAKE
    private var failures = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        if (!available(this)) { status = "Este celular não tem reconhecimento de voz offline, ou falta a permissão de microfone"; stopSelf(); return START_NOT_STICKY }
        if (!running) status = "Iniciando o reconhecimento de voz"
        AgentService.createChannels(this)
        val n = notification()
        try {
            if (Build.VERSION.SDK_INT >= 30) startForeground(NOTIF, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(NOTIF, n)
        } catch (e: Exception) {
            // Android refuses a microphone service started from the background: it starts again when Digit is opened.
            status = "O Android não deixou ligar o microfone em segundo plano. Abra o Digit para religar"
            stopSelf(); return START_NOT_STICKY
        }
        running = true
        if (recognizer == null) main.post { listen(Phase.WAKE) }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        main.removeCallbacksAndMessages(null)
        recognizer?.destroy(); recognizer = null
        HarnessAccessibilityService.instance?.hideWakeCard()
        super.onDestroy()
    }

    private fun listen(next: Phase) {
        if (Build.VERSION.SDK_INT < 31) return
        phase = next
        val app = application as HarnessApp
        // The agent's own voice control (and the run itself) has the microphone while a task is going.
        if (phase == Phase.WAKE && (app.session.running.value || com.harnessmobile.app.car.CarMode.active.value)) { main.postDelayed({ listen(Phase.WAKE) }, 3_000); return }
        val r = recognizer ?: SpeechRecognizer.createOnDeviceSpeechRecognizer(this).also { recognizer = it }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onPartialResults(partial: Bundle?) {
                if (phase != Phase.WAKE) return
                val text = partial?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (WakeWord.heard(text)) woke()
            }

            override fun onResults(results: Bundle?) {
                failures = 0
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                when (phase) {
                    Phase.WAKE -> if (WakeWord.heard(text)) {
                        val rest = WakeWord.requestAfter(text)
                        if (rest.length >= 3) confirm(rest) else { woke(); return }
                    } else main.post { listen(Phase.WAKE) }
                    Phase.REQUEST -> if (text.isNotBlank()) confirm(text) else { HarnessAccessibilityService.instance?.hideWakeCard(); main.post { listen(Phase.WAKE) } }
                    Phase.CONFIRM -> Unit
                }
            }

            override fun onError(error: Int) {
                if (phase == Phase.REQUEST) HarnessAccessibilityService.instance?.hideWakeCard()
                if (phase == Phase.CONFIRM) return
                if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    setStatus("Sem permissão de microfone. Abra o Digit e permita o microfone")
                    stopSelf(); return
                }
                if (error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED || error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE) {
                    // The offline Portuguese voice is missing: ask the system to download it and try again in a minute.
                    if (Build.VERSION.SDK_INT >= 33) runCatching { recognizer?.triggerModelDownload(intent()) }
                    setStatus("Baixando a voz em português para uso offline. Se não começar, baixe em Configurações › Idioma › Reconhecimento de voz")
                    main.postDelayed({ if (running) listen(Phase.WAKE) }, 60_000)
                    return
                }
                // No speech / no match is the normal idle loop; anything else backs off so a busy mic is not hammered.
                val idle = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                failures = if (idle) 0 else failures + 1
                if (!idle && failures >= 3) setStatus("O reconhecimento de voz falhou (erro $error). Tentando de novo")
                main.postDelayed({ if (running) listen(Phase.WAKE) }, if (idle) 150L else minOf(30_000L, 1_000L * failures * failures))
            }

            override fun onReadyForSpeech(params: Bundle?) { if (phase == Phase.WAKE) setStatus(LISTENING) }
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        runCatching { r.startListening(intent()) }.onFailure { main.postDelayed({ if (running) listen(Phase.WAKE) }, 5_000) }
    }

    private fun intent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, phase == Phase.WAKE)
        .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)

    /** What the service is doing, shown in its notification and next to the switch in Configurações. */
    private fun setStatus(text: String) {
        if (status == text) return
        status = text
        getSystemService(NotificationManager::class.java).notify(NOTIF, notification())
    }

    /** Heard "Ok Digit": the card shows up at once and the next sentence is the request. */
    private fun woke() {
        if (phase != Phase.WAKE) return
        recognizer?.cancel()
        HarnessAccessibilityService.instance?.showWakeCard(null, {}, { cancel() })
        main.postDelayed({ listen(Phase.REQUEST) }, 250)
    }

    private fun confirm(request: String) {
        phase = Phase.CONFIRM
        recognizer?.cancel()
        val service = HarnessAccessibilityService.instance
        if (service == null) {
            AgentService.postMessage(this, "Ok Digit", "Ouvi: “$request”. Ligue a Acessibilidade do Digit para ele agir.")
            main.post { listen(Phase.WAKE) }
            return
        }
        service.showWakeCard(request, {
            val app = application as HarnessApp
            if (!app.session.running.value) { app.session.newConversation(); app.session.send(request) }
            main.postDelayed({ listen(Phase.WAKE) }, 1_000)
        }, { cancel() })
    }

    private fun cancel() { HarnessAccessibilityService.instance?.hideWakeCard(); main.post { listen(Phase.WAKE) } }

    private fun notification(): Notification {
        val stop = PendingIntent.getService(this, 70, Intent(this, WakeWordService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, AgentService.CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Ok Digit ligado")
            .setContentText(status)
            .setStyle(Notification.BigTextStyle().bigText(status))
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Desligar", stop).build())
            .build()
    }

    companion object {
        const val NOTIF = 70
        const val ACTION_STOP = "com.harnessmobile.app.WAKE_STOP"
        @Volatile var running = false; private set
        const val LISTENING = "Escutando só no aparelho. Diga “Ok Digit” e o pedido; nada é enviado até você confirmar"
        @Volatile var status = "Iniciando o reconhecimento de voz"; private set

        /** On-device recognition exists from Android 12, and only when the phone ships a local recognizer. */
        fun available(context: Context): Boolean =
            Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context) &&
                context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED

        fun start(context: Context) = runCatching { context.startForegroundService(Intent(context, WakeWordService::class.java)) }
        fun stop(context: Context) { context.stopService(Intent(context, WakeWordService::class.java)) }
    }
}
