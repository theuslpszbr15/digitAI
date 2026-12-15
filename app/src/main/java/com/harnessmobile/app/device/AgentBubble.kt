package com.harnessmobile.app.device

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import com.harnessmobile.app.agent.AgentSession
import com.harnessmobile.app.agent.ApprovalRequest
import com.harnessmobile.app.agent.PlanRequest
import com.harnessmobile.app.agent.QuestionRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The bubble that follows the agent into other apps: a touch ring at the edge of the screen and, when the agent needs
 * the user, a card with the decision right there (Permitir/Negar, the question's options, the plan), so nobody has to
 * go back to Digit mid-task. It is an accessibility overlay, so it needs no extra permission, and the service hides it
 * from the agent: the model can neither read nor tap it.
 */
class AgentBubble(
    private val service: HarnessAccessibilityService,
    private val session: AgentSession,
    private val settings: com.harnessmobile.app.data.SettingsRepository,
) {
    private data class Snapshot(
        val running: Boolean, val status: String, val approval: ApprovalRequest?, val question: QuestionRequest?, val plan: PlanRequest?,
        val call: com.harnessmobile.app.llm.ToolCall? = null, val outcome: com.harnessmobile.app.agent.RunOutcome? = null,
        val intent: String? = null,
    )

    private val wm = service.getSystemService(WindowManager::class.java)
    private val scope = MainScope()
    private val density = service.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()
    private val foreground = MutableStateFlow<String?>(null)
    /** How the last run ended, kept on screen for a few seconds after it stops (a limit hit must not just vanish). */
    private val shownOutcome = MutableStateFlow<com.harnessmobile.app.agent.RunOutcome?>(null)
    private var pill: TextView? = null

    private var root: LinearLayout? = null
    private var card: LinearLayout? = null
    private var ring: RingView? = null
    private var expanded = false
    private var lastAttention: Long? = null
    private var state: Snapshot? = null
    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.END
        x = dp(8)
        y = (service.resources.displayMetrics.heightPixels * settings.settings.value.bubbleY.coerceIn(0.05f, 0.85f)).toInt()
    }

    val isShowing get() = root != null

    /** Ring color and size chosen in Agente › Bolha; a change rebuilds the bubble. */
    private var live = LIVE
    private var ringDp = 60
    private var styleKey = ""

    private fun applyStyle() {
        val s = settings.settings.value
        val key = "${s.bubbleColor}|${s.bubbleSize}"
        if (key == styleKey) return
        styleKey = key
        live = BubbleStyle.color(s.bubbleColor) ?: LIVE
        ringDp = BubbleStyle.sizeDp(s.bubbleSize)
        if (root != null) remove()
    }

    fun start() {
        scope.launch {
            combine(session.running, session.status, session.pendingApproval, session.question, session.plan) { r, s, a, q, p -> Snapshot(r, s, a, q, p) }
                .combine(session.currentCall) { v, c -> v.copy(call = c) }
                .combine(session.intent) { v, i -> v.copy(intent = i) }
                .combine(shownOutcome) { v, o -> v.copy(outcome = o) }
                .combine(foreground) { v, fg -> v to fg }
                .combine(settings.settings) { (v, fg), s -> Triple(v, fg, s.bubbleEnabled) }
                .collect { (v, fg, on) -> applyStyle(); render(v, if (on) fg else null) }
        }
        // The ring fills with the tokens this run spent, out of the limit in Agente.
        scope.launch {
            session.tokens.collect { used ->
                val limit = session.tokenLimit
                ring?.let { r ->
                    r.usage = if (limit > 0) used.toFloat() / limit else null
                    r.contentDescription = if (limit > 0) "Digit trabalhando · ${used * 100L / limit}% dos tokens" else "Digit trabalhando"
                }
                if (settings.settings.value.bubbleShows.any { it != "acao" }) state?.let { updatePill(it) }
            }
        }
        // Which app is in front decides whether the bubble shows: never on top of Digit itself.
        scope.launch {
            while (isActive) {
                if (session.running.value || shownOutcome.value != null) foreground.value = runCatching { service.foregroundPackage() }.getOrNull()
                else foreground.value = null
                delay(600)
            }
        }
        // The end of a run stays for 12 s (or until dismissed) when the user is in another app.
        scope.launch {
            session.outcome.collect { o ->
                if (o == null) return@collect
                val fg = foreground.value
                if (fg == null || fg == service.packageName || !settings.settings.value.bubbleEnabled) return@collect
                shownOutcome.value = o
                expanded = true
                launch { delay(12_000); if (shownOutcome.value?.id == o.id) { shownOutcome.value = null; expanded = false } }
            }
        }
    }

    fun stop() {
        scope.cancel()
        remove()
    }

    /** Runs [block] with the bubble invisible (screenshots must show only the real screen). */
    suspend fun <T> hidden(block: suspend () -> T): T {
        val view = root ?: return block()
        withContext(Dispatchers.Main) { view.visibility = View.INVISIBLE }
        delay(60)
        return try { block() } finally { withContext(Dispatchers.Main) { root?.visibility = View.VISIBLE } }
    }

    /** Runs [block] with touches passing through the bubble, so a gesture under it reaches the app below. */
    suspend fun <T> untouchable(block: suspend () -> T): T {
        val view = root ?: return block()
        withContext(Dispatchers.Main) {
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            runCatching { wm.updateViewLayout(view, params) }
        }
        return try {
            block()
        } finally {
            withContext(Dispatchers.Main) {
                params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                root?.let { runCatching { wm.updateViewLayout(it, params) } }
            }
        }
    }

    private fun render(v: Snapshot, fg: String?) {
        state = v
        val show = (v.running || v.outcome != null) && fg != null && fg != service.packageName
        if (!show) { remove(); expanded = false; return }
        if (root == null) add()
        updatePill(v)
        val attentionId = v.approval?.id ?: v.question?.id ?: v.plan?.id
        if (attentionId != null && attentionId != lastAttention) root?.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        lastAttention = attentionId
        ring?.attention = attentionId != null || v.outcome?.kind in setOf("stopped", "error")
        ring?.finished = !v.running && v.outcome != null
        fillCard(v, attentionId != null || expanded)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun add() {
        val ctx: Context = service
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val c = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = rounded(CARD, dp(16), stroke = LINE)
            elevation = dp(8).toFloat()
            visibility = View.GONE
        }
        val r = RingView(ctx).apply { elevation = dp(8).toFloat() }
        // What the agent is doing, in words, beside the ring while the card is closed.
        val label = TextView(ctx).apply {
            setTextColor(TXT); textSize = 12f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(190)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = rounded(CARD, dp(12), stroke = LINE)
            elevation = dp(6).toFloat()
            setOnClickListener { expanded = true; state?.let { fillCard(it, true); updatePill(it) } }
        }
        box.addView(label, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
        pill = label
        box.addView(c, LinearLayout.LayoutParams(dp(272), LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
        box.addView(r, LinearLayout.LayoutParams(dp(ringDp), dp(ringDp)))

        // Tap the ring to open or close the card; drag it up and down along the edge.
        var downY = 0f
        var startY = 0
        var dragged = false
        r.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downY = e.rawY; startY = params.y; dragged = false; true }
                MotionEvent.ACTION_MOVE -> {
                    val dy = e.rawY - downY
                    if (dragged || kotlin.math.abs(dy) > dp(8)) {
                        dragged = true
                        params.y = (startY + dy).toInt().coerceAtLeast(dp(24))
                        runCatching { wm.updateViewLayout(box, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (dragged) {
                        // Remember where the user left it, so it does not cover the same button next time.
                        val frac = params.y.toFloat() / service.resources.displayMetrics.heightPixels
                        settings.update { s -> s.copy(bubbleY = frac.coerceIn(0.05f, 0.85f)) }
                    }
                    if (!dragged) {
                        expanded = !expanded
                        if (!expanded && state?.outcome != null) shownOutcome.value = null
                        state?.let { fillCard(it, it.approval != null || it.question != null || it.plan != null || expanded); updatePill(it) }
                    }
                    true
                }
                else -> false
            }
        }
        runCatching { wm.addView(box, params) }.onFailure { android.util.Log.w(TAG, "addView falhou", it); return }
        root = box; card = c; ring = r
        session.tokenLimit.takeIf { it > 0 }?.let { r.usage = session.tokens.value.toFloat() / it }
        box.alpha = 0f; box.translationX = dp(24).toFloat()
        box.animate().alpha(1f).translationX(0f).setDuration(220).setInterpolator(EASE).start()
    }

    private fun remove() {
        root?.let { runCatching { wm.removeView(it) } }
        ring?.stopPulse()
        root = null; card = null; ring = null; pill = null; lastAttention = null
    }

    private fun fillCard(v: Snapshot, open: Boolean) {
        val c = card ?: return
        // The window does not grow by itself from the ball to ball + card: size it explicitly.
        val width = if (open) dp(272 + 8 + ringDp) else WindowManager.LayoutParams.WRAP_CONTENT
        if (params.width != width) { params.width = width; root?.let { runCatching { wm.updateViewLayout(it, params) } } }
        if (!open) { c.visibility = View.GONE; return }
        c.removeAllViews()
        when {
            v.approval != null -> {
                val a = v.approval
                c.addView(title(if (a.risk == "HIGH") "Ação sensível · ${a.toolName}" else "Permitir ${a.toolName}?"))
                // Everything the in-app card shows: what will be sent or tapped, the form fields, and the masked screen.
                c.addView(fullDetail(a.summary.ifBlank { a.toolName } + (if (a.reason.isNotBlank()) "\n\n${a.reason}" else "")))
                screenshot(a.image)?.let { c.addView(it) }
                c.addView(buttons(
                    "Agora não" to { session.resolveApproval(a.id, false) },
                    "Permitir" to { session.resolveApproval(a.id, true) },
                ))
                if (a.canAlways) c.addView(buttons("Sempre neste app" to { session.resolveApproval(a.id, true, always = true) }, primaryLast = false))
            }
            v.question != null -> {
                val q = v.question
                c.addView(title("O Digit pergunta"))
                c.addView(detail(q.question, 4))
                if (q.options.isEmpty()) c.addView(buttons("Responder no Digit" to ::openApp))
                else q.options.take(4).chunked(2).forEach { row ->
                    c.addView(buttons(*row.map { opt -> opt to { session.answerQuestion(q.id, opt) } }.toTypedArray(), primaryLast = false))
                }
            }
            v.plan != null -> {
                val p = v.plan
                c.addView(title("Plano com ${p.steps.size} passos"))
                c.addView(detail(p.steps.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("\n"), 5))
                c.addView(buttons(
                    "Cancelar" to { session.decidePlan(p.id, "cancel") },
                    "Aprovar" to { session.decidePlan(p.id, "all") },
                ))
            }
            !v.running && v.outcome != null -> {
                val o = v.outcome
                c.addView(title(when (o.kind) {
                    "done" -> "Concluído"
                    "stopped" -> "Parei: limite atingido"
                    "error" -> "Deu erro"
                    else -> "Parado"
                }))
                c.addView(fullDetail(o.text))
                c.addView(buttons("Fechar" to { shownOutcome.value = null; expanded = false }, "Abrir Digit" to { shownOutcome.value = null; openApp() }))
            }
            else -> {
                c.addView(title(v.call?.let(::describe) ?: humanStatus(v.status)))
                c.addView(detail(if (session.paused.value) "Pausado. Toque em Retomar para continuar." else "O Digit está agindo neste app. Toque no anel para esconder.", 2))
                c.addView(buttons(
                    (if (session.paused.value) "Retomar" else "Pausar") to { session.pause(!session.paused.value); state?.let { fillCard(it, true) } },
                    "Parar" to { session.stop() },
                ))
                c.addView(buttons("Abrir Digit" to ::openApp, primaryLast = false))
            }
        }
        if (c.visibility != View.VISIBLE) {
            c.visibility = View.VISIBLE
            c.alpha = 0f; c.scaleX = 0.96f; c.scaleY = 0.96f; c.pivotX = c.width.toFloat()
            c.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).setInterpolator(EASE).start()
        }
    }

    private fun updatePill(v: Snapshot) {
        val p = pill ?: return
        val cardOpen = card?.visibility == View.VISIBLE
        val text = when {
            !v.running && v.outcome != null -> null
            v.approval != null -> "Precisa de você: ${v.approval.toolName}"
            v.question != null -> "Tem uma pergunta"
            session.paused.value -> "Pausado"
            // What it is doing in the user's words ("Desenhando as estrelas"); the bare action only when it said nothing.
            v.intent != null -> v.intent
            v.call != null -> describe(v.call)
            else -> humanStatus(v.status)
        }?.let { base ->
            val s = settings.settings.value
            val shows = s.bubbleShows
            val action = if ("acao" in shows || shows.isEmpty()) base else null
            val extra = BubbleStyle.extras(
                shows, session.tokens.value, session.tokenLimit, session.currentStep, s.maxSteps,
                foreground.value?.let { pkg -> runCatching { service.packageManager.getApplicationLabel(service.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrNull() },
            )
            listOfNotNull(action, extra).joinToString("\n").ifBlank { base }
        }
        p.text = text.orEmpty()
        p.visibility = if (text == null || cardOpen) View.GONE else View.VISIBLE
    }

    /** "Digitando “oi” ", "Abrindo WhatsApp", "Tocando em #4": the action in words, with what it acts on. */
    private fun describe(call: com.harnessmobile.app.llm.ToolCall): String {
        val a = call.arguments
        fun s(k: String) = (a[k] as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
        val label = TOOL_LABELS[call.name] ?: call.name.replace('_', ' ').replaceFirstChar { it.uppercase() }
        if (call.name == "type_text") return "$label ${typedPreview(s("text").orEmpty(), s("index")?.toIntOrNull())}"
        val what = s("text")?.let { "“${it.take(40)}”" } ?: s("app") ?: s("url")?.removePrefix("https://")?.take(40) ?: s("query")?.let { "“${it.take(40)}”" }
            ?: s("command")?.take(40) ?: s("index")?.let { "#$it" } ?: s("direction")
        return if (what != null) "$label $what" else label
    }

    /** The pill is on screen for anyone (and screen recorders) to see: passwords, CPF and cards never show in it. */
    private fun typedPreview(text: String, index: Int?): String {
        val password = runCatching { service.isPasswordTarget(index) }.getOrDefault(false)
        if (password || com.harnessmobile.app.tools.SensitiveData.looksSensitive(text)) return "dado sensível (${text.length} caracteres)"
        return "“${com.harnessmobile.app.tools.SensitiveData.mask(text).take(40)}”"
    }

    private fun openApp() {
        service.packageManager.getLaunchIntentForPackage(service.packageName)?.let {
            service.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        }
    }

    /** The whole text, scrollable, never cut to a few lines: approving without seeing it must not be the default. */
    private fun fullDetail(text: String) = android.widget.ScrollView(service).apply {
        isVerticalScrollBarEnabled = true
        addView(TextView(service).apply {
            this.text = text
            setTextColor(SUB); textSize = 13f
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(4), 0, dp(10))
        })
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        post { if (height > dp(180)) layoutParams = layoutParams.apply { height = dp(180) } }
    }

    /** The masked screen at the moment of asking (same capture as the in-app card), or null while it is not ready. */
    private fun screenshot(dataUrl: String?): View? {
        val b64 = dataUrl?.substringAfter("base64,", "")?.takeIf { it.isNotEmpty() } ?: return null
        val bytes = runCatching { android.util.Base64.decode(b64, android.util.Base64.DEFAULT) }.getOrNull() ?: return null
        val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        return android.widget.ImageView(service).apply {
            setImageBitmap(bmp)
            adjustViewBounds = true
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            contentDescription = "Tela no momento do pedido (dados sensíveis tampados)"
            clipToOutline = true
            background = rounded(BG, dp(10))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(200)).apply { bottomMargin = dp(10) }
        }
    }

    private fun title(text: String) = TextView(service).apply {
        this.text = text
        setTextColor(TXT); textSize = 14f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun detail(text: String, lines: Int) = TextView(service).apply {
        this.text = text
        setTextColor(SUB); textSize = 13f; maxLines = lines; ellipsize = TextUtils.TruncateAt.END
        setPadding(0, dp(4), 0, dp(10))
    }

    private fun buttons(vararg items: Pair<String, () -> Unit>, primaryLast: Boolean = true) = LinearLayout(service).apply {
        orientation = LinearLayout.HORIZONTAL
        items.forEachIndexed { i, (label, action) ->
            val primary = primaryLast && i == items.lastIndex && items.size > 1
            val b = TextView(service).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 13f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(if (primary) INK else TXT)
                background = if (primary) rounded(LIVE, dp(10)) else rounded(Color.TRANSPARENT, dp(10), stroke = LINE)
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(8), 0, dp(8), 0)
                setOnClickListener { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); action() }
                setOnTouchListener { view, e ->
                    when (e.action) {
                        MotionEvent.ACTION_DOWN -> view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(90).start()
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> view.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                    }
                    false
                }
            }
            addView(b, LinearLayout.LayoutParams(0, dp(36), 1f).apply { if (i > 0) marginStart = dp(8) })
        }
        setPadding(0, dp(2), 0, dp(2))
    }

    private fun rounded(color: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color); cornerRadius = radius.toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun humanStatus(s: String): String = when {
        s.isBlank() || s.startsWith("Pensando") -> "Pensando no próximo passo"
        s.startsWith("Executando ") -> TOOL_LABELS[s.removePrefix("Executando ").substringBefore('…').trim()] ?: "Agindo"
        else -> s.removeSuffix("…")
    }

    /** Digit's app icon in a round badge, with a ring spreading around it: orange while it acts, amber when it needs you. */
    private inner class RingView(ctx: Context) : View(ctx) {
        private val icon = runCatching { ctx.packageManager.getApplicationIcon(ctx.packageName) }.getOrNull()
        private val clip = android.graphics.Path()
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = CARD }
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * density }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        private val wave = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * density }
        private var phase = 0f
        private val pulse = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1600; interpolator = EASE; repeatCount = ValueAnimator.INFINITE
            addUpdateListener { phase = it.animatedValue as Float; invalidate() }
        }
        var attention = false
            set(value) { field = value; invalidate() }
        /** The run is over: the ring stops pulsing. */
        var finished = false
            set(value) { field = value; if (value) pulse.pause() else pulse.resume(); invalidate() }

        /** Share of the token limit spent by this run (0..1), or null when there is no limit: then the plain ring shows. */
        var usage: Float? = null
            set(value) {
                field = value
                val target = value?.coerceIn(0f, 1f) ?: 0f
                usageAnim?.cancel()
                usageAnim = ValueAnimator.ofFloat(shown, target).apply {
                    duration = 600; interpolator = EASE
                    addUpdateListener { shown = it.animatedValue as Float; invalidate() }
                    start()
                }
            }
        private var shown = 0f
        private var usageAnim: ValueAnimator? = null
        private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f * density; color = Color.argb(60, 255, 240, 220) }
        private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f * density; strokeCap = Paint.Cap.ROUND }
        private val arcBox = android.graphics.RectF()

        init { pulse.start(); contentDescription = "Digit trabalhando" }

        fun stopPulse() = pulse.cancel()

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f; val cy = height / 2f
            val accent = if (attention) AMBER else live
            // A wave spreads from the badge's edge, like a finger on glass.
            val badge = width / 2f - 6 * density
            wave.color = accent; wave.alpha = ((1f - phase) * 220).toInt()
            canvas.drawCircle(cx, cy, badge + phase * 5 * density, wave)
            canvas.drawCircle(cx, cy, badge, fill)
            if (icon != null) {
                clip.reset(); clip.addCircle(cx, cy, badge, android.graphics.Path.Direction.CW)
                canvas.save(); canvas.clipPath(clip)
                icon.setBounds((cx - badge).toInt(), (cy - badge).toInt(), (cx + badge).toInt(), (cy + badge).toInt())
                icon.draw(canvas)
                canvas.restore()
            }
            if (usage == null) {
                stroke.color = accent
                canvas.drawCircle(cx, cy, badge, stroke)
            } else {
                // Token meter: a faint track and an arc from the top, clockwise; orange, amber past 75%, red past 90%.
                arcBox.set(cx - badge, cy - badge, cx + badge, cy + badge)
                canvas.drawCircle(cx, cy, badge, track)
                arc.color = when {
                    attention -> AMBER
                    shown >= 0.9f -> RED
                    shown >= 0.75f -> AMBER
                    else -> live
                }
                if (shown > 0.005f) canvas.drawArc(arcBox, -90f, 360f * shown, false, arc)
            }
            // Small status dot on the badge: orange working, amber waiting for you.
            dot.color = accent
            canvas.drawCircle(cx + badge * 0.7f, cy - badge * 0.7f, 5 * density, fill)
            canvas.drawCircle(cx + badge * 0.7f, cy - badge * 0.7f, 3.5f * density, dot)
        }
    }

    private companion object {
        val BG = Color.parseColor("#212121")
        val CARD = Color.parseColor("#2F2F2F")
        val TXT = Color.parseColor("#ECECEC")
        val SUB = Color.parseColor("#B4B4B4")
        val LINE = Color.argb(33, 255, 255, 255)
        val INK = Color.parseColor("#0B1D3A")
        val LIVE = Color.parseColor("#8AB4FF")
        val AMBER = Color.parseColor("#F2B33D")
        val RED = Color.parseColor("#FF6B5E")
        val EASE = PathInterpolator(0.22f, 1f, 0.36f, 1f)
        const val TAG = "AgentBubble"
        val TOOL_LABELS = mapOf(
            "read_screen" to "Lendo a tela", "screenshot" to "Olhando a tela", "tap_element" to "Tocando", "tap" to "Tocando",
            "find_and_tap" to "Tocando", "type_text" to "Digitando", "swipe" to "Deslizando", "scroll" to "Rolando",
            "open_app" to "Abrindo", "press_key" to "Botão do sistema", "wait" to "Aguardando", "wait_for_text" to "Esperando",
            "swipe_on" to "Deslizando", "open_url" to "Abrindo", "web_search" to "Pesquisando", "fetch_url" to "Lendo",
            "browser_open" to "Navegando em", "browser_click" to "Clicando em", "browser_type" to "Preenchendo", "http_request" to "Chamando",
            "shell" to "Terminal:", "flashlight" to "Lanterna", "volume" to "Volume", "close_app" to "Fechando", "list_apps" to "Listando apps",
            "todo" to "Anotando passo", "ask_user" to "Perguntando", "memory_save" to "Lembrando", "clipboard" to "Área de transferência",
        )
    }
}

suspend fun <T> AgentBubble?.hiddenWhile(block: suspend () -> T): T = this?.hidden(block) ?: block()
suspend fun <T> AgentBubble?.passThrough(@Suppress("UNUSED_PARAMETER") millis: Long, block: suspend () -> T): T = this?.untouchable(block) ?: block()

/** Choices of Agente › Bolha, kept apart from the view so they can be tested. */
object BubbleStyle {
    val COLORS = listOf("#8AB4FF", "#ECECEC", "#F2B33D", "#C58AF9", "#F472B6")

    fun color(hex: String): Int? = runCatching { Color.parseColor(hex) }.getOrNull()

    fun sizeDp(size: String) = when (size.uppercase()) { "P" -> 48; "G" -> 72; else -> 60 }

    /** Second line beside the ring: "12 mil tokens · 34%", "passo 3 de 30", the app in front. */
    fun extras(shows: List<String>, tokens: Int, limit: Int, step: Int, maxSteps: Int, app: String?): String? = buildList {
        if ("tokens" in shows && tokens > 0) add(formatTokens(tokens) + if (limit > 0) " · ${tokens * 100L / limit}%" else "")
        if ("passo" in shows && step > 0) add("passo $step de $maxSteps")
        if ("app" in shows && !app.isNullOrBlank()) add(app)
    }.joinToString(" · ").ifBlank { null }

    fun formatTokens(n: Int): String = when {
        n >= 1_000_000 -> "%.1f mi tokens".format(java.util.Locale("pt", "BR"), n / 1_000_000.0)
        n >= 1_000 -> "${n / 1_000} mil tokens"
        else -> "$n tokens"
    }
}
