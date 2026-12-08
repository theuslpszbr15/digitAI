package com.harnessmobile.app.tools

import android.app.ActivityManager
import android.content.Context
import android.view.accessibility.AccessibilityNodeInfo
import com.harnessmobile.app.device.HarnessAccessibilityService
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject

/** Closing apps and swiping on elements, written to work with gesture navigation (no buttons on screen). */
fun appControlTools(context: Context): List<Tool> = listOf(CloseApp(context), CloseAllApps(context), SwipeOn)

private object Recents {
    /** Opens the app switcher; global actions work the same with gestures, 2 buttons or 3 buttons. */
    suspend fun open(service: HarnessAccessibilityService) {
        service.globalKey("recents")
        delay(1400)
    }

    suspend fun close(service: HarnessAccessibilityService) {
        service.globalKey("home")
        delay(700)
    }

    /** The card for [label]: a clickable node whose description or text starts with the app name (e.g. "Chrome,Unlocked"). */
    fun card(service: HarnessAccessibilityService, label: String): AccessibilityNodeInfo? =
        service.findNodes { text, desc, _ -> RecentsHeuristics.cardMatches(desc, label) || text.equals(label, ignoreCase = true) }
            .let { hits -> hits.firstOrNull { it.isClickable } ?: hits.firstNotNullOfOrNull { clickableAncestor(it) } }

    private fun clickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = node.parent
        repeat(4) {
            if (cur?.isClickable == true) return cur
            cur = cur?.parent
        }
        return null
    }

    fun clearAllButton(service: HarnessAccessibilityService): AccessibilityNodeInfo? =
        service.findNodes { text, desc, id -> RecentsHeuristics.isClearAll(text, desc, id) }
            .let { hits -> hits.firstOrNull { it.isClickable } ?: hits.firstNotNullOfOrNull { clickableAncestor(it) } ?: hits.firstOrNull() }

    /** Apps visible as cards, matched against installed app labels instead of vendor ids. */
    fun apps(service: HarnessAccessibilityService, installedLabels: List<String>): List<String> {
        val strings = mutableListOf<String>()
        service.findNodes { text, desc, _ -> strings += text; strings += desc; false }
        return RecentsHeuristics.appsOnScreen(strings, installedLabels)
    }

    /** Some launchers hide "clear all" at the end of the carousel (Pixel/AOSP) or the bottom of a list; scroll a little in each direction to reveal it. */
    suspend fun revealClearAll(service: HarnessAccessibilityService): AccessibilityNodeInfo? {
        clearAllButton(service)?.let { return it }
        val (w, h) = service.screenSize()
        val moves = listOf(
            listOf(w * 8 / 10, h / 2, w * 2 / 10, h / 2),
            listOf(w * 2 / 10, h / 2, w * 8 / 10, h / 2),
            listOf(w / 2, h * 7 / 10, w / 2, h * 3 / 10),
            listOf(w / 2, h * 3 / 10, w / 2, h * 7 / 10),
        )
        for (m in moves) {
            repeat(3) {
                service.swipe(m[0], m[1], m[2], m[3], 300)
                delay(600)
                clearAllButton(service)?.let { return it }
            }
        }
        return null
    }
}

private class CloseApp(private val context: Context) : Tool {
    override val name = "close_app"
    override val description =
        "Fecha um app: encerra o processo e tira o cartão dos recentes. Funciona com navegação por gestos (não há botão X). " +
            "Não fecha o próprio Digit. Para fechar vários, chame uma vez por app ou use close_all_apps."
    override val parameters = schema { string("app", "Nome ou pacote do app", required = true) }

    override suspend fun execute(args: JsonObject): ToolOutput {
        val query = args.reqStr("app").trim()
        val apps = launchableApps(context)
        val app = apps.firstOrNull { it.packageName.equals(query, true) }
            ?: apps.firstOrNull { it.label.equals(query, true) }
            ?: apps.firstOrNull { it.label.contains(query, true) }
            ?: throw ToolException("App \"$query\" não encontrado. Use list_apps.")
        if (app.packageName == context.packageName) throw ToolException("Não posso fechar o Digit: é o app em que estou trabalhando.")

        val service = HarnessAccessibilityService.require()
        // Only background processes can be killed, so leave the app first if it is on screen.
        if (service.foregroundPackage() == app.packageName) {
            service.globalKey("home")
            delay(900)
        }
        context.getSystemService(ActivityManager::class.java).killBackgroundProcesses(app.packageName)
        delay(300)

        Recents.open(service)
        val card = Recents.card(service, app.label)
        val removed = if (card == null) null else removeCard(service, app.label, card)
        Recents.close(service)
        return ToolOutput(
            when (removed) {
                null -> "Encerrei o processo de ${app.label}. Ele não aparecia nos recentes."
                true -> "Fechei ${app.label}: processo encerrado e cartão removido dos recentes."
                false -> "Encerrei o processo de ${app.label}, mas o cartão continua nos recentes: este aparelho não aceita fechar o cartão por gesto. " +
                    "O app já não está usando memória; close_all_apps limpa a lista."
            },
        )
    }

    private suspend fun removeCard(service: HarnessAccessibilityService, label: String, card: AccessibilityNodeInfo): Boolean {
        if (service.dismiss(card)) {
            delay(900)
            if (Recents.card(service, label) == null) return true
        }
        val r = android.graphics.Rect().also { card.getBoundsInScreen(it) }
        val (_, screenHeight) = service.screenSize()
        service.swipe(r.centerX(), r.centerY(), r.centerX(), (r.centerY() - screenHeight / 2).coerceAtLeast(40), 220)
        delay(1000)
        return Recents.card(service, label) == null
    }
}

private class CloseAllApps(private val context: Context) : Tool {
    override val name = "close_all_apps"
    override val description =
        "Abre os recentes e toca em \"Limpar todos\"/\"Fechar tudo\", depois encerra os processos desses apps. " +
            "Funciona com navegação por gestos. Pode encerrar apps em uso (música, downloads): confirme com o usuário se for o caso."
    override val parameters = schema {}
    override fun needsApproval(args: JsonObject) = true

    override suspend fun execute(args: JsonObject): ToolOutput {
        val service = HarnessAccessibilityService.require()
        Recents.open(service)
        val apps = launchableApps(context)
        val labels = Recents.apps(service, apps.map { it.label })
        val clear = Recents.revealClearAll(service)
        if (clear == null) {
            Recents.close(service)
            throw ToolException(
                "Não encontrei o botão de limpar tudo nos recentes deste aparelho (${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}). " +
                    "Use close_app app a app, ou read_screen nos recentes para ver o que existe.",
            )
        }
        val tapped = service.click(clear)
        delay(1500)
        val am = context.getSystemService(ActivityManager::class.java)
        val killed = labels.mapNotNull { label -> apps.firstOrNull { it.label.equals(label, true) } }
            .filter { it.packageName != context.packageName }
            .onEach { am.killBackgroundProcesses(it.packageName) }
        Recents.close(service)
        return ToolOutput(
            if (!tapped) "Toquei no botão de limpar, mas o sistema não confirmou." else
                "Recentes limpos (${labels.size} cartões)." +
                    if (killed.isNotEmpty()) " Processos encerrados: ${killed.joinToString { it.label }}." else "",
        )
    }
}

private object SwipeOn : Tool {
    override val name = "swipe_on"
    override val baseRisk = Risk.MEDIUM
    override val description =
        "Desliza SOBRE um elemento (por índice de read_screen ou por texto). Serve para dispensar notificações (esquerda/direita), " +
            "apagar itens de lista, abrir menus laterais ou arrastar um cartão. Em telas por gestos use isto em vez de procurar botões."
    override val parameters = schema {
        integer("index", "Índice do elemento em read_screen")
        string("text", "Texto do elemento (alternativa ao índice)")
        string("direction", "Direção do deslize", required = true, enum = listOf("up", "down", "left", "right"))
        integer("nth", "Qual ocorrência do texto (padrão 0)")
        integer("distance_percent", "Distância em % da tela (padrão 45)")
    }

    override suspend fun execute(args: JsonObject): ToolOutput {
        val service = HarnessAccessibilityService.require()
        val rect = when {
            args.int("index") != null -> service.boundsOf(args.reqInt("index"))
            args.str("text") != null -> service.findText(args.reqStr("text")).let { hits ->
                if (hits.isEmpty()) throw ToolException("Nenhum elemento com \"${args.str("text")}\" na tela.")
                hits[(args.int("nth") ?: 0).coerceIn(0, hits.size - 1)]
            }
            else -> throw ToolException("Informe index ou text.")
        }
        val (w, h) = service.screenSize()
        val pct = (args.int("distance_percent") ?: 45).coerceIn(10, 90) / 100f
        val cx = rect.centerX()
        val cy = rect.centerY()
        val dx = (w * pct).toInt()
        val dy = (h * pct).toInt()
        val (x2, y2) = when (args.reqStr("direction")) {
            "up" -> cx to (cy - dy)
            "down" -> cx to (cy + dy)
            "left" -> (cx - dx) to cy
            "right" -> (cx + dx) to cy
            else -> throw ToolException("Direção inválida.")
        }
        service.swipe(cx, cy, x2.coerceIn(8, w - 8), y2.coerceIn(8, h - 8), 220)
        delay(700)
        return ToolOutput("Deslizei ${args.reqStr("direction")} sobre o elemento.")
    }
}
