package com.harnessmobile.app.device

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.harnessmobile.app.llm.ImageData
import com.harnessmobile.app.tools.ToolException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/**
 * The agent's "hands and eyes": reads the UI tree of any app, taps, types, swipes and takes screenshots.
 * The user enables it in Settings › Accessibility; while enabled, [instance] is non-null.
 */
class HarnessAccessibilityService : AccessibilityService() {

    private data class IndexedNode(val node: AccessibilityNodeInfo, val bounds: Rect)

    @Volatile
    private var lastIndex: List<IndexedNode> = emptyList()

    /** The floating bubble shown over other apps while the agent works; null until the service connects. */
    private var bubble: AgentBubble? = null

    override fun onServiceConnected() {
        instance = this
        bubble = runCatching { (application as com.harnessmobile.app.HarnessApp).let { a -> AgentBubble(this, a.session, a.settings) }.also { it.start() } }
            .onFailure { android.util.Log.w("AgentBubble", "não iniciou", it) }.getOrNull()
        // Gatilhos need a long-lived component to hear the system; the accessibility service is one.
        triggers = runCatching { TriggerWatcher(this).also { it.start() } }.getOrNull()
    }

    private var triggers: TriggerWatcher? = null
    private val teach by lazy { TeachController(this) }
    private val circle by lazy { CircleController(this) }

    /** Me ensina fazendo: goes to the home screen and records what the user does until Salvar or Cancelar. */
    fun startTeaching() = teach.start()
    val teaching get() = teach.active

    /** Circule pra perguntar (Quick Settings tile). */
    fun startCircle() = circle.start()

    private val wakeCard by lazy { WakeCard(this) }
    fun showWakeCard(request: String?, onDo: () -> Unit, onCancel: () -> Unit) = mainExecutor.execute { wakeCard.show(request, onDo, onCancel) }
    fun hideWakeCard() = mainExecutor.execute { wakeCard.hide() }

    override fun onDestroy() {
        triggers?.stop(); triggers = null
        bubble?.stop(); bubble = null
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        triggers?.stop(); triggers = null
        bubble?.stop(); bubble = null
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    /**
     * Every window except Digit's own overlay (the bubble). The agent must never read, find or tap the bubble:
     * otherwise a model could press its own "Permitir".
     */
    private fun contentWindows(): List<AccessibilityWindowInfo> = windows.orEmpty().filterNot {
        it.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY && it.root?.packageName?.toString() == packageName
    }

    private fun contentRoots(): List<AccessibilityNodeInfo> =
        contentWindows().mapNotNull { it.root }.ifEmpty { listOfNotNull(rootInActiveWindow) }

    /**
     * The visible texts of the app in front (not the status bar, keyboard or Digit's overlays) with where they are,
     * top to bottom: for "Traduzir a tela" and "Ler em voz alta". Password fields are left out.
     */
    fun textBlocks(): List<Pair<Rect, String>> {
        val out = mutableListOf<Pair<Rect, String>>()
        fun visit(n: AccessibilityNodeInfo, depth: Int) {
            if (out.size >= 160 || depth > 40 || !n.isVisibleToUser || n.isPassword) return
            val text = n.text?.toString()?.trim().orEmpty().ifEmpty { if (n.childCount == 0) n.contentDescription?.toString()?.trim().orEmpty() else "" }
            if (text.length >= 2 && text.any { it.isLetter() }) {
                val r = Rect().also { n.getBoundsInScreen(it) }
                if (!r.isEmpty && r.width() > 4 && r.height() > 4) out += r to text.take(600)
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { visit(it, depth + 1) }
        }
        runCatching {
            contentWindows()
                .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                .mapNotNull { it.root }
                .filter { it.packageName?.toString() != packageName }
                .forEach { visit(it, 0) }
        }
        // A parent and its child often repeat the same text: keep one.
        return out.distinctBy { it.second to it.first.top / 8 }.sortedWith(compareBy({ it.first.top / 24 }, { it.first.left }))
    }

    /**
     * Cheap fingerprint of what is on screen (window + the first visible texts and their positions): equal
     * fingerprints mean nothing changed, so a tap can stop waiting as soon as it differs, and a read can be reused.
     */
    fun screenSignature(): Int {
        var h = screenKey().hashCode()
        var seen = 0
        val rect = android.graphics.Rect()
        fun visit(n: AccessibilityNodeInfo, depth: Int) {
            if (seen > 80 || depth > 25 || !n.isVisibleToUser) return
            val t = n.text?.toString() ?: n.contentDescription?.toString()
            if (!t.isNullOrEmpty()) { n.getBoundsInScreen(rect); h = h * 31 + t.hashCode() * 7 + rect.top; seen++ }
            for (i in 0 until n.childCount) n.getChild(i)?.let { visit(it, depth + 1) }
        }
        runCatching { contentRoots().forEach { visit(it, 0) } }
        return h
    }

    /** After an action: returns once the screen differs from [before] (plus a short settle), or after [maxMs]. */
    suspend fun settle(before: Int, maxMs: Long = 900) {
        val until = System.currentTimeMillis() + maxMs
        kotlinx.coroutines.delay(120)
        while (System.currentTimeMillis() < until) {
            if (screenSignature() != before) { kotlinx.coroutines.delay(180); return }
            kotlinx.coroutines.delay(100)
        }
    }

    /** Last read_screen and the screen it was taken on; reused while the screen stays the same. */
    @Volatile private var lastRead: Triple<Int, Long, String>? = null

    fun readScreenCached(): String {
        val sig = screenSignature()
        lastRead?.let { (s, at, text) -> if (s == sig && System.currentTimeMillis() - at < 4_000) return "(tela igual à última leitura)\n$text" }
        return readScreen().also { lastRead = Triple(screenSignature(), System.currentTimeMillis(), it) }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event != null && teach.active) runCatching { teach.onEvent(event) }
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        event.packageName?.toString()?.let { p -> runCatching { com.harnessmobile.app.hibernate.Hibernator.onForeground(this, p) } }
        val pkg = event.packageName?.toString() ?: return
        // Banks treat any sideloaded app with Accessibility on as malware and may lock the account. When a bank app
        // opens and the agent is not working, Digit turns its own Accessibility off (the user turns it back on later).
        val app = application as? com.harnessmobile.app.HarnessApp ?: return
        if (!app.settings.settings.value.autoOffInBanks || app.session.running.value) return
        if (!com.harnessmobile.app.agent.SensitiveApps.isBank(pkg)) return
        runCatching {
            android.widget.Toast.makeText(this, "Digit: Acessibilidade desligada porque um app de banco abriu", android.widget.Toast.LENGTH_LONG).show()
        }
        disableSelf()
    }
    override fun onInterrupt() = Unit

    fun screenSize(): Pair<Int, Int> {
        val bounds = getSystemService(android.view.WindowManager::class.java).maximumWindowMetrics.bounds
        return bounds.width() to bounds.height()
    }

    /** Compact, numbered text view of the interactive UI; indices are valid until the next call. */
    fun readScreen(): String {
        val nodes = mutableListOf<IndexedNode>()
        val sb = StringBuilder()
        val (w, h) = screenSize()
        sb.append("Tela ${w}x$h\n")
        val all = contentWindows()
            .sortedByDescending { it.layer }
            .mapNotNull { win -> win.root?.let { win to it } }
            .ifEmpty { listOfNotNull(rootInActiveWindow?.let { null to it }) }
        // The status bar is mostly dozens of notification icons; summarise it and read the real content first.
        val (bars, content) = all.partition { (_, root) -> isStatusBar(root, h) }
        for ((window, root) in content) {
            val type = when (window?.type) {
                AccessibilityWindowInfo.TYPE_INPUT_METHOD -> "teclado"
                AccessibilityWindowInfo.TYPE_SYSTEM -> "sistema"
                AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY -> "overlay"
                else -> "app"
            }
            sb.append("== Janela [$type] pacote=${root.packageName}${window?.title?.let { " título=\"$it\"" } ?: ""}\n")
            walk(root, 0, nodes, sb)
        }
        bars.firstOrNull()?.let { (_, root) -> sb.append(summarizeStatusBar(root)) }
        lastIndex = nodes
        if (nodes.isEmpty()) sb.append("(nenhum elemento legível — use screenshot)\n")
        return sb.toString()
    }

    private fun isStatusBar(root: AccessibilityNodeInfo, screenHeight: Int): Boolean {
        if (root.packageName?.toString() != "com.android.systemui") return false
        val r = Rect().also { root.getBoundsInScreen(it) }
        return r.height() < screenHeight / 6
    }

    private fun summarizeStatusBar(root: AccessibilityNodeInfo): String {
        var notifications = 0
        val info = mutableListOf<String>()
        fun visit(node: AccessibilityNodeInfo) {
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val text = node.text?.toString()?.trim().orEmpty()
            when {
                desc.startsWith("Notificação do") || desc.startsWith("Notification from") -> notifications++
                node.viewIdResourceName?.endsWith("/clock") == true && text.isNotEmpty() -> info.add(0, text)
                desc.startsWith("Bateria") || desc.startsWith("Battery") -> info += desc.trimEnd('.')
                desc.contains("Wi-Fi") && info.none { it.contains("Wi-Fi") } -> info += desc.trimEnd('.')
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { visit(it) }
        }
        visit(root)
        val tail = if (notifications > 0) " · $notifications notificações (para ler: press_key notifications)" else ""
        return "== Barra de status: ${info.joinToString(" · ")}$tail\n"
    }

    private fun walk(node: AccessibilityNodeInfo, depth: Int, out: MutableList<IndexedNode>, sb: StringBuilder) {
        if (!node.isVisibleToUser) return
        val text = node.text?.toString()?.trim().orEmpty().let { if (node.isPassword && it.isNotEmpty()) "••••••" else it }
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val hint = node.hintText?.toString()?.trim().orEmpty()
        val id = node.viewIdResourceName?.substringAfter(":id/").orEmpty()
        val interesting = node.isClickable || node.isLongClickable || node.isEditable || node.isScrollable ||
            node.isCheckable || text.isNotEmpty() || desc.isNotEmpty()
        if (interesting) {
            val bounds = Rect().also { node.getBoundsInScreen(it) }
            if (!bounds.isEmpty) {
                val index = out.size
                out += IndexedNode(node, bounds)
                sb.append("  ".repeat(minOf(depth, 6)))
                sb.append('[').append(index).append("] ")
                sb.append(node.className?.toString()?.substringAfterLast('.') ?: "View")
                if (text.isNotEmpty()) sb.append(" \"").append(text.take(120)).append('"')
                if (desc.isNotEmpty() && desc != text) sb.append(" desc=\"").append(desc.take(80)).append('"')
                if (hint.isNotEmpty() && hint != text) sb.append(" dica=\"").append(hint.take(60)).append('"')
                if (id.isNotEmpty()) sb.append(" id=").append(id)
                sb.append(" @(").append(bounds.centerX()).append(',').append(bounds.centerY()).append(')')
                val flags = buildList {
                    if (node.isClickable) add("clicável")
                    if (node.isEditable) add("editável")
                    if (node.isScrollable) add("rolável")
                    if (node.actionList.any { it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_DISMISS.id }) add("descartável")
                    if (node.isCheckable) add(if (node.isChecked) "marcado" else "desmarcado")
                    if (node.isFocused) add("focado")
                    if (!node.isEnabled) add("desabilitado")
                }
                if (flags.isNotEmpty()) sb.append(' ').append(flags.joinToString(","))
                sb.append('\n')
            }
        }
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { walk(it, depth + 1, out, sb) }
        }
    }

    private fun nodeAt(index: Int): IndexedNode =
        lastIndex.getOrNull(index) ?: throw ToolException("Índice $index inválido; chame read_screen novamente.")

    fun boundsOf(index: Int): Rect = nodeAt(index).bounds

    /** True when [index] (or the focused field, when null) is a password field. */
    fun isPasswordTarget(index: Int?): Boolean {
        val node = if (index != null) lastIndex.getOrNull(index)?.node else findFocusedInput()
        return node?.isPassword == true
    }

    /* ---- Read-only helpers used to decide whether a tap needs the user's approval, and what to show them. ---- */

    private fun ownLabels(node: AccessibilityNodeInfo, out: MutableList<String>, depth: Int = 0) {
        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out += it }
        node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out += it }
        if (depth < 3 && out.size < 8) for (i in 0 until node.childCount) node.getChild(i)?.let { ownLabels(it, out, depth + 1) }
    }

    /** Labels of the node, its descendants and its clickable parents: a tap on an icon inside a "Send" button counts as "Send". */
    private fun labelsAround(node: AccessibilityNodeInfo): List<String> {
        val out = mutableListOf<String>()
        ownLabels(node, out)
        var parent = node.parent
        repeat(2) {
            val p = parent ?: return@repeat
            if (p.isClickable) {
                p.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out += it }
                p.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out += it }
            }
            parent = p.parent
        }
        return out
    }

    fun labelsForIndex(index: Int): List<String> = labelsAround(nodeAt(index).node)

    fun labelsForPoint(x: Int, y: Int): List<String> {
        val roots = contentRoots()
        val hits = mutableListOf<Pair<AccessibilityNodeInfo, Int>>()
        fun visit(node: AccessibilityNodeInfo) {
            if (!node.isVisibleToUser) return
            val r = Rect().also { node.getBoundsInScreen(it) }
            if (r.contains(x, y)) hits += node to r.width() * r.height()
            for (i in 0 until node.childCount) node.getChild(i)?.let { visit(it) }
        }
        roots.forEach { visit(it) }
        return hits.sortedBy { it.second }.take(3).flatMap { labelsAround(it.first) }.distinct()
    }

    /** True when a visible, clickable control is labelled like a send/pay/confirm action. */
    fun hasVisibleSensitiveControl(): Boolean = findNodes { text, desc, _ ->
        com.harnessmobile.app.tools.SensitiveActions.isSensitiveLabel(text) || com.harnessmobile.app.tools.SensitiveActions.isSensitiveLabel(desc)
    }.any { node -> node.isClickable || node.parent?.isClickable == true }

    /** The visible text fields and what they hold, so the user sees what is about to be submitted. Passwords are masked. */
    fun formSnapshot(maxFields: Int = 12): String {
        val roots = contentRoots()
        val lines = mutableListOf<String>()
        fun visit(node: AccessibilityNodeInfo) {
            if (!node.isVisibleToUser || lines.size >= maxFields) return
            if (node.isEditable) {
                val hint = node.hintText?.toString()?.trim().orEmpty()
                val label = hint.ifEmpty { node.contentDescription?.toString()?.trim().orEmpty() }
                    .ifEmpty { node.viewIdResourceName?.substringAfter(":id/").orEmpty() }.ifEmpty { "campo" }
                val raw = node.text?.toString().orEmpty()
                val value = when {
                    node.isPassword -> if (raw.isEmpty()) "(vazio)" else "••••••"
                    raw.isEmpty() || raw == hint -> "(vazio)"
                    else -> raw.take(160)
                }
                lines += "• ${label.take(40)}: $value"
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { visit(it) }
        }
        roots.forEach { visit(it) }
        return lines.joinToString("\n")
    }

    /** Live nodes whose text or description matches [matches]; callers must not cache them across screens. */
    fun findNodes(matches: (text: String, desc: String, id: String) -> Boolean): List<AccessibilityNodeInfo> {
        val roots = contentRoots()
        val hits = mutableListOf<AccessibilityNodeInfo>()
        fun visit(node: AccessibilityNodeInfo) {
            if (!node.isVisibleToUser) return
            if (matches(node.text?.toString().orEmpty(), node.contentDescription?.toString().orEmpty(), node.viewIdResourceName.orEmpty())) hits += node
            for (i in 0 until node.childCount) node.getChild(i)?.let { visit(it) }
        }
        roots.forEach { visit(it) }
        return hits
    }

    fun foregroundPackage(): String? =
        windows.orEmpty().filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.maxByOrNull { it.layer }?.root?.packageName?.toString()
            ?: rootInActiveWindow?.packageName?.toString()

    /** App + title of the top app window: changes when the app moves to another screen (activity or dialog). */
    fun screenKey(): String? {
        val top = windows.orEmpty().filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.maxByOrNull { it.layer } ?: return foregroundPackage()
        return "${top.root?.packageName}|${top.title}"
    }

    /** Asks the view itself to dismiss (what a swipe-away does), trying the node and a few parents. */
    fun dismiss(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        repeat(4) {
            val n = current ?: return false
            if (n.actionList.any { it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_DISMISS.id } &&
                n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_DISMISS.id)
            ) return true
            current = n.parent
        }
        return false
    }

    fun click(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        repeat(4) {
            val n = current ?: return false
            if (n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            current = n.parent
        }
        return false
    }

    /**
     * The first visible node whose whole text is one of [labels] (case-insensitive), with the node that would take
     * the click and whether it is enabled. Used by Hibernar to find "Forçar parada" in any language/OEM wording.
     */
    fun findButton(labels: List<String>): Pair<AccessibilityNodeInfo, Boolean>? {
        val wanted = labels.map { it.lowercase() }.toSet()
        var found: Pair<AccessibilityNodeInfo, Boolean>? = null
        fun visit(node: AccessibilityNodeInfo) {
            if (found != null || !node.isVisibleToUser) return
            val t = (node.text ?: node.contentDescription)?.toString()?.trim()?.lowercase()
            if (t != null && t in wanted) {
                var target: AccessibilityNodeInfo? = node
                repeat(3) { if (target?.isClickable == false) target = target?.parent }
                val n = target ?: node
                found = n to (n.isEnabled && node.isEnabled)
                return
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { visit(it) }
        }
        contentRoots().forEach { visit(it) }
        return found
    }

    /** Visible nodes whose text or description contains [text] (case-insensitive), top to bottom. */
    fun findText(text: String): List<Rect> {
        val needle = text.trim().lowercase()
        if (needle.isEmpty()) return emptyList()
        val roots = contentRoots()
        val hits = mutableListOf<Rect>()
        fun visit(node: AccessibilityNodeInfo) {
            if (!node.isVisibleToUser) return
            val label = (node.text?.toString().orEmpty() + " " + node.contentDescription?.toString().orEmpty()).lowercase()
            if (label.contains(needle)) {
                val r = Rect().also { node.getBoundsInScreen(it) }
                if (!r.isEmpty) hits += r
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { visit(it) }
        }
        roots.forEach { visit(it) }
        return hits.sortedWith(compareBy({ it.top }, { it.left }))
    }

    suspend fun tapElement(index: Int, longPress: Boolean = false): String {
        val target = nodeAt(index)
        val action = if (longPress) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        var current: AccessibilityNodeInfo? = target.node
        var hops = 0
        while (current != null && hops < 5) {
            val ok = if (longPress) current.isLongClickable else current.isClickable
            if (ok && current.performAction(action)) return "Elemento [$index] acionado."
            current = current.parent
            hops++
        }
        tap(target.bounds.centerX(), target.bounds.centerY(), if (longPress) 700 else 60)
        return "Toque por coordenada em (${target.bounds.centerX()},${target.bounds.centerY()})."
    }

    suspend fun tap(x: Int, y: Int, durationMs: Long = 60) {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        dispatch(GestureDescription.StrokeDescription(path, 0, durationMs))
    }

    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) {
        val path = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            lineTo(x2.toFloat(), y2.toFloat())
        }
        dispatch(GestureDescription.StrokeDescription(path, 0, durationMs.coerceIn(50, 5000)))
    }

    private suspend fun dispatch(stroke: GestureDescription.StrokeDescription) {
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        // Touches pass through the bubble while the gesture runs, so it never blocks what the agent taps.
        val ok = bubble.passThrough(stroke.duration) { withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                }, null)
                if (!accepted && cont.isActive) cont.resume(false)
            }
        } }
        if (!ok) throw ToolException("O sistema cancelou o gesto.")
    }

    fun typeText(text: String, index: Int?, append: Boolean): String {
        val node = if (index != null) nodeAt(index).node else findFocusedInput()
            ?: throw ToolException("Nenhum campo de texto focado; toque no campo ou informe 'index'.")
        val existing = if (append) node.text?.toString().orEmpty() else ""
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, existing + text)
        }
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            throw ToolException("O campo recusou o texto (não editável?).")
        }
        return "Texto inserido."
    }

    private fun findFocusedInput(): AccessibilityNodeInfo? =
        rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: contentRoots().firstNotNullOfOrNull { it.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }

    fun pressEnter(): String {
        val node = findFocusedInput() ?: throw ToolException("Nenhum campo focado.")
        val ok = node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        if (!ok) throw ToolException("O campo não aceitou Enter.")
        return "Enter enviado."
    }

    fun globalKey(key: String): String {
        val action = when (key) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS
            "lock_screen" -> GLOBAL_ACTION_LOCK_SCREEN
            "power_dialog" -> GLOBAL_ACTION_POWER_DIALOG
            "screenshot_to_gallery" -> GLOBAL_ACTION_TAKE_SCREENSHOT
            "enter" -> return pressEnter()
            else -> throw ToolException("Tecla desconhecida: $key")
        }
        if (!performGlobalAction(action)) throw ToolException("O sistema recusou a ação '$key'.")
        return "Ação '$key' executada."
    }

    /**
     * Paints over password fields and any element showing a CPF or card number, so a screenshot sent to the AI provider
     * never carries them. Works from the accessibility tree, so text drawn inside images or games is not covered.
     */
    private fun sensitiveRects(): List<Rect> {
        val rects = mutableListOf<Rect>()
        fun visit(node: AccessibilityNodeInfo) {
            if (!node.isVisibleToUser) return
            val text = node.text?.toString().orEmpty()
            if (node.isPassword || (text.isNotEmpty() && com.harnessmobile.app.tools.SensitiveData.mask(text) != text)) {
                Rect().also { node.getBoundsInScreen(it) }.takeIf { !it.isEmpty }?.let { rects += it }
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { visit(it) }
        }
        contentRoots().forEach { visit(it) }
        return rects
    }

    /** A password field, CPF or card number is on screen (Memória visual refuses to keep such a screen at all). */
    fun hasSensitiveOnScreen(): Boolean = runCatching { sensitiveRects().isNotEmpty() }.getOrDefault(true)

    private fun maskSensitive(source: Bitmap): Bitmap {
        val rects = sensitiveRects()
        if (rects.isEmpty()) return source
        val out = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = android.graphics.Canvas(out)
        val paint = android.graphics.Paint().apply { color = android.graphics.Color.BLACK }
        rects.forEach { canvas.drawRect(it, paint) }
        return out
    }

    /** Full-resolution capture with passwords and card fields blacked out (Circule pra perguntar, Tela espelhada). */
    suspend fun captureMasked(hideBubble: Boolean = true): Bitmap {
        val raw = capture(hideBubble)
        return withContext(Dispatchers.Default) { maskSensitive(raw) }
    }

    private suspend fun capture(hideBubble: Boolean = true): Bitmap {
        val shot: suspend () -> Bitmap = { suspendCancellableCoroutine { cont ->
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val buffer = result.hardwareBuffer
                    val hw = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                    val soft = hw?.copy(Bitmap.Config.ARGB_8888, false)
                    buffer.close()
                    if (soft != null) cont.resume(soft)
                    else cont.cancel(ToolException("Falha ao converter a captura."))
                }

                override fun onFailure(errorCode: Int) {
                    cont.cancel(ToolException("Captura recusada pelo sistema (código $errorCode). Aguarde 1s e tente de novo."))
                }
            })
        } }
        // The bubble steps aside for the capture: the model and the approval card see only the real screen.
        return if (hideBubble) bubble.hiddenWhile { shot() } else shot()
    }

    /** Screenshot scaled down to save tokens; the caller is told how to map image pixels to screen coordinates. */
    suspend fun screenshot(maxSide: Int = 1280): Pair<ImageData, String> {
        val bitmap = capture()
        return withContext(Dispatchers.Default) {
            val masked = maskSensitive(bitmap)
            val scale = minOf(1f, maxSide.toFloat() / maxOf(masked.width, masked.height))
            val scaled = if (scale < 1f) {
                Bitmap.createScaledBitmap(masked, (masked.width * scale).toInt(), (masked.height * scale).toInt(), true)
            } else masked
            val bytes = ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.JPEG, 70, it) }.toByteArray()
            val info = "Imagem ${scaled.width}x${scaled.height} da tela ${bitmap.width}x${bitmap.height}. " +
                "Para tocar num ponto da imagem, multiplique as coordenadas por ${"%.3f".format(1f / scale)}."
            ImageData(Base64.encodeToString(bytes, Base64.NO_WRAP), "image/jpeg") to info
        }
    }

    companion object {
        @Volatile
        var instance: HarnessAccessibilityService? = null
            private set

        fun require(): HarnessAccessibilityService = instance ?: throw ToolException(
            "Serviço de acessibilidade do Digit está DESATIVADO. Peça ao usuário para ativá-lo em Configurações › Acessibilidade.",
        )
    }
}
