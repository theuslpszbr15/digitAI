package com.harnessmobile.app.device

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.harnessmobile.app.HarnessApp
import com.harnessmobile.app.agent.AgentService
import com.harnessmobile.app.agent.SensitiveApps
import com.harnessmobile.app.llm.ChatMessage
import com.harnessmobile.app.llm.createClient
import com.harnessmobile.app.llm.isLocal
import com.harnessmobile.app.tools.SensitiveData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.Locale

/** How screen text goes to the model and comes back, kept apart from the overlay so it can be tested. */
object TranslateRules {
    fun system(language: String) =
        "Você traduz textos de uma tela de celular para $language. Recebe linhas numeradas no formato N|texto. " +
            "Responda SÓ com as mesmas linhas, no formato N|tradução, na mesma ordem, uma por linha, sem comentários. " +
            "Mantenha nomes próprios, números, preços e emojis. Se a linha já estiver em $language, repita igual."

    fun prompt(texts: List<String>) = texts.mapIndexed { i, t -> "${i + 1}|${t.replace('\n', ' ').take(400)}" }.joinToString("\n")

    /** The translation of each input line, or null where the model skipped it (the original stays visible there). */
    fun parse(reply: String, count: Int): List<String?> {
        val found = arrayOfNulls<String>(count)
        reply.lineSequence().forEach { line ->
            val m = Regex("""^\s*(\d+)\s*[|:.)-]\s*(.+)$""").find(line) ?: return@forEach
            val i = m.groupValues[1].toInt() - 1
            if (i in 0 until count) found[i] = m.groupValues[2].trim()
        }
        return found.toList()
    }

    /** Language name for the prompt from the phone's language ("português do Brasil" for pt-BR). */
    fun languageName(locale: Locale = Locale.getDefault()): String =
        if (locale.language == "pt") "português do Brasil" else locale.getDisplayLanguage(Locale("pt", "BR")).ifBlank { "português do Brasil" }
}

object ReadAloudRules {
    /** Text in reading order, joined into sentences of at most [max] characters (TTS engines refuse long utterances). */
    fun chunks(texts: List<String>, max: Int = 400): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        texts.map { it.replace(Regex("\\s+"), " ").trim() }.filter { it.isNotEmpty() }.distinct().forEach { t ->
            val piece = if (t.last() in ".!?:;") t else "$t."
            if (sb.length + piece.length + 1 > max && sb.isNotEmpty()) { out += sb.toString(); sb.clear() }
            if (piece.length > max) piece.chunked(max).forEach { out += it } else { if (sb.isNotEmpty()) sb.append(' '); sb.append(piece) }
        }
        if (sb.isNotEmpty()) out += sb.toString()
        return out
    }
}

/**
 * Traduzir a tela and Ler em voz alta: both read the visible text of the app in front. The translation needs the
 * model (masked text only, never from banks or sensitive apps) and is drawn over the original; reading is local (TTS).
 */
object ScreenText {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var overlay: View? = null
    private var reader: Reader? = null

    /** Translates the app in front and draws the result over it. Returns a short report (also used by the agent tool). */
    suspend fun translate(context: Context): String {
        val service = HarnessAccessibilityService.instance ?: return "Ligue a Acessibilidade do Digit para traduzir a tela"
        val app = context.applicationContext as HarnessApp
        val pkg = service.foregroundPackage()
        if (SensitiveApps.isBank(pkg) || SensitiveApps.isSensitive(pkg)) return "Não traduzo apps de banco ou sensíveis: o texto iria para o modelo"
        val blocks = service.textBlocks().take(120)
        if (blocks.isEmpty()) return "Não achei texto para traduzir nesta tela"
        val s = app.settings.settings.value
        val usable = { p: com.harnessmobile.app.llm.ProviderConfig -> app.settings.hasApiKey(p.id) || p.isLocal }
        val provider = s.providers.firstOrNull { it.id == s.routerSimpleProviderId && usable(it) }
            ?: s.activeProvider?.takeIf(usable) ?: return "Conecte um modelo em Configurações › Modelos"
        withContext(Dispatchers.Main) { showToast(service, "Traduzindo…") }
        val texts = blocks.map { SensitiveData.mask(it.second) }
        val reply = runCatching {
            withTimeout(60_000) {
                provider.createClient(app.settings.apiKey(provider.id))
                    .complete(TranslateRules.system(TranslateRules.languageName()), listOf(ChatMessage.User(TranslateRules.prompt(texts))), emptyList()).text.orEmpty()
            }
        }.getOrElse { e ->
            withContext(Dispatchers.Main) { closeOverlay(service) }
            return "A tradução falhou: ${com.harnessmobile.app.llm.ErrorHints.explain(e as? Exception ?: Exception(e))}"
        }
        val translated = TranslateRules.parse(reply, blocks.size)
        val shown = blocks.zip(translated).mapNotNull { (b, t) -> t?.takeIf { it != b.second }?.let { b.first to it } }
        withContext(Dispatchers.Main) {
            if (shown.isEmpty()) { closeOverlay(service); showToast(service, "Já está em ${TranslateRules.languageName()}", autoClose = true) }
            else showTranslation(service, shown)
        }
        return if (shown.isEmpty()) "A tela já está em ${TranslateRules.languageName()}" else
            "Tradução mostrada sobre a tela (${shown.size} textos). Toque na tela para fechar.\n" + shown.take(40).joinToString("\n") { "- ${it.second}" }
    }

    fun translateFromOutside(context: Context) = scope.launch {
        val msg = translate(context)
        android.util.Log.i("ScreenText", "traduzir: ${msg.take(120)}")
        if (!msg.startsWith("Tradução mostrada") && !msg.startsWith("A tela já está")) {
            // Notifications may be off for Digit: say it on screen too.
            HarnessAccessibilityService.instance?.let { showToast(it, msg, autoClose = true) }
            AgentService.postMessage(context, "Traduzir a tela", msg)
        }
    }

    /** Reads [text], or the screen when null, aloud with the phone's voice. A small pill offers Pausar and Parar. */
    fun readAloud(context: Context, text: String? = null): String {
        val service = HarnessAccessibilityService.instance
        val parts = if (text != null) ReadAloudRules.chunks(listOf(text)) else {
            service ?: return "Ligue a Acessibilidade do Digit para ler a tela"
            ReadAloudRules.chunks(service.textBlocks().map { it.second })
        }
        if (parts.isEmpty()) return "Não achei texto para ler"
        scope.launch {
            reader?.stop()
            reader = Reader(context.applicationContext, parts, service).also { it.start() }
        }
        return "Lendo em voz alta (${parts.size} trecho${if (parts.size > 1) "s" else ""})"
    }

    fun stopReading() = scope.launch { reader?.stop(); reader = null }

    /* ---------------- overlays ---------------- */

    private fun params(full: Boolean) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        if (full) WindowManager.LayoutParams.MATCH_PARENT else WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.START; x = 0; y = 0 }

    private fun closeOverlay(service: HarnessAccessibilityService) {
        overlay?.let { runCatching { service.getSystemService(WindowManager::class.java).removeView(it) } }
        overlay = null
    }

    private fun pill(ctx: Context, text: String): TextView = TextView(ctx).apply {
        val d = ctx.resources.displayMetrics.density
        this.text = text
        setTextColor(Color.parseColor("#EDEDEF")); textSize = 14f
        setPadding((16 * d).toInt(), (10 * d).toInt(), (16 * d).toInt(), (10 * d).toInt())
        background = GradientDrawable().apply { setColor(Color.parseColor("#1C1C1F")); cornerRadius = 20 * d; setStroke(d.toInt(), Color.argb(36, 255, 255, 255)) }
        elevation = 8 * d
    }

    private fun showToast(service: HarnessAccessibilityService, text: String, autoClose: Boolean = false) {
        closeOverlay(service)
        val d = service.resources.displayMetrics.density
        val box = LinearLayout(service).apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding((24 * d).toInt(), 0, (24 * d).toInt(), (96 * d).toInt()); addView(pill(service, text)) }
        val p = params(false).apply { gravity = Gravity.BOTTOM; flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE }
        runCatching { service.getSystemService(WindowManager::class.java).addView(box, p) }.onSuccess { overlay = box }
        if (autoClose) box.postDelayed({ if (overlay === box) closeOverlay(service) }, 4_000)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showTranslation(service: HarnessAccessibilityService, items: List<Pair<Rect, String>>) {
        closeOverlay(service)
        val view = TranslationView(service, items)
        view.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_UP) closeOverlay(service); true }
        runCatching { service.getSystemService(WindowManager::class.java).addView(view, params(true)) }.onSuccess { overlay = view }
    }

    /** Each translation drawn on an opaque card exactly over the original text, shrunk until it fits. */
    private class TranslationView(ctx: Context, private val items: List<Pair<Rect, String>>) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val card = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F21C1C1F") }
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = d; color = Color.parseColor("#806EA8FE") }
        private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#EDEDEF") }
        private val box = RectF()
        private val origin = IntArray(2)
        private var alphaIn = 0f

        init {
            contentDescription = "Tradução do Digit. Toque para fechar"
            ValueAnimator.ofFloat(0f, 1f).apply { duration = 180; addUpdateListener { alphaIn = it.animatedValue as Float; invalidate() }; start() }
        }

        override fun onDraw(canvas: Canvas) {
            getLocationOnScreen(origin)
            canvas.drawColor(Color.argb((70 * alphaIn).toInt(), 0, 0, 0))
            items.forEach { (r, t) ->
                box.set(r.left - origin[0] - 2 * d, r.top - origin[1] - 1 * d, r.right - origin[0] + 2 * d, r.bottom - origin[1] + 1 * d)
                var size = minOf(16f, maxOf(9f, r.height() / d * 0.55f))
                // Translations run longer than the original (pt-BR often does): widen toward the screen edge before shrinking.
                text.textSize = size * d
                val oneLine = box.height() < size * d * 2.4f
                if (oneLine) {
                    val need = text.measureText(t) + 8 * d
                    if (need > box.width()) box.right = minOf(width - 4 * d, box.left + need)
                }
                card.alpha = (242 * alphaIn).toInt()
                canvas.drawRoundRect(box, 6 * d, 6 * d, card)
                canvas.drawRoundRect(box, 6 * d, 6 * d, edge)
                val w = (box.width() - 6 * d).toInt().coerceAtLeast(20)
                var layout: StaticLayout
                while (true) {
                    text.textSize = size * d
                    layout = StaticLayout.Builder.obtain(t, 0, t.length, text, w).setAlignment(Layout.Alignment.ALIGN_NORMAL)
                        .setEllipsize(TextUtils.TruncateAt.END).setMaxLines(maxOf(1, (box.height() / (size * d * 1.2f)).toInt())).build()
                    if (layout.height <= box.height() || size <= 9f) break
                    size -= 1f
                }
                canvas.save()
                canvas.translate(box.left + 3 * d, box.top + maxOf(0f, (box.height() - layout.height) / 2))
                layout.draw(canvas)
                canvas.restore()
            }
            text.textSize = 13 * d
            val hint = "Tradução do Digit · toque para fechar"
            val hw = text.measureText(hint)
            box.set((width - hw) / 2 - 14 * d, height - 120 * d, (width + hw) / 2 + 14 * d, height - 88 * d)
            canvas.drawRoundRect(box, 16 * d, 16 * d, card)
            canvas.drawText(hint, box.left + 14 * d, box.bottom - 11 * d, text)
        }
    }

    /** Text to speech, one chunk after the other; Pausar stops after the current chunk and Continuar picks up from there. */
    private class Reader(private val ctx: Context, private val parts: List<String>, private val service: HarnessAccessibilityService?) {
        private var tts: TextToSpeech? = null
        private var index = 0
        private var paused = false
        private var pillView: View? = null
        private var toggle: TextView? = null

        fun start() {
            tts = TextToSpeech(ctx) { status ->
                if (status != TextToSpeech.SUCCESS) { AgentService.postMessage(ctx, "Ler em voz alta", "Este celular não tem voz de leitura instalada"); stop(); return@TextToSpeech }
                tts?.language = Locale.getDefault().takeIf { tts?.isLanguageAvailable(it) ?: -1 >= TextToSpeech.LANG_AVAILABLE } ?: Locale("pt", "BR")
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) = Unit
                    override fun onDone(id: String?) { scope.launch { index++; if (!paused) next() } }
                    @Deprecated("Deprecated in Java") override fun onError(id: String?) { scope.launch { index++; if (!paused) next() } }
                })
                scope.launch { showPill(); next() }
            }
        }

        private fun next() {
            if (index >= parts.size) { stop(); return }
            tts?.speak(parts[index], TextToSpeech.QUEUE_FLUSH, null, "digit-$index")
        }

        fun stop() {
            runCatching { tts?.stop(); tts?.shutdown() }
            tts = null
            pillView?.let { v -> service?.let { s -> runCatching { s.getSystemService(WindowManager::class.java).removeView(v) } } }
            pillView = null
        }

        private fun showPill() {
            val s = service ?: return
            val d = s.resources.displayMetrics.density
            val row = LinearLayout(s).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding((16 * d).toInt(), (6 * d).toInt(), (6 * d).toInt(), (6 * d).toInt())
                background = GradientDrawable().apply { setColor(Color.parseColor("#1C1C1F")); cornerRadius = 24 * d; setStroke(d.toInt(), Color.argb(36, 255, 255, 255)) }
                elevation = 8 * d
            }
            fun button(label: String, onTap: () -> Unit) = TextView(s).apply {
                text = label; setTextColor(Color.parseColor("#EDEDEF")); textSize = 14f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding((14 * d).toInt(), (8 * d).toInt(), (14 * d).toInt(), (8 * d).toInt())
                setOnClickListener { onTap() }
            }
            row.addView(TextView(s).apply { text = "Lendo em voz alta"; setTextColor(Color.parseColor("#A1A1A8")); textSize = 13f })
            toggle = button("Pausar") {
                paused = !paused
                toggle?.text = if (paused) "Continuar" else "Pausar"
                if (paused) tts?.stop() else next()
            }
            row.addView(toggle)
            row.addView(button("Parar") { stop() })
            val p = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = (96 * d).toInt() }
            runCatching { s.getSystemService(WindowManager::class.java).addView(row, p) }.onSuccess { pillView = row }
        }
    }
}
