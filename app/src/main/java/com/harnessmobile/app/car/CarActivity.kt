package com.harnessmobile.app.car

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

/**
 * Modo carro: one giant screen, voice only. Reads notifications from the allowed apps and replies by voice after a
 * spoken confirmation. Turns itself off when the car's audio (Bluetooth or USB) disconnects, after 3 hours, or on Sair.
 */
class CarActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val dialog = CarDialog()
    private var tts: TextToSpeech? = null
    private var recognizer: SpeechRecognizer? = null
    private lateinit var status: TextView
    private lateinit var detail: TextView
    private var carAudioSeen = false
    private var current: CarMessage? = null

    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private val audioCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) { if (added.any(::isCar)) carAudioSeen = true }
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
            // The car stereo went away: the car stopped (or the phone left it). The mode ends by itself.
            if (carAudioSeen && removed.any(::isCar) && audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).none(::isCar)) finishMode("O carro desconectou")
        }
    }

    private fun isCar(d: AudioDeviceInfo) = d.type in setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BUS, AudioDeviceInfo.TYPE_USB_DEVICE)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setShowWhenLocked(true)
        CarMode.setActive(true)
        carAudioSeen = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any(::isCar)
        audio.registerAudioDeviceCallback(audioCallback, main)
        setContentView(layout())
        tts = TextToSpeech(this) { ok ->
            if (ok == TextToSpeech.SUCCESS) {
                tts?.language = Locale("pt", "BR")
                say("Modo carro ligado. Vou ler as mensagens dos apps que você escolheu.", listen = false)
            }
        }
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) { if (id == LISTEN) main.post { listen() } else main.postDelayed({ next() }, 600) }
            @Deprecated("Deprecated in Java") override fun onError(id: String?) = Unit
        })
        main.postDelayed({ finishMode("Modo carro desligou depois de 3 horas") }, 3 * 3_600_000L)
        main.post(poll)
    }

    private val poll = object : Runnable {
        override fun run() { if (!dialog.busy && tts?.isSpeaking != true) next(); main.postDelayed(this, 2_000) }
    }

    private fun next() {
        if (dialog.busy) return
        val m = CarMode.take() ?: run { status.text = "Esperando mensagens"; detail.text = ""; return }
        current = m
        status.text = "${m.sender} · ${m.app}"
        detail.text = m.text
        apply(dialog.announce(m))
    }

    private fun apply(step: CarStep) {
        when (step) {
            is CarStep.Say -> say(step.text, step.thenListen)
            is CarStep.Send -> {
                val ok = CarMode.send(this, step.message.key, step.reply)
                say(if (ok) "Enviado." else "Não consegui enviar por aqui; o app não aceita resposta pela notificação.", listen = false)
            }
            CarStep.Exit -> finishMode("Saindo do modo carro")
            CarStep.Idle -> Unit
        }
    }

    private fun say(text: String, listen: Boolean) {
        detail.text = text
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, if (listen) LISTEN else "say")
    }

    private fun listen() {
        status.text = "Ouvindo…"
        val r = recognizer ?: (if (android.os.Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(this))
            SpeechRecognizer.createOnDeviceSpeechRecognizer(this) else SpeechRecognizer.createSpeechRecognizer(this)).also { recognizer = it }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                status.text = "“$text”"
                apply(if (text.isBlank()) dialog.timeout() else dialog.heard(text))
            }
            override fun onError(error: Int) { status.text = "Não ouvi"; apply(dialog.timeout()) }
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onPartialResults(partialResults: Bundle?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR"))
    }

    private fun finishMode(reason: String) {
        if (isFinishing) return
        tts?.speak(reason, TextToSpeech.QUEUE_FLUSH, null, "bye")
        main.postDelayed({ finish() }, 1_500)
    }

    override fun onDestroy() {
        CarMode.setActive(false)
        main.removeCallbacksAndMessages(null)
        runCatching { audio.unregisterAudioDeviceCallback(audioCallback) }
        recognizer?.destroy(); tts?.shutdown()
        super.onDestroy()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun layout() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.parseColor("#0E0C0A"))
        setPadding(dp(24), dp(48), dp(24), dp(24))
        addView(TextView(context).apply { text = "Modo carro"; textSize = 22f; setTextColor(Color.parseColor("#B5ADA2")) })
        status = TextView(context).apply { text = "Esperando mensagens"; textSize = 40f; setTextColor(Color.parseColor("#F6F1EA")); setPadding(0, dp(24), 0, dp(12)) }
        addView(status)
        detail = TextView(context).apply { textSize = 26f; setTextColor(Color.parseColor("#F6F1EA")); maxLines = 6 }
        addView(detail, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        fun big(label: String, primary: Boolean, onTap: () -> Unit) = TextView(context).apply {
            text = label; textSize = 28f; gravity = Gravity.CENTER
            setTextColor(if (primary) Color.parseColor("#160A04") else Color.parseColor("#F6F1EA"))
            background = GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(Color.parseColor(if (primary) "#FF5B1F" else "#2E2924")) }
            setOnClickListener { onTap() }
            layoutParams = LinearLayout.LayoutParams(0, dp(120), 1f).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) }
        }
        addView(LinearLayout(context).apply {
            addView(big("Repetir", false) { current?.let { if (!dialog.busy) apply(dialog.announce(it)) } })
            addView(big("Falar", true) { recognizer?.cancel(); listen() })
        })
        addView(LinearLayout(context).apply {
            addView(big("Pular", false) { recognizer?.cancel(); apply(dialog.timeout()); next() })
            addView(big("Sair", false) { finishMode("Saindo do modo carro") })
        })
    }

    private companion object { const val LISTEN = "listen" }
}
