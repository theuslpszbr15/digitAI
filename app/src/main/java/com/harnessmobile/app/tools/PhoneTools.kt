package com.harnessmobile.app.tools

import com.harnessmobile.app.device.HarnessAccessibilityService
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject

/** Tools backed by the accessibility service: they work on top of any app. */
fun phoneTools(): List<Tool> = listOf(ReadScreen, Screenshot, TapElement, Tap, TypeText, Swipe, Scroll, PressKey)

private const val SETTLE_MS = 600L

internal fun labelsOrEmpty(block: (HarnessAccessibilityService) -> List<String>): List<String> =
    runCatching { HarnessAccessibilityService.instance?.let(block) }.getOrNull().orEmpty()

/** Approval card text for a tap on something sensitive: what is pressed, in which app, and what the form holds. */
internal fun tapApprovalDetail(labels: List<String>): String? {
    if (!SensitiveActions.anySensitive(labels)) return null
    val service = HarnessAccessibilityService.instance ?: return null
    return SensitiveActions.describeTap(labels, service.foregroundPackage(), runCatching { service.formSnapshot() }.getOrDefault(""))
}

private object ReadScreen : Tool {
    override val name = "read_screen"
    override val description =
        "Lê a tela atual como lista numerada de elementos ([índice] tipo \"texto\" @(x,y) flags). " +
            "Use antes de agir e depois para verificar. Os índices valem até a próxima leitura."
    override val parameters = schema {}
    override suspend fun execute(args: JsonObject): ToolOutput {
        val service = HarnessAccessibilityService.require()
        val text = service.readScreenCached()
        if (!ScreenVision.blind(text) || text.startsWith("(tela igual")) return ToolOutput(text)
        // Nearly nothing readable: look at the picture instead of tapping blind.
        if (!RunFlags.vision) return ToolOutput(text + "\n[Esta tela quase não tem elementos legíveis (jogo, editor ou app em Canvas/Flutter), e o modelo atual não vê imagens. " +
            "Use os poucos elementos acima, ou diga ao usuário para escolher um modelo com visão.]")
        val (image, info) = runCatching { service.screenshot(maxSide = if (RunFlags.economy) 720 else 1280) }.getOrNull() ?: return ToolOutput(text)
        return ToolOutput("$text\n[Esta tela quase não tem elementos legíveis, então a imagem dela vai junto. $info Toque com tap(x,y).]", image)
    }
}

private object Screenshot : Tool {
    override val name = "screenshot"
    override val description =
        "Captura a tela como imagem. Use quando read_screen não mostrar o que você precisa (jogos, imagens, mapas, WebViews)."
    override val parameters = schema {}
    override suspend fun execute(args: JsonObject): ToolOutput {
        val (image, info) = HarnessAccessibilityService.require().screenshot(maxSide = if (RunFlags.economy) 720 else 1280)
        return ToolOutput(info, image)
    }
}

private object TapElement : Tool {
    override val name = "tap_element"
    override val baseRisk = Risk.MEDIUM
    override val description = "Toca (ou toque longo) no elemento pelo índice retornado por read_screen. Preferível a tap(x,y)."
    override val parameters = schema {
        integer("index", "Índice do elemento em read_screen", required = true)
        boolean("long_press", "Toque longo (padrão false)")
    }
    private fun labels(args: JsonObject) = labelsOrEmpty { s -> args.int("index")?.let { s.labelsForIndex(it) }.orEmpty() }
    override fun mustApprove(args: JsonObject) = SensitiveActions.anySensitive(labels(args))
    override fun approvalDetail(args: JsonObject) = tapApprovalDetail(labels(args))
    override fun targetLabel(args: JsonObject) = labels(args).firstOrNull { it.isNotBlank() }
    override suspend fun execute(args: JsonObject): ToolOutput {
        val service = HarnessAccessibilityService.require()
        val before = service.screenSignature()
        val result = service.tapElement(args.reqInt("index"), args.bool("long_press") == true)
        service.settle(before)
        return ToolOutput(result)
    }
}

private object Tap : Tool {
    override val name = "tap"
    override val baseRisk = Risk.MEDIUM
    override val description = "Toca nas coordenadas absolutas da tela (pixels)."
    override val parameters = schema {
        integer("x", "Coordenada X", required = true)
        integer("y", "Coordenada Y", required = true)
        boolean("long_press", "Toque longo")
    }
    private fun labels(args: JsonObject) = labelsOrEmpty { s ->
        val x = args.int("x")
        val y = args.int("y")
        if (x == null || y == null) emptyList() else s.labelsForPoint(x, y)
    }
    override fun mustApprove(args: JsonObject) = SensitiveActions.anySensitive(labels(args))
    override fun approvalDetail(args: JsonObject) = tapApprovalDetail(labels(args))
    override fun targetLabel(args: JsonObject) = labels(args).firstOrNull { it.isNotBlank() }
    override suspend fun execute(args: JsonObject): ToolOutput {
        val x = args.reqInt("x")
        val y = args.reqInt("y")
        val service = HarnessAccessibilityService.require()
        val before = service.screenSignature()
        service.tap(x, y, if (args.bool("long_press") == true) 700 else 60)
        service.settle(before)
        return ToolOutput("Toque em ($x,$y).")
    }
}

private object TypeText : Tool {
    override val name = "type_text"
    override val baseRisk = Risk.MEDIUM
    override val description =
        "Escreve texto num campo editável (o focado, ou o 'index' de read_screen). Substitui o conteúdo, a menos que append=true. " +
            "Para enviar/pesquisar depois, use press_key com key=enter ou toque no botão."
    override val parameters = schema {
        string("text", "Texto a digitar", required = true)
        integer("index", "Índice do campo (opcional)")
        boolean("append", "Acrescentar ao texto existente")
    }
    // CPF, card numbers and anything typed into a password field always wait for the user (see SensitiveData).
    override fun mustApprove(args: JsonObject): Boolean =
        SensitiveData.looksSensitive(args.str("text").orEmpty()) ||
            runCatching { HarnessAccessibilityService.instance?.isPasswordTarget(args.int("index")) }.getOrNull() == true
    override fun approvalDetail(args: JsonObject): String? {
        if (!mustApprove(args)) return null
        val service = HarnessAccessibilityService.instance
        return "Digitar um dado sensível (${SensitiveData.mask(args.str("text").orEmpty()).take(40)})" +
            (service?.foregroundPackage()?.let { " no app $it" } ?: "")
    }
    override fun targetLabel(args: JsonObject) =
        args.int("index")?.let { i -> labelsOrEmpty { s -> s.labelsForIndex(i) }.firstOrNull { it.isNotBlank() } }
    override suspend fun execute(args: JsonObject): ToolOutput {
        val text = args.str("text") ?: throw ToolException("Parâmetro obrigatório ausente: text")
        return ToolOutput(HarnessAccessibilityService.require().typeText(text, args.int("index"), args.bool("append") == true))
    }
}

private object Swipe : Tool {
    override val name = "swipe"
    override val baseRisk = Risk.MEDIUM
    override val description = "Desliza o dedo de (x1,y1) até (x2,y2)."
    override val parameters = schema {
        integer("x1", "X inicial", required = true)
        integer("y1", "Y inicial", required = true)
        integer("x2", "X final", required = true)
        integer("y2", "Y final", required = true)
        integer("duration_ms", "Duração (padrão 350)")
    }
    override suspend fun execute(args: JsonObject): ToolOutput {
        HarnessAccessibilityService.require().swipe(
            args.reqInt("x1"), args.reqInt("y1"), args.reqInt("x2"), args.reqInt("y2"), (args.int("duration_ms") ?: 350).toLong(),
        )
        delay(SETTLE_MS)
        return ToolOutput("Deslize executado.")
    }
}

private object Scroll : Tool {
    override val name = "scroll"
    override val description = "Rola o conteúdo da tela. direction=down mostra o que está abaixo."
    override val parameters = schema {
        string("direction", "Direção", required = true, enum = listOf("up", "down", "left", "right"))
    }
    override suspend fun execute(args: JsonObject): ToolOutput {
        val service = HarnessAccessibilityService.require()
        val (w, h) = service.screenSize()
        val cx = w / 2
        val cy = h / 2
        val dy = (h * 0.30).toInt()
        val dx = (w * 0.35).toInt()
        when (args.reqStr("direction")) {
            "down" -> service.swipe(cx, cy + dy, cx, cy - dy, 400)
            "up" -> service.swipe(cx, cy - dy, cx, cy + dy, 400)
            "right" -> service.swipe(cx + dx, cy, cx - dx, cy, 400)
            "left" -> service.swipe(cx - dx, cy, cx + dx, cy, 400)
            else -> throw ToolException("Direção inválida.")
        }
        delay(SETTLE_MS)
        return ToolOutput("Rolagem feita.")
    }
}

private object PressKey : Tool {
    override val name = "press_key"
    override val description = "Botões/ações do sistema. screenshot_to_gallery tira um print e SALVA NA GALERIA do celular: use só se o usuário pedir para salvar um print."
    override val parameters = schema {
        string(
            "key", "Ação", required = true,
            enum = listOf("back", "home", "recents", "notifications", "quick_settings", "enter", "lock_screen", "power_dialog", "screenshot_to_gallery"),
        )
    }
    override fun mustApprove(args: JsonObject): Boolean = when (args.str("key")) {
        // A system screenshot lands in the user's gallery: never without them seeing it.
        "lock_screen", "power_dialog", "screenshot_to_gallery" -> true
        // Enter sends the message or submits the form when a send/pay/confirm control is on screen.
        "enter" -> runCatching { HarnessAccessibilityService.instance?.hasVisibleSensitiveControl() }.getOrNull() == true
        else -> false
    }

    override fun risk(args: JsonObject): Risk = when {
        mustApprove(args) -> Risk.HIGH
        args.str("key") == "enter" -> Risk.MEDIUM
        else -> Risk.LOW
    }

    override fun approvalDetail(args: JsonObject): String? {
        if (args.str("key") == "screenshot_to_gallery") return "Tirar um print da tela e salvar na galeria do celular"
        if (args.str("key") != "enter") return null
        val service = HarnessAccessibilityService.instance ?: return null
        return SensitiveActions.describeTap(listOf("Enter (enviar)"), service.foregroundPackage(), runCatching { service.formSnapshot() }.getOrDefault(""))
            .replace("Tocar em", "Pressionar")
    }
    override suspend fun execute(args: JsonObject): ToolOutput {
        val result = HarnessAccessibilityService.require().globalKey(args.reqStr("key"))
        delay(SETTLE_MS)
        return ToolOutput(result)
    }
}
