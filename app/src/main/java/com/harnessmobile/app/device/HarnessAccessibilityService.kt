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
    private var island: AgentIsland? = null

    override fun onServiceConnected() {
        instance = this
        island = AgentIsland(this)
    }

    override fun onDestroy() {
        island?.destroy()
        island = null
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        island?.destroy()
        island = null
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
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
        val roots = windows.orEmpty()
            .sortedByDescending { it.layer }
            // Our own island is not part of the screen the agent works on.
            .filterNot { it.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY && it.root?.packageName == packageName }
            .mapNotNull { win -> win.root?.let { win to it } }
            .ifEmpty { listOfNotNull(rootInActiveWindow?.let { null to it }) }
        for ((window, root) in roots) {
            val type = when (window?.type) {
                AccessibilityWindowInfo.TYPE_INPUT_METHOD -> "teclado"
                AccessibilityWindowInfo.TYPE_SYSTEM -> "sistema"
                AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY -> "overlay"
                else -> "app"
            }
            sb.append("== Janela [$type] pacote=${root.packageName}${window?.title?.let { " título=\"$it\"" } ?: ""}\n")
            walk(root, 0, nodes, sb)
        }
        lastIndex = nodes
        if (nodes.isEmpty()) sb.append("(nenhum elemento legível — use screenshot)\n")
        return sb.toString()
    }

    private fun walk(node: AccessibilityNodeInfo, depth: Int, out: MutableList<IndexedNode>, sb: StringBuilder) {
        if (!node.isVisibleToUser) return
        val text = node.text?.toString()?.trim().orEmpty()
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

    /** Visible nodes whose text or description contains [text] (case-insensitive), top to bottom. */
    fun findText(text: String): List<Rect> {
        val needle = text.trim().lowercase()
        if (needle.isEmpty()) return emptyList()
        val roots = windows.orEmpty().mapNotNull { it.root }.ifEmpty { listOfNotNull(rootInActiveWindow) }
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
        withIslandClear(listOf(x to y)) { dispatch(GestureDescription.StrokeDescription(path, 0, durationMs)) }
    }

    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) {
        val path = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            lineTo(x2.toFloat(), y2.toFloat())
        }
        withIslandClear(listOf(x1 to y1, (x1 + x2) / 2 to (y1 + y2) / 2, x2 to y2)) {
            dispatch(GestureDescription.StrokeDescription(path, 0, durationMs.coerceIn(50, 5000)))
        }
    }

    private suspend fun withIslandClear(points: List<Pair<Int, Int>>, block: suspend () -> Unit) {
        val current = island
        if (current == null) block() else current.clearOf(points, block)
    }

    private suspend fun dispatch(stroke: GestureDescription.StrokeDescription) {
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val ok = withContext(Dispatchers.Main) {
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
        }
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
            ?: windows.orEmpty().firstNotNullOfOrNull { it.root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }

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

    /** Screenshot scaled down to save tokens; the caller is told how to map image pixels to screen coordinates. */
    suspend fun screenshot(maxSide: Int = 1280): Pair<ImageData, String> {
        val capture: suspend () -> Bitmap = { capture() }
        val bitmap = island?.hiddenDuring(capture) ?: capture()
        return encode(bitmap, maxSide)
    }

    private suspend fun capture(): Bitmap =
        suspendCancellableCoroutine { cont ->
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
        }

    private suspend fun encode(bitmap: Bitmap, maxSide: Int): Pair<ImageData, String> {
        return withContext(Dispatchers.Default) {
            val scale = minOf(1f, maxSide.toFloat() / maxOf(bitmap.width, bitmap.height))
            val scaled = if (scale < 1f) {
                Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true)
            } else bitmap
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
