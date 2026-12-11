package com.harnessmobile.app.tools

import com.harnessmobile.app.llm.ImageData
import com.harnessmobile.app.pc.PcException
import com.harnessmobile.app.pc.PcLink
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Controlar o PC: the agent sees the computer paired in Configurações › Controlar o PC and clicks/types on it.
 * Only offered when a PC is paired. The first action on the PC in each task asks the user.
 */
fun pcTools(link: PcLink): List<Tool> {
    val state = PcToolState()
    return listOf(PcScreenshot(link, state), PcClick(link, state), PcType(link, state), PcKey(link, state), PcScroll(link, state))
}

/** Size of the last image the model saw, to turn its pixel coordinates back into a spot on the screen. */
class PcToolState { @Volatile var imageW = 0; @Volatile var imageH = 0 }

private abstract class PcAction(protected val link: PcLink, protected val state: PcToolState) : Tool {
    override val baseRisk = Risk.MEDIUM
    override fun mustApprove(args: JsonObject) = !RunFlags.pcApproved
    override fun approvalDetail(args: JsonObject) = "Mexer no computador ${link.name.ifBlank { "conectado" }} nesta tarefa (cliques, digitação e teclas). Só pergunto uma vez por tarefa."

    protected suspend fun send(action: JsonObject): ToolOutput {
        RunFlags.pcApproved = true
        val result = try { link.input(action) } catch (e: PcException) { throw ToolException(e.message ?: "PC não respondeu") }
        if (result != "ok") throw ToolException("O PC respondeu: $result")
        return ToolOutput("Feito no PC. Use pc_screenshot para conferir.")
    }

    protected fun at(args: JsonObject): Pair<Double, Double> {
        if (state.imageW <= 0) throw ToolException("Chame pc_screenshot antes, para saber onde clicar.")
        return PcLink.fraction(args.reqInt("x"), args.reqInt("y"), state.imageW, state.imageH)
    }
}

private class PcScreenshot(private val link: PcLink, private val state: PcToolState) : Tool {
    override val name = "pc_screenshot"
    override val description = "Captura a tela do computador conectado (Controlar o PC). Use antes de clicar e depois para conferir."
    override val parameters = schema {}
    override suspend fun execute(args: JsonObject): ToolOutput {
        val frame = try { link.frame() } catch (e: PcException) { throw ToolException(e.message ?: "PC não respondeu") }
            ?: return ToolOutput("O Windows está escondendo a tela (tela de bloqueio ou pedido de administrador). Peça ao usuário para desbloquear o PC.")
        val bmp = android.graphics.BitmapFactory.decodeByteArray(frame.jpeg, 0, frame.jpeg.size)
        state.imageW = bmp?.width ?: 0; state.imageH = bmp?.height ?: 0
        bmp?.recycle()
        val image = ImageData(android.util.Base64.encodeToString(frame.jpeg, android.util.Base64.NO_WRAP), "image/jpeg")
        return ToolOutput("Tela do PC ${link.name}: imagem ${state.imageW}x${state.imageH} (tela real ${frame.width}x${frame.height}). " +
            "Para clicar, passe x,y em pixels DESTA imagem para pc_click. O círculo azul é o mouse.", image)
    }
}

private class PcClick(link: PcLink, state: PcToolState) : PcAction(link, state) {
    override val name = "pc_click"
    override val description = "Clica no computador conectado no ponto x,y (pixels da última pc_screenshot). button: left (padrão), right ou middle; double: clique duplo."
    override val parameters = schema {
        integer("x", "X na imagem da pc_screenshot", required = true)
        integer("y", "Y na imagem da pc_screenshot", required = true)
        string("button", "Botão", enum = listOf("left", "right", "middle"))
        boolean("double", "Clique duplo")
    }
    override suspend fun execute(args: JsonObject): ToolOutput {
        val (x, y) = at(args)
        return send(buildJsonObject { put("type", "click"); put("x", x); put("y", y); put("button", args.str("button") ?: "left"); put("double", args.bool("double") == true) })
    }
}

private class PcType(link: PcLink, state: PcToolState) : PcAction(link, state) {
    override val name = "pc_type"
    override val description = "Digita texto no computador conectado, onde o cursor estiver (clique no campo antes). Quebra de linha aperta Enter."
    override val parameters = schema { string("text", "Texto", required = true) }
    override suspend fun execute(args: JsonObject) = send(buildJsonObject { put("type", "text"); put("text", args.reqStr("text").take(4_000)) })
}

private class PcKey(link: PcLink, state: PcToolState) : PcAction(link, state) {
    override val name = "pc_key"
    override val description = "Aperta teclas no computador conectado: enter, tab, esc, backspace, delete, setas (up/down/left/right), win, f1-f12, " +
        "ou combinações com + (ctrl+c, ctrl+v, alt+tab, ctrl+s, win+d)."
    override val parameters = schema { string("keys", "Tecla ou combinação", required = true) }
    override suspend fun execute(args: JsonObject) = send(buildJsonObject { put("type", "key"); put("keys", args.reqStr("keys").take(60)) })
}

private class PcScroll(link: PcLink, state: PcToolState) : PcAction(link, state) {
    override val name = "pc_scroll"
    override val description = "Rola a roda do mouse no computador conectado: notches positivos sobem, negativos descem (3 = um pouco). x,y opcionais (pixels da última pc_screenshot)."
    override val parameters = schema {
        integer("notches", "Quanto rolar", required = true)
        integer("x", "X opcional"); integer("y", "Y opcional")
    }
    override suspend fun execute(args: JsonObject): ToolOutput {
        val spot = if (args.int("x") != null && args.int("y") != null && state.imageW > 0) at(args) else null
        return send(buildJsonObject { put("type", "scroll"); put("dy", args.reqInt("notches")); put("x", spot?.first ?: -1.0); put("y", spot?.second ?: -1.0) })
    }
}
