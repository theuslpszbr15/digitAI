package com.harnessmobile.app.device

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import com.harnessmobile.app.HarnessApp
import com.harnessmobile.app.agent.TeachRecorder
import com.harnessmobile.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

private fun overlayParams(full: Boolean) = WindowManager.LayoutParams(
    if (full) WindowManager.LayoutParams.MATCH_PARENT else WindowManager.LayoutParams.WRAP_CONTENT,
    if (full) WindowManager.LayoutParams.MATCH_PARENT else WindowManager.LayoutParams.WRAP_CONTENT,
    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
    PixelFormat.TRANSLUCENT,
)

private fun pillBackground(context: Context, color: Int) = GradientDrawable().apply {
    cornerRadius = context.dp(20).toFloat(); setColor(color)
}

/** Opens Digit with a short notice (or a circled picture) from the accessibility service. */
internal fun openDigit(context: Context, notice: String? = null, circle: File? = null) {
    val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    notice?.let { intent.putExtra(MainActivity.EXTRA_NOTICE, it) }
    circle?.let { intent.putExtra(MainActivity.EXTRA_CIRCLE, it.absolutePath) }
    context.startActivity(intent)
}

/**
 * "Me ensina fazendo": while on, clicks and typing in the app the user opens are recorded by label, and a small pill
 * at the top offers Salvar / Cancelar. Click and text events are only subscribed during a recording.
 */
internal class TeachController(private val service: HarnessAccessibilityService) {
    @Volatile var recorder: TeachRecorder? = null; private set
    private var pill: View? = null
    private var savedTypes = 0
    private var currentPkg: String? = null
    private val wm get() = service.getSystemService(WindowManager::class.java)

    val active get() = recorder != null

    fun start(): Boolean {
        if (recorder != null) return true
        recorder = TeachRecorder()
        currentPkg = null
        service.serviceInfo = service.serviceInfo.also {
            savedTypes = it.eventTypes
            it.eventTypes = it.eventTypes or AccessibilityEvent.TYPE_VIEW_CLICKED or AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
        }
        showPill()
        service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        return true
    }

    fun onEvent(e: AccessibilityEvent) {
        val rec = recorder ?: return
        val pkg = e.packageName?.toString() ?: return
        if (pkg == service.packageName) return
        when (e.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                // Only real apps (with a launcher entry): the shade, keyboards and the home screen are not part of the path.
                if (pkg == currentPkg || service.packageManager.getLaunchIntentForPackage(pkg) == null) return
                val label = runCatching { service.packageManager.getApplicationLabel(service.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrNull() ?: return
                currentPkg = pkg
                rec.appOpened(label)
            }
            AccessibilityEvent.TYPE_VIEW_CLICKED -> if (pkg == currentPkg) rec.clicked(labelOf(e))
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> if (pkg == currentPkg) {
                val src = e.source
                val field = src?.hintText?.toString() ?: src?.contentDescription?.toString()
                rec.typed(field, e.text.joinToString(""), e.isPassword || src?.isPassword == true)
            }
        }
    }

    private fun labelOf(e: AccessibilityEvent): String? {
        e.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { return it }
        e.text.joinToString(" ").takeIf { it.isNotBlank() }?.let { return it }
        val src = e.source ?: return null
        fun find(n: AccessibilityNodeInfo, depth: Int): String? {
            (n.text ?: n.contentDescription)?.toString()?.takeIf { it.isNotBlank() }?.let { return it }
            if (depth >= 3) return null
            for (i in 0 until n.childCount) n.getChild(i)?.let { c -> find(c, depth + 1)?.let { return it } }
            return null
        }
        return find(src, 0)
    }

    /** Ends the recording; [save] stores the path as a shortcut and opens Digit with what was kept. */
    fun stop(save: Boolean) {
        val rec = recorder ?: return
        recorder = null
        runCatching { service.serviceInfo = service.serviceInfo.also { it.eventTypes = savedTypes } }
        pill?.let { runCatching { wm.removeView(it) } }
        pill = null
        if (!save) return
        val app = service.application as HarnessApp
        val name = "${rec.firstApp ?: "Atalho"} · ${SimpleDateFormat("dd/MM HH:mm", Locale("pt", "BR")).format(Date())}"
        val sc = rec.shortcut(name)
        val notice = if (sc == null) "Nada para salvar: abra um app e toque nos botões enquanto grava"
        else {
            app.shortcuts.save(sc)
            buildString {
                append("Atalho \"${sc.name}\" salvo com ${sc.steps.size} passos. Renomeie em Configurações › Atalhos")
                if (rec.skippedSecret) append(". A senha digitada não foi guardada")
                if (rec.unlabeled > 0) append(". ${rec.unlabeled} toque(s) em ícones sem nome ficaram de fora")
            }
        }
        openDigit(service, notice = notice)
    }

    @SuppressLint("SetTextI18n")
    private fun showPill() {
        val c = service
        val row = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pillBackground(c, Color.parseColor("#EE1A1714"))
            setPadding(c.dp(14), c.dp(8), c.dp(8), c.dp(8))
        }
        fun label(text: String, color: Int) = TextView(c).apply { this.text = text; setTextColor(color); textSize = 14f }
        row.addView(label("● Gravando", Color.parseColor("#FF6B5E")))
        fun button(text: String, primary: Boolean, onClick: () -> Unit) = TextView(c).apply {
            this.text = text; textSize = 14f
            setTextColor(if (primary) Color.parseColor("#160A04") else Color.parseColor("#F6F1EA"))
            background = pillBackground(c, if (primary) Color.parseColor("#FF5B1F") else Color.parseColor("#2EFFF0DC"))
            setPadding(c.dp(14), c.dp(6), c.dp(14), c.dp(6))
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = c.dp(8) }
        }
        row.addView(button("Cancelar", false) { stop(false) })
        row.addView(button("Salvar", true) { stop(true) })
        val params = overlayParams(full = false).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = c.dp(40) }
        runCatching { wm.addView(row, params); pill = row }
    }
}

/**
 * "Ok Digit" card at the top of the screen: "Ouvindo…" right after the wake phrase, then the request with Fazer and
 * Cancelar. Nothing runs until Fazer is tapped.
 */
internal class WakeCard(private val service: HarnessAccessibilityService) {
    private var view: View? = null
    private val wm get() = service.getSystemService(WindowManager::class.java)

    @SuppressLint("SetTextI18n")
    fun show(request: String?, onDo: () -> Unit, onCancel: () -> Unit) {
        hide()
        val c = service
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = pillBackground(c, Color.parseColor("#F21A1714"))
            setPadding(c.dp(18), c.dp(14), c.dp(18), c.dp(14))
        }
        box.addView(TextView(c).apply { text = if (request == null) "● Ouvindo seu pedido…" else "Ok Digit, eu ouvi:"; setTextColor(Color.parseColor("#FF5B1F")); textSize = 13f })
        if (request != null) {
            box.addView(TextView(c).apply { text = request; setTextColor(Color.parseColor("#F6F1EA")); textSize = 18f; setPadding(0, c.dp(6), 0, c.dp(10)) })
            val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
            fun button(label: String, primary: Boolean, f: () -> Unit) = TextView(c).apply {
                text = label; textSize = 15f
                setTextColor(if (primary) Color.parseColor("#160A04") else Color.parseColor("#F6F1EA"))
                background = pillBackground(c, if (primary) Color.parseColor("#FF5B1F") else Color.parseColor("#2EFFF0DC"))
                setPadding(c.dp(18), c.dp(10), c.dp(18), c.dp(10))
                setOnClickListener { hide(); f() }
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = c.dp(8) }
            }
            row.addView(button("Cancelar", false, onCancel))
            row.addView(button("Fazer", true, onDo))
            box.addView(row)
        } else {
            box.setOnClickListener { hide(); onCancel() }
        }
        val params = overlayParams(full = false).apply {
            width = WindowManager.LayoutParams.MATCH_PARENT
            gravity = Gravity.TOP; y = c.dp(48); horizontalMargin = 0.04f
        }
        runCatching { wm.addView(box, params); view = box }
    }

    fun hide() { view?.let { runCatching { wm.removeView(it) } }; view = null }
}

/** "Circule pra perguntar": the user draws around something; that part of the screen opens in Digit as an attachment. */
internal class CircleController(private val service: HarnessAccessibilityService) {
    private var view: View? = null
    private val wm get() = service.getSystemService(WindowManager::class.java)
    private val scope = CoroutineScope(Dispatchers.Main)

    fun start() {
        if (view != null) return
        scope.launch {
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            delay(450)
            val v = DrawView(service) { box -> finish(box) }
            runCatching { wm.addView(v, overlayParams(full = true)); view = v }
        }
    }

    private fun remove() { view?.let { runCatching { wm.removeView(it) } }; view = null }

    private fun finish(box: RectF?) {
        remove()
        if (box == null) return
        scope.launch {
            delay(250) // let the overlay disappear before the capture
            val file = runCatching {
                val shot = service.captureMasked()
                withContext(Dispatchers.Default) {
                    val pad = service.dp(16)
                    val l = (box.left.toInt() - pad).coerceIn(0, shot.width - 1)
                    val t = (box.top.toInt() - pad).coerceIn(0, shot.height - 1)
                    val r = (box.right.toInt() + pad).coerceIn(l + 1, shot.width)
                    val b = (box.bottom.toInt() + pad).coerceIn(t + 1, shot.height)
                    val crop = Bitmap.createBitmap(shot, l, t, r - l, b - t)
                    val dir = File(service.cacheDir, "circle").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
                    File(dir, "circulo-${System.currentTimeMillis()}.jpg").also { f -> f.outputStream().use { crop.compress(Bitmap.CompressFormat.JPEG, 88, it) } }
                }
            }.getOrNull()
            if (file == null) openDigit(service, notice = "Não consegui capturar a tela; tente de novo")
            else openDigit(service, circle = file)
        }
    }

    private class DrawView(context: Context, private val done: (RectF?) -> Unit) : View(context) {
        private val path = Path()
        private val bounds = RectF()
        private var drawing = false
        private var offX = 0f
        private var offY = 0f
        private val dim = Paint().apply { color = Color.parseColor("#66000000") }
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FF5B1F"); style = Paint.Style.STROKE; strokeWidth = context.dp(4).toFloat()
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F6F1EA"); textSize = context.dp(16).toFloat(); textAlign = Paint.Align.CENTER }
        private val hint2 = Paint(hint).apply { color = Color.parseColor("#BBF6F1EA"); textSize = context.dp(13).toFloat() }

        override fun onDraw(canvas: Canvas) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dim)
            if (!drawing && path.isEmpty) {
                canvas.drawText("Circule o que você quer perguntar", width / 2f, height * 0.18f, hint)
                canvas.drawText("Um toque sem desenhar cancela", width / 2f, height * 0.18f + context.dp(24), hint2)
            }
            canvas.drawPath(path, stroke)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { path.reset(); path.moveTo(e.x, e.y); drawing = true; offX = e.rawX - e.x; offY = e.rawY - e.y }
                MotionEvent.ACTION_MOVE -> path.lineTo(e.x, e.y)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    drawing = false
                    path.computeBounds(bounds, true)
                    val min = context.dp(24)
                    // Drawn in view coordinates; the screenshot is in screen coordinates.
                    done(if (bounds.width() < min && bounds.height() < min) null else RectF(bounds).apply { offset(offX, offY) })
                    return true
                }
            }
            invalidate()
            return true
        }
    }
}
