package com.harnessmobile.app.ime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.harnessmobile.app.HarnessApp
import com.harnessmobile.app.R
import com.harnessmobile.app.llm.ChatMessage
import com.harnessmobile.app.llm.createClient
import com.harnessmobile.app.llm.isLocal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Teclado do Digit: a plain offline keyboard (letters, numbers, accents) plus a Digit bar that completes, rewrites,
 * summarizes or fills the field with the user's model. The answer is always shown first; only "Inserir" types it.
 * Password and PIN fields get no AI at all, and text with CPF, card or a secret asks before going to the model.
 */
class DigitKeyboardService : InputMethodService() {
    private enum class Layer { LETTERS, SYMBOLS, ACCENTS }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var layer = Layer.LETTERS
    private var shift = false
    private var caps = false
    private var secret = false
    /** Preencher: while the user types the instruction, keys go here instead of into the app. */
    private var instruction: StringBuilder? = null
    private var pendingInsert: Pair<ImeAssist.Action, String>? = null

    private lateinit var root: LinearLayout
    private lateinit var bar: LinearLayout
    private lateinit var panel: LinearLayout
    private lateinit var keys: LinearLayout

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun bg(color: Int, radius: Int = 8) = GradientDrawable().apply { cornerRadius = dp(radius).toFloat(); setColor(color) }

    override fun onCreateInputView(): View {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            setPadding(dp(4), dp(4), dp(4), dp(6))
        }
        bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; setPadding(dp(8), dp(6), dp(8), dp(6)) }
        keys = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(bar) })
        root.addView(panel)
        root.addView(keys)
        renderBar()
        renderKeys()
        return root
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        secret = ImeAssist.isSecretField(info.inputType)
        instruction = null
        pendingInsert = null
        job?.cancel()
        layer = if ((info.inputType and InputType.TYPE_MASK_CLASS) in setOf(InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE)) Layer.SYMBOLS else Layer.LETTERS
        shift = (info.inputType and InputType.TYPE_TEXT_FLAG_CAP_SENTENCES) != 0 && currentInputConnection?.getTextBeforeCursor(1, 0).isNullOrEmpty()
        if (::root.isInitialized) { hidePanel(); renderBar(); renderKeys() }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /* ---------------- Digit bar ---------------- */

    private fun chip(text: String, primary: Boolean = false, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        textSize = 14f
        setTextColor(if (primary) INK else TXT)
        background = bg(if (primary) ACCENT else KEY, 12)
        setPadding(dp(14), dp(8), dp(14), dp(8))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) }
        setOnClickListener { onClick() }
    }

    private fun renderBar() {
        bar.removeAllViews()
        bar.addView(ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            contentDescription = "Digit"
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setPadding(dp(4), dp(4), dp(4), dp(4))
        })
        if (secret) {
            bar.addView(TextView(this).apply {
                text = "Campo de senha: a IA fica desligada aqui"; textSize = 13f; setTextColor(SUB); setPadding(dp(4), dp(10), dp(4), dp(10))
            })
            return
        }
        ImeAssist.Action.entries.forEach { a -> bar.addView(chip(a.label) { start(a) }) }
    }

    private fun hidePanel() { panel.removeAllViews(); panel.visibility = View.GONE }

    private fun showPanel(build: LinearLayout.() -> Unit) {
        panel.removeAllViews()
        panel.visibility = View.VISIBLE
        panel.build()
    }

    private fun LinearLayout.note(text: String, color: Int = SUB) = addView(TextView(context).apply { this.text = text; textSize = 13f; setTextColor(color); setPadding(0, dp(2), 0, dp(4)) })

    private fun LinearLayout.actions(vararg buttons: TextView) = addView(LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END
        buttons.forEach { addView(it) }
    })

    private fun start(action: ImeAssist.Action) {
        if (secret) return
        if (action == ImeAssist.Action.FILL) {
            instruction = StringBuilder()
            renderInstruction()
            return
        }
        request(action, "")
    }

    private fun renderInstruction() {
        val text = instruction ?: return
        showPanel {
            note("Preencher: digite o que o campo deve ter e toque em Gerar")
            addView(TextView(context).apply {
                this.text = text.ifEmpty { "ex.: resposta educada recusando o convite" }
                setTextColor(if (text.isEmpty()) SUB else TXT); textSize = 15f
                background = bg(KEY); setPadding(dp(10), dp(8), dp(10), dp(8))
            })
            actions(
                chip("Cancelar") { instruction = null; hidePanel() },
                chip("Gerar", primary = true) { val t = text.toString(); instruction = null; if (t.isNotBlank()) request(ImeAssist.Action.FILL, t) else hidePanel() },
            )
        }
    }

    /** Reads the field off the main thread: an editor in this same process (Digit's own WebView) cannot answer from it. */
    private suspend fun readField(): Triple<String, String, String> {
        val ic = currentInputConnection ?: return Triple("", "", "")
        return withContext(Dispatchers.IO) {
            runCatching {
                withTimeout(3_000) {
                    var before = ic.getTextBeforeCursor(8_000, 0)?.toString().orEmpty()
                    val selected = ic.getSelectedText(0)?.toString().orEmpty()
                    var after = ic.getTextAfterCursor(8_000, 0)?.toString().orEmpty()
                    if (before.isEmpty() && selected.isEmpty() && after.isEmpty()) {
                        ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0)?.let { et ->
                            val all = et.text?.toString().orEmpty()
                            val cursor = et.selectionStart.coerceIn(0, all.length)
                            before = all.substring(0, cursor); after = all.substring(cursor)
                        }
                    }
                    Triple(before, selected, after)
                }
            }.getOrDefault(Triple("", "", ""))
        }
    }

    /** Reads the field, checks for sensitive data, and asks the model; the answer only shows in the preview. */
    private fun request(action: ImeAssist.Action, extra: String, confirmedSensitive: Boolean = false) {
        job?.cancel()
        job = scope.launch {
            val (before, selected, after) = readField()
            ask(action, extra, confirmedSensitive, before, selected, after)
        }
    }

    private fun ask(action: ImeAssist.Action, extra: String, confirmedSensitive: Boolean, before: String, selected: String, after: String) {
        if (action != ImeAssist.Action.FILL && before.isBlank() && selected.isBlank() && after.isBlank()) {
            showPanel { note("O campo está vazio. Use Preencher para escrever do zero."); actions(chip("Ok") { hidePanel() }) }
            return
        }
        val app = currentInputEditorInfo?.packageName?.let { pkg ->
            runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
        }.orEmpty()
        val prompt = ImeAssist.prompt(action, before, selected, after, extra, app)
        val settings = (application as HarnessApp).settings
        val s = settings.settings.value
        val provider = s.activeProvider
        if (provider == null || (!provider.isLocal && !settings.hasApiKey(provider.id))) {
            showPanel { note("Sem modelo configurado. O teclado continua funcionando para digitar; conecte um modelo no app Digit para usar a IA."); actions(chip("Ok") { hidePanel() }) }
            return
        }
        if (s.localOnly && !provider.isLocal) {
            showPanel { note("Modo local ligado: ${provider.name} está na internet, então nada foi enviado."); actions(chip("Ok") { hidePanel() }) }
            return
        }
        if (!confirmedSensitive && ImeAssist.containsSensitive(before + selected + after + extra)) {
            showPanel {
                note("Este campo tem CPF, cartão ou senha. Para ${action.label.lowercase()}, o texto vai para ${provider.name} · ${provider.model}.", WARN)
                actions(chip("Cancelar") { hidePanel() }, chip("Enviar mesmo assim", primary = true) { request(action, extra, confirmedSensitive = true) })
            }
            return
        }
        showPanel { note("${action.label}: ${provider.name} · ${provider.model}…"); actions(chip("Cancelar") { job?.cancel(); hidePanel() }) }
        // Called from the job that read the field; the model call becomes the job Cancelar stops.
        job = scope.launch {
            val reply = runCatching {
                withContext(Dispatchers.IO) {
                    withTimeout(60_000) {
                        provider.createClient(settings.apiKey(provider.id)).complete(ImeAssist.SYSTEM, listOf(ChatMessage.User(prompt)), emptyList()).text.orEmpty()
                    }
                }
            }
            reply.onSuccess { preview(action, ImeAssist.clean(it), selected) }
                .onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException && e !is kotlinx.coroutines.TimeoutCancellationException) return@launch
                    showPanel { note("Não deu: ${com.harnessmobile.app.llm.ErrorHints.explain(e as? Exception ?: Exception(e))}", WARN); actions(chip("Ok") { hidePanel() }) }
                }
        }
    }

    /** The result, as text the user reads before anything is typed. */
    private fun preview(action: ImeAssist.Action, text: String, selected: String) {
        if (text.isBlank()) { showPanel { note("O modelo não devolveu texto."); actions(chip("Ok") { hidePanel() }) }; return }
        pendingInsert = action to text
        val sensitive = ImeAssist.containsSensitive(text)
        showPanel {
            note(when {
                ImeAssist.replacesWholeField(action, selected) -> "Vai substituir todo o texto do campo por:"
                selected.isNotEmpty() -> "Vai substituir o trecho selecionado por:"
                else -> "Vai inserir no cursor:"
            })
            addView(ScrollView(context).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                addView(TextView(context).apply { this.text = text; textSize = 15f; setTextColor(TXT); background = bg(KEY); setPadding(dp(10), dp(8), dp(10), dp(8)); maxLines = 8 })
            })
            if (sensitive) note("Contém CPF, cartão ou senha. Confira antes de inserir.", WARN)
            actions(
                chip("Descartar") { pendingInsert = null; hidePanel() },
                chip(if (sensitive) "Inserir mesmo assim" else "Inserir", primary = true) { insert(selected) },
            )
        }
    }

    private fun insert(selected: String) {
        val (action, text) = pendingInsert ?: return
        pendingInsert = null
        val ic = currentInputConnection ?: return
        ic.beginBatchEdit()
        if (ImeAssist.replacesWholeField(action, selected)) {
            ic.performContextMenuAction(android.R.id.selectAll)
            ic.commitText(text, 1)
        } else if (action == ImeAssist.Action.COMPLETE) {
            val prev = ic.getTextBeforeCursor(1, 0)?.toString().orEmpty()
            ic.commitText(if (prev.isNotEmpty() && !prev.last().isWhitespace() && !text.first().isWhitespace()) " $text" else text, 1)
        } else ic.commitText(text, 1)
        ic.endBatchEdit()
        hidePanel()
    }

    /* ---------------- Keys (work offline, no model needed) ---------------- */

    private val letters = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
    private val symbols = listOf("1234567890", "@#$%&-+()/", "*\"':;!?,.")
    private val accents = listOf("áàâãéêíóôõ", "úüçÁÂÃÉÊÍÓ", "ÔÕÚÇ€£ºª°")

    private fun renderKeys() {
        keys.removeAllViews()
        val rows = when (layer) { Layer.LETTERS -> letters; Layer.SYMBOLS -> symbols; Layer.ACCENTS -> accents }
        rows.forEachIndexed { i, row ->
            val line = row()
            if (i == 2) line.addView(special(if (layer == Layer.LETTERS) (if (caps) "⇪" else "⇧") else if (layer == Layer.SYMBOLS) "áé" else "123", 1.5f) { onShiftOrLayer() })
            row.forEach { c ->
                val shown = if (layer == Layer.LETTERS && (shift || caps)) c.uppercaseChar() else c
                line.addView(key(shown.toString()) { type(shown.toString()) })
            }
            if (i == 2) line.addView(repeatKey("⌫", 1.5f) { backspace() })
            keys.addView(line)
        }
        val last = row()
        last.addView(special(if (layer == Layer.LETTERS) "?123" else "ABC", 1.5f) { layer = if (layer == Layer.LETTERS) Layer.SYMBOLS else Layer.LETTERS; renderKeys() })
        last.addView(key(",") { type(",") })
        last.addView(special("espaço", 4f) { type(" ") })
        last.addView(key(".") { type(".") })
        last.addView(special("⏎", 1.5f) { enter() })
        keys.addView(last)
    }

    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

    private fun keyView(label: String, weight: Float, color: Int) = TextView(this).apply {
        text = label; gravity = Gravity.CENTER; textSize = if (label.length > 2) 13f else 20f
        setTextColor(TXT); background = bg(color, 6)
        layoutParams = LinearLayout.LayoutParams(0, dp(46), weight).apply { setMargins(dp(2), dp(3), dp(2), dp(3)) }
        isHapticFeedbackEnabled = true
    }

    private fun key(label: String, onTap: () -> Unit) = keyView(label, 1f, KEY).apply { setOnClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); onTap() } }
    private fun special(label: String, weight: Float, onTap: () -> Unit) = keyView(label, weight, KEY_2).apply { setOnClickListener { onTap() } }

    /** Backspace repeats while held, like any keyboard. */
    @SuppressLint("ClickableViewAccessibility")
    private fun repeatKey(label: String, weight: Float, action: () -> Unit) = keyView(label, weight, KEY_2).apply {
        val handler = Handler(Looper.getMainLooper())
        val repeat = object : Runnable { override fun run() { action(); handler.postDelayed(this, 60) } }
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { action(); handler.postDelayed(repeat, 400); v.isPressed = true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { handler.removeCallbacks(repeat); v.isPressed = false }
            }
            true
        }
    }

    private fun onShiftOrLayer() {
        when (layer) {
            Layer.LETTERS -> { if (shift && !caps) caps = true else if (caps) { caps = false; shift = false } else shift = true }
            Layer.SYMBOLS -> layer = Layer.ACCENTS
            Layer.ACCENTS -> layer = Layer.SYMBOLS
        }
        renderKeys()
    }

    private fun type(text: String) {
        instruction?.let { it.append(text); renderInstruction(); return }
        currentInputConnection?.commitText(text, 1)
        if (shift && !caps && layer == Layer.LETTERS) { shift = false; renderKeys() }
    }

    private fun backspace() {
        instruction?.let { if (it.isNotEmpty()) it.setLength(it.length - 1); renderInstruction(); return }
        val ic = currentInputConnection ?: return
        if (!ic.getSelectedText(0).isNullOrEmpty()) ic.commitText("", 1)
        else ic.deleteSurroundingText(1, 0)
    }

    private fun enter() {
        if (instruction != null) return
        val info = currentInputEditorInfo
        val action = (info?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
        val multiLine = ((info?.inputType ?: 0) and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
        if (!multiLine && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED &&
            (info!!.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) == 0) {
            currentInputConnection?.performEditorAction(action)
        } else {
            currentInputConnection?.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            currentInputConnection?.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        }
    }

    private companion object {
        val BG = Color.parseColor("#0E0C0A")
        val KEY = Color.parseColor("#24201C")
        val KEY_2 = Color.parseColor("#2E2924")
        val TXT = Color.parseColor("#F6F1EA")
        val INK = Color.parseColor("#160A04")
        val SUB = Color.parseColor("#B5ADA2")
        val ACCENT = Color.parseColor("#FF5B1F")
        val WARN = Color.parseColor("#F2B33D")
    }
}

/** Opens the system screens to turn the Digit keyboard on and pick it. */
object DigitKeyboard {
    fun enabled(context: Context): Boolean {
        val imm = context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
        return imm.enabledInputMethodList.any { it.packageName == context.packageName }
    }
}
