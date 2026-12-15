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
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.harnessmobile.app.HarnessApp
import com.harnessmobile.app.R
import com.harnessmobile.app.agent.AgentService
import com.harnessmobile.app.agent.SensitiveApps
import com.harnessmobile.app.device.HarnessAccessibilityService
import com.harnessmobile.app.voice.VoiceConversation.Phase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * "Ok Digit". Listens with Android's on-device recognizer only (no audio leaves the phone to spot the phrase); on
 * phones without one the feature stays off. After the phrase it listens for the request and shows it on screen with
 * Fazer / Cancelar: nothing runs before the user confirms. Paused while the agent works.
 *
 * Conversa por voz ([AppSettings.wakeSpeak]) is decided in [VoiceConversation]; this service gives it the
 * recognizer, the text-to-speech voice and the agent.
 */
class WakeWordService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var phase = Phase.WAKE
    private var failures = 0

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var tts: TextToSpeech? = null
    @Volatile private var ttsReady = false
    private var utterance: String? = null
    private var afterSpeech: (() -> Unit)? = null
    private var speechCount = 0
    /** Bumped whenever the voice flow takes over, so listens scheduled earlier do not cut in. */
    private var turn = 0

    private val app get() = application as HarnessApp

    private val conversation = VoiceConversation(object : VoiceConversation.Port {
        override val talk get() = app.settings.settings.value.wakeSpeak
        override val continuousVoice get() = app.settings.settings.value.voiceMode
        override val running get() = app.session.running.value
        override val outcomeId get() = app.session.outcome.value?.id
        override val approvalId get() = app.session.pendingApproval.value?.id
        override fun speak(text: String, then: () -> Unit) = this@WakeWordService.speak(text, then)
        override fun listen(phase: Phase) = this@WakeWordService.listen(phase)
        override fun listenLater(ms: Long, phase: Phase) = later(ms, phase)
        override fun takeOver() = this@WakeWordService.takeOver()
        override fun showCard(request: String, onRun: () -> Unit, onCancel: () -> Unit): Boolean {
            val service = HarnessAccessibilityService.instance
            if (service == null) {
                AgentService.postMessage(this@WakeWordService, "Ok Digit", "Ouvi: “$request”. Ligue a Acessibilidade do Digit para ele agir.")
                return false
            }
            service.showWakeCard(request, onRun, onCancel)
            return true
        }
        override fun hideCard() { HarnessAccessibilityService.instance?.hideWakeCard() }
        override fun newConversation() = app.session.newConversation()
        override fun send(request: String) = app.session.send(request)
        override fun resolveApproval(id: Long, allowed: Boolean) = app.session.resolveApproval(id, allowed)
        override fun after(ms: Long, block: () -> Unit) { main.postDelayed(block, ms) }
    })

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
        setupVoice()
        if (recognizer == null) later(0, Phase.WAKE)
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        main.removeCallbacksAndMessages(null)
        scope.cancel()
        recognizer?.destroy(); recognizer = null
        tts?.run { stop(); shutdown() }; tts = null
        HarnessAccessibilityService.instance?.hideWakeCard()
        super.onDestroy()
    }

    private fun later(ms: Long, next: Phase) {
        val t = turn
        main.postDelayed({ if (running && t == turn) listen(next) }, ms)
    }

    private fun listen(next: Phase) {
        if (Build.VERSION.SDK_INT < 31) return
        phase = next
        // The agent's own voice control (and the run itself) has the microphone while a task is going.
        if (phase == Phase.WAKE && (app.session.running.value || com.harnessmobile.app.car.CarMode.active.value)) { later(3_000, Phase.WAKE); return }
        val r = recognizer ?: SpeechRecognizer.createOnDeviceSpeechRecognizer(this).also { recognizer = it }
        // cancel() is asynchronous: a result or error that arrives after the voice flow took over belongs to an old
        // listen and is dropped, so it can never answer a newer question.
        val session = turn
        r.setRecognitionListener(object : RecognitionListener {
            override fun onPartialResults(partial: Bundle?) {
                if (session != turn || phase != Phase.WAKE) return
                val text = partial?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (WakeWord.heard(text)) woke()
            }

            override fun onResults(results: Bundle?) {
                if (session != turn) return
                failures = 0
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                when (phase) {
                    Phase.WAKE -> if (WakeWord.heard(text)) {
                        val rest = WakeWord.requestAfter(text)
                        if (rest.length >= 3) conversation.confirm(rest) else { woke(); return }
                    } else later(0, Phase.WAKE)
                    Phase.REQUEST -> if (text.isNotBlank()) conversation.confirm(text) else { HarnessAccessibilityService.instance?.hideWakeCard(); later(0, Phase.WAKE) }
                    Phase.CONFIRM, Phase.APPROVE, Phase.FOLLOW -> conversation.heard(phase, text)
                }
            }

            override fun onError(error: Int) {
                if (session != turn) return
                if (phase == Phase.REQUEST) HarnessAccessibilityService.instance?.hideWakeCard()
                if (phase == Phase.CONFIRM || phase == Phase.APPROVE || phase == Phase.FOLLOW) { conversation.silence(phase); return }
                if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    setStatus("Sem permissão de microfone. Abra o Digit e permita o microfone")
                    stopSelf(); return
                }
                if (error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED || error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE) {
                    // The offline Portuguese voice is missing: ask the system to download it and try again in a minute.
                    if (Build.VERSION.SDK_INT >= 33) runCatching { recognizer?.triggerModelDownload(intent()) }
                    setStatus("Baixando a voz em português para uso offline. Se não começar, baixe em Configurações › Idioma › Reconhecimento de voz")
                    later(60_000, Phase.WAKE)
                    return
                }
                // No speech / no match is the normal idle loop; anything else backs off so a busy mic is not hammered.
                val idle = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                failures = if (idle) 0 else failures + 1
                if (!idle && failures >= 3) setStatus("O reconhecimento de voz falhou (erro $error). Tentando de novo")
                later(if (idle) 150L else minOf(30_000L, 1_000L * failures * failures), Phase.WAKE)
            }

            override fun onReadyForSpeech(params: Bundle?) {
                if (session != turn) return
                when (phase) {
                    Phase.WAKE -> setStatus(LISTENING)
                    Phase.FOLLOW -> setStatus("Ouvindo o próximo pedido, sem precisar dizer Ok Digit. Diga “tchau” para encerrar")
                    else -> Unit
                }
            }
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        runCatching { r.startListening(intent()) }.onFailure { later(5_000, Phase.WAKE) }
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
        takeOver()
        HarnessAccessibilityService.instance?.showWakeCard(null, {}, { cancel() })
        later(250, Phase.REQUEST)
    }

    private fun setupVoice() {
        if (tts != null) return
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) { tts?.language = java.util.Locale("pt", "BR"); ttsReady = true }
        }.also { engine ->
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onDone(id: String?) { main.post { spoke(id) } }
                @Deprecated("Deprecated in Java") override fun onError(id: String?) { main.post { spoke(id) } }
            })
        }
        scope.launch {
            app.session.pendingApproval.collect { req -> if (req != null) conversation.approvalAsked(req.id, req.summary, SensitiveApps.isSensitive(req.app)) }
        }
        scope.launch { app.session.outcome.collect { o -> if (o != null) conversation.finished(o.kind, o.full ?: o.text) } }
    }

    private fun speak(text: String, then: () -> Unit) {
        val engine = tts
        if (!ttsReady || engine == null || text.isBlank()) { val t = turn; main.post { if (t == turn) then() }; return }
        val id = "digit-${++speechCount}"
        utterance = id
        afterSpeech = then
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
        // Some engines never report the end: move on anyway after a generous time for the text.
        main.postDelayed({ spoke(id) }, 5_000L + text.length * 90L)
    }

    private fun spoke(id: String?) {
        if (id == null || id != utterance) return
        utterance = null
        val next = afterSpeech
        afterSpeech = null
        next?.invoke()
    }

    /** The voice flow takes over: speech, listening and listens scheduled before are dropped. */
    private fun takeOver() {
        turn++
        utterance = null
        afterSpeech = null
        runCatching { tts?.stop() }
        recognizer?.cancel()
    }

    private fun cancel() = conversation.cancel()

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
