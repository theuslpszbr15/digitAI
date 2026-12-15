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
import com.harnessmobile.app.device.HarnessAccessibilityService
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
 * Conversa por voz ([AppSettings.wakeSpeak]): the request is read back and confirmed by voice ("sim" / "não"),
 * approvals of that run are asked out loud, the answer is spoken, and the next request is heard without the phrase
 * until the user says "tchau" or stays quiet.
 */
class WakeWordService : Service() {
    private enum class Phase { WAKE, REQUEST, CONFIRM, APPROVE, FOLLOW }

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
    /** The run in progress was asked for here by voice: its approvals are spoken and its answer is read out. */
    private var voiceRun = false
    private var askedApproval = -1L
    private var retries = 0
    private var pending: String? = null

    private val talk get() = (application as HarnessApp).settings.settings.value.wakeSpeak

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
        val app = application as HarnessApp
        // The agent's own voice control (and the run itself) has the microphone while a task is going.
        if (phase == Phase.WAKE && (app.session.running.value || com.harnessmobile.app.car.CarMode.active.value)) { later(3_000, Phase.WAKE); return }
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
                    } else later(0, Phase.WAKE)
                    Phase.REQUEST -> if (text.isNotBlank()) confirm(text) else { HarnessAccessibilityService.instance?.hideWakeCard(); later(0, Phase.WAKE) }
                    Phase.CONFIRM -> confirmHeard(text)
                    Phase.APPROVE -> approvalHeard(text)
                    Phase.FOLLOW -> followHeard(text)
                }
            }

            override fun onError(error: Int) {
                if (phase == Phase.REQUEST) HarnessAccessibilityService.instance?.hideWakeCard()
                // Silence while the card is up: the buttons still work, and the request is not run without an answer.
                if (phase == Phase.CONFIRM) {
                    if (talk && pending != null && retries++ < 1) speak("Diga sim ou não.") { if (pending != null) listen(Phase.CONFIRM) }
                    return
                }
                if (phase == Phase.APPROVE) { approvalHeard(""); return }
                if (phase == Phase.FOLLOW) { followHeard(""); return }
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

    private fun confirm(request: String) {
        takeOver()
        phase = Phase.CONFIRM
        pending = request
        val service = HarnessAccessibilityService.instance
        if (service == null) {
            AgentService.postMessage(this, "Ok Digit", "Ouvi: “$request”. Ligue a Acessibilidade do Digit para ele agir.")
            later(0, Phase.WAKE)
            return
        }
        service.showWakeCard(request, { runRequest(request, fresh = true) }, { cancel() })
        if (talk) {
            retries = 0
            speak("Entendi: ${VoiceText.speakable(request, 140).trimEnd('.')}. Posso fazer?") { if (pending == request) listen(Phase.CONFIRM) }
        }
    }

    private fun confirmHeard(text: String) {
        val request = pending ?: run { later(0, Phase.WAKE); return }
        when (VoiceText.answer(text)) {
            VoiceText.Reply.YES -> runRequest(request, fresh = true)
            VoiceText.Reply.NO, VoiceText.Reply.END -> {
                pending = null
                HarnessAccessibilityService.instance?.hideWakeCard()
                speak("Tudo bem, não vou fazer.") { later(0, Phase.WAKE) }
            }
            // Said it another way: that becomes the request, read back again (twice at most, so background talk cannot loop it).
            VoiceText.Reply.OTHER -> if (text.length >= 3 && retries < 2) { val tries = retries + 1; confirm(text); retries = tries }
                else if (retries++ < 1) listen(Phase.CONFIRM)
        }
    }

    /** Runs a request heard here. The first one of a conversation opens a new chat; follow-ups continue it. */
    private fun runRequest(request: String, fresh: Boolean) {
        takeOver()
        pending = null
        HarnessAccessibilityService.instance?.hideWakeCard()
        val app = application as HarnessApp
        val session = app.session
        if (session.running.value) { later(0, Phase.WAKE); return }
        if (fresh) session.newConversation()
        val before = session.outcome.value?.id
        voiceRun = talk
        askedApproval = -1L
        session.send(request)
        // A request that never started (no model set up, say) must not leave a later run marked as a voice one.
        main.postDelayed({ if (voiceRun && !session.running.value && session.outcome.value?.id == before) voiceRun = false }, 3_000)
        // With continuous voice on, its own listener is open during the run and would take the spoken words as a correction.
        if (talk && !app.settings.settings.value.voiceMode) speak("Certo.") { later(0, Phase.WAKE) } else later(1_000, Phase.WAKE)
    }

    private fun askApproval(req: com.harnessmobile.app.agent.ApprovalRequest) {
        if (req.id == askedApproval) return
        askedApproval = req.id
        retries = 0
        takeOver()
        speak(VoiceText.approvalQuestion(req.summary)) { listen(Phase.APPROVE) }
    }

    private fun approvalHeard(text: String) {
        val session = (application as HarnessApp).session
        val req = session.pendingApproval.value
        if (req == null || req.id != askedApproval) { later(0, Phase.WAKE); return }
        when (VoiceText.answer(text)) {
            VoiceText.Reply.YES -> { session.resolveApproval(req.id, true); later(0, Phase.WAKE) }
            VoiceText.Reply.NO, VoiceText.Reply.END -> { session.resolveApproval(req.id, false); later(0, Phase.WAKE) }
            // Not understood twice: the card on screen still waits for a tap.
            VoiceText.Reply.OTHER -> if (retries++ < 1) speak("Não entendi. Diga sim ou não.") { listen(Phase.APPROVE) } else later(0, Phase.WAKE)
        }
    }

    private fun finishedRun(o: com.harnessmobile.app.agent.RunOutcome) {
        voiceRun = false
        takeOver()
        if (o.kind == "cancelled") { speak("Parei.") { later(0, Phase.WAKE) }; return }
        retries = 0
        speak(VoiceText.speakable(o.full ?: o.text).ifBlank { "Pronto." }) { listen(Phase.FOLLOW) }
    }

    /** After an answer: the next request needs no "Ok Digit"; "tchau" or silence ends the conversation. */
    private fun followHeard(text: String) {
        when (VoiceText.reply(text)) {
            VoiceText.Reply.END, VoiceText.Reply.NO -> speak("Até mais.") { later(0, Phase.WAKE) }
            VoiceText.Reply.YES -> if (retries++ < 1) speak("Pode falar.") { listen(Phase.FOLLOW) } else later(0, Phase.WAKE)
            VoiceText.Reply.OTHER -> when {
                text.isBlank() && retries++ < 1 -> listen(Phase.FOLLOW)
                text.isBlank() -> later(0, Phase.WAKE)
                WakeWord.heard(text) -> WakeWord.requestAfter(text).let { if (it.length >= 3) runRequest(it, fresh = false) else listen(Phase.FOLLOW) }
                else -> runRequest(text, fresh = false)
            }
        }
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
        val app = application as HarnessApp
        scope.launch {
            app.session.pendingApproval.collect { req -> if (req != null && voiceRun && talk && !app.settings.settings.value.voiceMode) askApproval(req) }
        }
        scope.launch { app.session.outcome.collect { o -> if (o != null && voiceRun) finishedRun(o) } }
    }

    private fun speak(text: String, then: () -> Unit) {
        val engine = tts
        if (!ttsReady || engine == null || text.isBlank()) { main.post { then() }; return }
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

    private fun cancel() { takeOver(); pending = null; HarnessAccessibilityService.instance?.hideWakeCard(); later(0, Phase.WAKE) }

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
