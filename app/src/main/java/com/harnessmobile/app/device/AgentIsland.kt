package com.harnessmobile.app.device

import android.accessibilityservice.AccessibilityService
import android.animation.LayoutTransition
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.PathParser
import com.harnessmobile.app.HarnessApp
import com.harnessmobile.app.agent.UiItem
import com.harnessmobile.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlin.math.roundToInt

/**
 * The agent's island: a pill at the top of the screen, over other apps, while the agent works on the phone
 * (as on the PC's Dynamic Island). Blue while working, orange when it needs the user, green when done.
 * Drawn as an accessibility overlay, so it needs no extra permission and only exists while the service runs.
 */
class AgentIsland(private val service: AccessibilityService) {
    private enum class Mood { Working, Waiting, Done, Error }

    private val app = service.application as HarnessApp
    private val session get() = app.session
    private val wm = service.getSystemService(WindowManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val density = service.resources.displayMetrics.density
    private fun dp(v: Float) = (v * density).roundToInt()

    private val pill = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(20f).toFloat()
        setColor(Color.BLACK)
    }
    private val bit = BitView(service)
    private val label = TextView(service).apply {
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        maxWidth = dp(190f)
        setPadding(dp(8f), 0, dp(4f), 0)
    }
    private val actions = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val root = LinearLayout(service).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = pill
        minimumHeight = dp(34f)
        setPadding(dp(6f), dp(4f), dp(6f), dp(4f))
        layoutTransition = LayoutTransition().apply { enableTransitionType(LayoutTransition.CHANGING) }
        addView(bit, LinearLayout.LayoutParams(dp(24f), dp(24f)))
        addView(label)
        addView(actions)
        setOnClickListener { openApp() }
        contentDescription = "Ilha do Digit"
    }
    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        y = dp(4f)
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        title = "Digit island"
    }

    private var attached = false
    private var doneUntil = 0L
    private var doneMood = Mood.Done
    private var doneText = ""
    private var wasRunning = false
    private var doneTimer: Job? = null

    init {
        scope.launch {
            val enabled = app.settings.settings.map { it.island }
            combine(session.running, session.status, session.pendingApproval, session.question, MainActivity.foreground) { _, _, _, _, _ -> Unit }
                .combine(enabled) { _, on -> on }
                .combine(session.items) { on, _ -> on }
                .collect { on -> render(on) }
        }
    }

    fun destroy() {
        scope.cancel()
        detach()
    }

    private fun render(enabled: Boolean) {
        val running = session.running.value
        if (wasRunning && !running) {
            val last = session.items.value.lastOrNull()
            doneMood = if (last is UiItem.Info && last.isError) Mood.Error else Mood.Done
            doneText = when (last) {
                is UiItem.Assistant -> last.text.lineSequence().firstOrNull { it.isNotBlank() }?.replace(Regex("[*#`>_]"), "")?.trim().orEmpty()
                is UiItem.Info -> if (last.isError) "Deu erro · toque para ver" else last.text
                else -> ""
            }.ifBlank { "Pronto" }
            doneUntil = System.currentTimeMillis() + 4500
            doneTimer?.cancel()
            doneTimer = scope.launch { delay(4600); render(app.settings.settings.value.island) }
        }
        wasRunning = running

        if (!enabled || MainActivity.foreground.value) return detach()
        val approval = session.pendingApproval.value
        val question = session.question.value
        actions.removeAllViews()
        when {
            approval != null -> {
                show(Mood.Waiting, "Permitir ${friendlyTool(approval.toolName)}?")
                actions.addView(chip("Negar", Color.parseColor("#2C2C2E"), Color.WHITE) { session.resolveApproval(approval.id, false) })
                actions.addView(chip("Permitir", Color.parseColor("#30D158"), Color.BLACK) { session.resolveApproval(approval.id, true) })
            }
            question != null -> {
                show(Mood.Waiting, question.question)
                actions.addView(chip("Responder", Color.parseColor("#FF9F0A"), Color.BLACK) { openApp() })
            }
            running -> {
                show(Mood.Working, currentActivity())
                actions.addView(stopButton())
            }
            System.currentTimeMillis() < doneUntil -> show(doneMood, doneText)
            else -> detach()
        }
    }

    private fun currentActivity(): String {
        val tool = session.items.value.lastOrNull { it is UiItem.Tool && it.output == null } as? UiItem.Tool
        if (tool != null) return describe(tool.name, tool.args)
        return session.status.value.replace(Regex("\\s*\\(passo \\d+\\)"), "").ifBlank { "Pensando…" }
    }

    private fun show(mood: Mood, text: String) {
        val accent = when (mood) {
            Mood.Working -> Color.parseColor("#0A84FF")
            Mood.Waiting -> Color.parseColor("#FF9F0A")
            Mood.Done -> Color.parseColor("#30D158")
            Mood.Error -> Color.parseColor("#FF453A")
        }
        pill.setStroke(dp(1.5f), ColorUtils.setAlphaComponent(accent, 200))
        bit.mood = when (mood) {
            Mood.Working -> BitView.Mood.Working
            Mood.Waiting, Mood.Error -> BitView.Mood.Waiting
            Mood.Done -> BitView.Mood.Happy
        }
        label.text = text
        root.contentDescription = "Digit: $text"
        attach()
    }

    private fun attach() {
        if (attached) return
        runCatching { wm.addView(root, params) }.onSuccess {
            attached = true
            root.scaleX = 0.6f; root.scaleY = 0.6f; root.alpha = 0f
            root.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(260).setInterpolator(DecelerateInterpolator(1.6f)).start()
        }
    }

    private fun detach() {
        if (!attached) return
        attached = false
        runCatching { wm.removeView(root) }
    }

    /** Screen bounds of the island, or null when it is not on screen. */
    private fun bounds(): Rect? {
        if (!attached || root.visibility != View.VISIBLE || root.width == 0) return null
        val loc = IntArray(2).also { root.getLocationOnScreen(it) }
        return Rect(loc[0], loc[1], loc[0] + root.width, loc[1] + root.height).apply { inset(-dp(8f), -dp(8f)) }
    }

    /** Hides the island while [block] runs, so screenshots never include it. */
    suspend fun <T> hiddenDuring(block: suspend () -> T): T {
        val wasShown = withContext(Dispatchers.Main) { (attached && root.visibility == View.VISIBLE).also { if (it) root.visibility = View.INVISIBLE } }
        if (wasShown) delay(80)
        try {
            return block()
        } finally {
            if (wasShown) withContext(Dispatchers.Main) { root.visibility = View.VISIBLE }
        }
    }

    /** Steps out of the way (and stops catching touches) when a gesture lands on it. */
    suspend fun <T> clearOf(points: List<Pair<Int, Int>>, block: suspend () -> T): T {
        val hit = withContext(Dispatchers.Main) { bounds()?.let { r -> points.any { (x, y) -> r.contains(x, y) } } == true }
        if (!hit) return block()
        withContext(Dispatchers.Main) {
            root.visibility = View.GONE
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            if (attached) runCatching { wm.updateViewLayout(root, params) }
        }
        delay(60)
        try {
            return block()
        } finally {
            withContext(Dispatchers.Main) {
                root.visibility = View.VISIBLE
                params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                if (attached) runCatching { wm.updateViewLayout(root, params) }
            }
        }
    }

    private fun openApp() {
        service.startActivity(
            Intent(service, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
        )
    }

    private fun chip(text: String, bg: Int, fg: Int, onClick: () -> Unit) = TextView(service).apply {
        this.text = text
        setTextColor(fg)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        background = GradientDrawable().apply { cornerRadius = dp(14f).toFloat(); setColor(bg) }
        setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30f)).apply { marginStart = dp(6f) }
        gravity = Gravity.CENTER
        setOnClickListener { onClick() }
    }

    private fun stopButton() = View(service).apply {
        contentDescription = "Parar o Digit"
        background = object : android.graphics.drawable.Drawable() {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            override fun draw(canvas: Canvas) {
                val b = bounds
                paint.color = Color.parseColor("#3A3A3C")
                canvas.drawCircle(b.exactCenterX(), b.exactCenterY(), b.width() / 2f, paint)
                paint.color = Color.WHITE
                val s = b.width() * 0.2f
                canvas.drawRoundRect(RectF(b.exactCenterX() - s, b.exactCenterY() - s, b.exactCenterX() + s, b.exactCenterY() + s), s * 0.3f, s * 0.3f, paint)
            }
            override fun setAlpha(alpha: Int) = Unit
            override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) = Unit
            @Deprecated("Deprecated in Java")
            override fun getOpacity() = PixelFormat.TRANSLUCENT
        }
        layoutParams = LinearLayout.LayoutParams(dp(28f), dp(28f)).apply { marginStart = dp(6f) }
        setOnClickListener { session.stop() }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        private fun arg(args: String, key: String): String? = runCatching {
            (json.parseToJsonElement(args).jsonObject[key] as? JsonPrimitive)?.contentOrNull
        }.getOrNull()

        fun friendlyTool(name: String) = when (name) {
            "shell" -> "rodar um comando"
            "http_request" -> "chamar uma API"
            "open_url" -> "abrir o link"
            "press_key" -> "usar uma tecla do sistema"
            else -> name.replace('_', ' ')
        }

        /** What the agent is doing right now, in plain Portuguese. */
        fun describe(name: String, args: String): String = when (name) {
            "open_app" -> "Abrindo ${arg(args, "app") ?: "app"}"
            "read_screen" -> "Lendo a tela"
            "screenshot" -> "Olhando a tela"
            "tap_element", "tap", "find_and_tap" -> arg(args, "text")?.let { "Tocando em “$it”" } ?: "Tocando"
            "type_text" -> "Digitando"
            "swipe", "scroll" -> "Rolando"
            "wait", "wait_for_text" -> "Esperando a tela"
            "press_key" -> "Apertando ${arg(args, "key") ?: "tecla"}"
            "web_search" -> "Pesquisando ${arg(args, "query").orEmpty()}".trim()
            "fetch_url", "browser_open" -> "Abrindo a página"
            "open_url" -> "Abrindo o link"
            "ask_user" -> "Perguntando para você"
            else -> if (name.startsWith("browser_")) "Navegando" else "Trabalhando"
        }
    }
}

/** Bit, the hooded kitten from the Dynamic Island (same 24×24 shapes); the hoodie takes the agent's colour. */
private class BitView(context: Context) : View(context) {
    enum class Mood { Working, Waiting, Happy }

    var mood: Mood = Mood.Working
        set(value) {
            if (field == value) return
            field = value
            restartHop()
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private var hop = 0f
    private var animator: ValueAnimator? = null

    private fun hoodie() = when (mood) {
        Mood.Working -> ColorUtils.blendARGB(SHADE, Color.parseColor("#0A84FF"), 0.42f)
        Mood.Waiting -> ColorUtils.blendARGB(SHADE, Color.parseColor("#FF9F0A"), 0.42f)
        Mood.Happy -> ColorUtils.blendARGB(SHADE, Color.parseColor("#30D158"), 0.42f)
    }

    private fun restartHop() {
        animator?.cancel()
        if (!isAttachedToWindow) return
        val waiting = mood == Mood.Waiting
        animator = ValueAnimator.ofFloat(0f, if (waiting) -2.2f else -0.6f).apply {
            duration = if (waiting) 420 else 900
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { hop = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); restartHop() }
    override fun onDetachedFromWindow() { animator?.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        val s = minOf(width, height) / 24f
        canvas.save()
        canvas.scale(s, s)
        canvas.translate(0f, hop)
        val hood = hoodie()
        fill(canvas, BODY, hood)
        line(canvas, STRINGS, Color.argb(217, 255, 255, 255), 0.55f)
        fill(canvas, EARS, hood)
        line(canvas, EARS, hood, 1.4f)
        fill(canvas, INNER_EARS, PINK)
        fill(canvas, HOOD, hood)
        line(canvas, HOOD, RIM, 0.45f)
        fill(canvas, FACE_SHAPE, FACE)
        line(canvas, FACE_SHAPE, RIM, 0.35f)
        paint.color = ColorUtils.setAlphaComponent(PINK, 115)
        canvas.drawOval(5.6f, 16.2f, 7.8f, 17.4f, paint)
        canvas.drawOval(16.2f, 16.2f, 18.4f, 17.4f, paint)
        if (mood == Mood.Happy) {
            line(canvas, HAPPY_EYES, Color.WHITE, 1.4f)
        } else {
            val grow = if (mood == Mood.Waiting) 1.15f else 1f
            for (x in floatArrayOf(8.25f, 15.75f)) {
                val inward = if (x < 12) 0.35f else -0.35f
                val w = 4.2f * grow
                val h = 4.8f * grow
                paint.color = Color.WHITE
                canvas.drawOval(x - w / 2, 13.6f - h / 2, x + w / 2, 13.6f + h / 2, paint)
                paint.color = INK
                canvas.drawOval(x - 1.05f + inward, 12.5f, x + 1.05f + inward, 15.2f, paint)
                paint.color = Color.WHITE
                canvas.drawOval(x - 0.6f + inward, 12.75f, x + 0.3f + inward, 13.65f, paint)
            }
        }
        fill(canvas, NOSE, PINK)
        line(canvas, MOUTH, RIM, 0.55f)
        canvas.restore()
    }

    private fun fill(canvas: Canvas, path: Path, color: Int) {
        paint.color = color
        canvas.drawPath(path, paint)
    }

    private fun line(canvas: Canvas, path: Path, color: Int, width: Float) {
        stroke.color = color
        stroke.strokeWidth = width
        canvas.drawPath(path, stroke)
    }

    private companion object {
        val SHADE = Color.parseColor("#22262B")
        val FACE = Color.parseColor("#1F2328")
        val RIM = Color.parseColor("#5A636E")
        val PINK = Color.parseColor("#FF8FA3")
        val INK = Color.parseColor("#1C1C1E")
        fun p(d: String): Path = PathParser.createPathFromPathData(d)
        val BODY = p("M6.2,18.6 C6.2,21.8 8.2,23.6 12,23.6 C15.8,23.6 17.8,21.8 17.8,18.6 Z")
        val STRINGS = p("M10.7,18.8 L10.5,21 M13.3,18.8 L13.5,21")
        val EARS = p("M3.6,10.4 L4.6,2.2 L10.4,6.4 Z M20.4,10.4 L19.4,2.2 L13.6,6.4 Z")
        val INNER_EARS = p("M5.4,4.6 L6.1,8 L8.4,6.4 Z M18.6,4.6 L17.9,8 L15.6,6.4 Z")
        val HOOD = p("M12,4.4 C18.5,4.4 21.6,8.5 21.6,13.2 C21.6,17.7 17.7,20.2 12,20.2 C6.3,20.2 2.4,17.7 2.4,13.2 C2.4,8.5 5.5,4.4 12,4.4 Z")
        val FACE_SHAPE = p("M12,7.3 C16.9,7.3 19.2,10.1 19.2,13.4 C19.2,16.7 16.3,18.6 12,18.6 C7.7,18.6 4.8,16.7 4.8,13.4 C4.8,10.1 7.1,7.3 12,7.3 Z")
        val NOSE = p("M11.35,15.95 L12.65,15.95 L12,16.7 Z")
        val MOUTH = p("M10.9,17.1 Q11.45,17.7 12,17.1 Q12.55,17.7 13.1,17.1")
        val HAPPY_EYES = p("M6.8,14.4 Q8.25,12.1 9.7,14.4 M14.3,14.4 Q15.75,12.1 17.2,14.4")
    }
}
