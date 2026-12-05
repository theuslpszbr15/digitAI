package com.harnessmobile.app.device

import android.accessibilityservice.AccessibilityService
import android.animation.LayoutTransition
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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
    private val mark = MarkView(service)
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
        addView(mark, LinearLayout.LayoutParams(dp(22f), dp(22f)))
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
        mark.accent = accent
        mark.fast = mood == Mood.Waiting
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

/** Digit's mark: a ring with a dot that breathes in the island's colour (blue, orange, green or red). */
private class MarkView(context: Context) : View(context) {
    var accent: Int = Color.parseColor("#0A84FF")
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }
    var fast = false
        set(value) {
            if (field == value) return
            field = value
            restart()
        }

    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private var pulse = 1f
    private var animator: ValueAnimator? = null

    private fun restart() {
        animator?.cancel()
        if (!isAttachedToWindow) return
        animator = ValueAnimator.ofFloat(1f, 0.72f).apply {
            duration = if (fast) 450 else 1400
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { pulse = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); restart() }
    override fun onDetachedFromWindow() { animator?.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        val r = minOf(width, height) / 2f
        val cx = width / 2f
        val cy = height / 2f
        ring.strokeWidth = r * 0.14f
        canvas.drawCircle(cx, cy, r - ring.strokeWidth, ring)
        dot.color = accent
        dot.setShadowLayer(r * 0.5f, 0f, 0f, ColorUtils.setAlphaComponent(accent, 160))
        canvas.drawCircle(cx, cy, r * 0.38f * pulse, dot)
    }
}
