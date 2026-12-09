package com.harnessmobile.app.agent

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Continuous voice while the agent works ("Voz contínua" in Agente): listens over and over and hands each phrase to
 * [onPhrase] (stop, pause, resume, or a correction). Runs on the main thread inside the agent's foreground service,
 * which carries the microphone type so Android allows it while another app is in front.
 */
class VoiceLoop(private val context: Context, private val onPhrase: (String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    @Volatile private var active = false

    fun start() = main.post {
        if (active || !SpeechRecognizer.isRecognitionAvailable(context)) return@post
        active = true
        recognizer = SpeechRecognizer.createSpeechRecognizer(context).apply { setRecognitionListener(listener) }
        listen()
    }

    fun stop() = main.post {
        active = false
        main.removeCallbacksAndMessages(null)
        recognizer?.run { cancel(); destroy() }
        recognizer = null
    }

    private fun listen() {
        if (!active) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, java.util.Locale.getDefault().toLanguageTag())
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
        runCatching { recognizer?.startListening(intent) }.onFailure { again(1_500) }
    }

    private fun again(delayMs: Long) { if (active) main.postDelayed({ listen() }, delayMs) }

    private val listener = object : RecognitionListener {
        override fun onResults(results: Bundle?) {
            results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let(onPhrase)
            again(250)
        }

        override fun onError(error: Int) {
            // No permission: give up instead of looping; silence and "no match" just mean listen again.
            if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) { active = false; return }
            again(if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 1_500 else 400)
        }

        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onPartialResults(partialResults: Bundle?) = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }
}
