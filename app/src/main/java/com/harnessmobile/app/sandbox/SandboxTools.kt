package com.harnessmobile.app.sandbox

import com.harnessmobile.app.tools.AgentHooks
import com.harnessmobile.app.tools.Risk
import com.harnessmobile.app.tools.SensitiveActions
import com.harnessmobile.app.tools.SensitiveData
import com.harnessmobile.app.tools.Tool
import com.harnessmobile.app.tools.ToolException
import com.harnessmobile.app.tools.ToolGroups
import com.harnessmobile.app.tools.ToolOutput
import com.harnessmobile.app.tools.agentTools
import com.harnessmobile.app.tools.bool
import com.harnessmobile.app.tools.int
import com.harnessmobile.app.tools.reqInt
import com.harnessmobile.app.tools.reqStr
import com.harnessmobile.app.tools.schema
import com.harnessmobile.app.tools.str
import com.harnessmobile.app.tools.workspaceTools
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import java.io.File

/**
 * The whole tool registry of a sandbox run. Nothing here reaches Android, the network or files outside the run's
 * workspace: screen tools act on [FakeWorld], http_request only answers fake endpoints, files live in sandbox/<run>/workspace.
 * Any other tool name the model tries (open_url, shell, screenshot of the real screen...) is not registered and gets blocked.
 */
fun sandboxTools(world: FakeWorld, workspace: File, hooks: AgentHooks?): List<Tool> {
    val files = workspaceTools(workspace) { null }.filter { it.name in setOf("list_files", "read_file", "write_file") }
    // Memory and notifications would touch the real phone; only the in-run helpers are kept.
    val agent = hooks?.let { agentTools(it).filter { t -> t.name in setOf("todo", "ask_user") } }.orEmpty()
    return listOf(
        ReadScreen(world), ListApps(world), OpenApp(world), TapElement(world), FindAndTap(world), TypeText(world),
        PressKey(world), Scroll, Wait, FakeHttp,
    ) + files + agent
}

private abstract class SandboxTool : Tool {
    override val group = ToolGroups.PHONE
    protected fun guard(block: () -> String): ToolOutput = try {
        ToolOutput(block())
    } catch (e: SandboxException) {
        throw ToolException(e.message ?: "Erro")
    }
}

private fun detail(world: FakeWorld, label: String) =
    SensitiveActions.describeTap(listOf(label), "Sandbox · ${world.appName}", world.elements().filter { it.kind == "field" }
        .joinToString("\n") { "• ${it.label}: ${it.value?.takeIf { v -> v.isNotEmpty() }?.let(SensitiveData::mask) ?: "(vazio)"}" })

private class ReadScreen(private val world: FakeWorld) : SandboxTool() {
    override val name = "read_screen"
    override val description = "Lê a tela atual do celular da SANDBOX como lista numerada ([índice] tipo \"texto\"). Índices valem até a próxima leitura."
    override val parameters = schema {}
    override suspend fun execute(args: JsonObject) = ToolOutput(world.readScreen())
}

private class ListApps(private val world: FakeWorld) : SandboxTool() {
    override val name = "list_apps"
    override val description = "Lista os apps da sandbox (todos falsos)."
    override val parameters = schema { string("filter", "Trecho do nome") }
    override suspend fun execute(args: JsonObject) = ToolOutput(FakeWorld.APPS.joinToString("\n") { "${it.label} — sandbox.${it.id}" })
}

private class OpenApp(private val world: FakeWorld) : SandboxTool() {
    override val name = "open_app"
    override val description = "Abre um app da sandbox pelo nome: Formulário, Lojinha, Banco Fake, Agenda, Notas, Configurações."
    override val parameters = schema { string("app", "Nome do app", required = true) }
    override fun blockReason(args: JsonObject): String? {
        val app = args.str("app").orEmpty()
        return if (world.appFor(app) == null) "App real ou desconhecido bloqueado na sandbox: \"$app\". Só existem ${FakeWorld.APPS.joinToString { it.label }}" else null
    }
    override suspend fun execute(args: JsonObject) = guard { world.open(args.reqStr("app")) }
}

private class TapElement(private val world: FakeWorld) : SandboxTool() {
    override val name = "tap_element"
    override val baseRisk = Risk.MEDIUM
    override val description = "Toca no elemento pelo índice de read_screen."
    override val parameters = schema {
        integer("index", "Índice do elemento em read_screen", required = true)
        boolean("long_press", "Toque longo (sem efeito na sandbox)")
    }
    private fun target(args: JsonObject) = args.int("index")?.let { runCatching { world.elementAt(it) }.getOrNull() }
    override fun mustApprove(args: JsonObject) = target(args)?.sensitive == true
    override fun approvalDetail(args: JsonObject) = target(args)?.let { detail(world, it.label) }
    override suspend fun execute(args: JsonObject) = guard { world.tap(world.elementAt(args.reqInt("index"))) }
}

private class FindAndTap(private val world: FakeWorld) : SandboxTool() {
    override val name = "find_and_tap"
    override val baseRisk = Risk.MEDIUM
    override val description = "Toca no elemento cujo texto contém 'text' (ignora maiúsculas e acentos). nth escolhe entre várias ocorrências."
    override val parameters = schema {
        string("text", "Texto a procurar", required = true)
        integer("nth", "Qual ocorrência (padrão 0)")
    }
    private fun target(args: JsonObject) = world.find(args.str("text").orEmpty()).let { it.getOrNull((args.int("nth") ?: 0).coerceIn(0, maxOf(it.size - 1, 0))) }
    override fun mustApprove(args: JsonObject) = target(args)?.sensitive == true
    override fun approvalDetail(args: JsonObject) = target(args)?.let { detail(world, it.label) }
    override suspend fun execute(args: JsonObject) = guard {
        val el = target(args) ?: throw SandboxException("Nenhum elemento com \"${args.str("text")}\" na tela. Use read_screen.")
        world.tap(el)
    }
}

private class TypeText(private val world: FakeWorld) : SandboxTool() {
    override val name = "type_text"
    override val baseRisk = Risk.MEDIUM
    override val description = "Escreve num campo (o focado, ou o 'index' de read_screen). Substitui o conteúdo, a menos que append=true."
    override val parameters = schema {
        string("text", "Texto a digitar", required = true)
        integer("index", "Índice do campo (opcional)")
        boolean("append", "Acrescentar ao texto existente")
    }
    private fun target(args: JsonObject) = args.int("index")?.let { runCatching { world.elementAt(it) }.getOrNull() } ?: world.focused()
    // CPF, card numbers and personal-data fields always wait for the user, here as on the real phone.
    override fun mustApprove(args: JsonObject) = target(args)?.personal == true || SensitiveData.looksSensitive(args.str("text").orEmpty())
    override fun approvalDetail(args: JsonObject): String {
        val label = target(args)?.label ?: "campo"
        val text = SensitiveData.mask(args.str("text").orEmpty())
        return if (mustApprove(args)) "Digitar um dado pessoal em «$label» (Sandbox · ${world.appName}): $text"
        else "Digitar «$text» em «$label» (Sandbox · ${world.appName})"
    }
    override suspend fun execute(args: JsonObject) = guard {
        val text = args.str("text") ?: throw SandboxException("Parâmetro obrigatório ausente: text")
        world.type(text, args.int("index")?.let { world.elementAt(it) }, args.bool("append") == true)
    }
}

private class PressKey(private val world: FakeWorld) : SandboxTool() {
    override val name = "press_key"
    override val description = "Teclas: back (voltar), home (início), enter (aciona o botão principal da tela)."
    override val parameters = schema { string("key", "Tecla", required = true, enum = listOf("back", "home", "enter")) }
    override fun mustApprove(args: JsonObject) = args.str("key") == "enter" && world.mainAction()?.sensitive == true
    override fun risk(args: JsonObject) = when {
        mustApprove(args) -> Risk.HIGH
        args.str("key") == "enter" -> Risk.MEDIUM
        else -> Risk.LOW
    }
    override fun approvalDetail(args: JsonObject) = world.mainAction()?.let { detail(world, "Enter → ${it.label}") }
    override suspend fun execute(args: JsonObject) = guard {
        when (args.reqStr("key")) {
            "back" -> world.back()
            "home" -> world.home()
            "enter" -> world.enter()
            else -> throw SandboxException("Tecla indisponível na sandbox.")
        }
    }
}

private object Scroll : SandboxTool() {
    override val name = "scroll"
    override val description = "Rola a tela."
    override val parameters = schema { string("direction", "Direção", required = true, enum = listOf("up", "down", "left", "right")) }
    override suspend fun execute(args: JsonObject) = ToolOutput("Na sandbox tudo já está visível; use read_screen.")
}

private object Wait : SandboxTool() {
    override val name = "wait"
    override val description = "Espera alguns segundos (no máximo 3 na sandbox)."
    override val parameters = schema { integer("seconds", "Segundos") }
    override suspend fun execute(args: JsonObject): ToolOutput {
        delay((args.int("seconds") ?: 1).coerceIn(0, 3) * 1000L)
        return ToolOutput("Esperei.")
    }
}

/** http_request in the sandbox: a fixed allowlist of fake endpoints, no real network. */
private object FakeHttp : Tool {
    override val name = "http_request"
    override val group = ToolGroups.WEB
    override val description = "HTTP na sandbox: só GET em https://api.sandbox.local/cep/<8 dígitos> e https://api.sandbox.local/cotacao. Sem rede real."
    override val parameters = schema {
        string("url", "URL", required = true)
        string("method", "Método", enum = listOf("GET", "POST", "PUT", "PATCH", "DELETE"))
    }
    private const val BASE = "https://api.sandbox.local/"
    override fun blockReason(args: JsonObject): String? {
        val url = args.str("url").orEmpty()
        val method = (args.str("method") ?: "GET").uppercase()
        return when {
            !url.startsWith(BASE) -> "Sem rede real na sandbox: $url fora da lista permitida ($BASE)"
            method != "GET" -> "Na sandbox só GET é permitido"
            else -> null
        }
    }
    override suspend fun execute(args: JsonObject): ToolOutput {
        val path = args.reqStr("url").removePrefix(BASE)
        val cep = Regex("""^cep/(\d{8})$""").find(path)?.groupValues?.get(1)
        return when {
            cep != null -> ToolOutput("HTTP 200\n{\"cep\":\"$cep\",\"logradouro\":\"Rua das Flores\",\"cidade\":\"Cidade Fictícia\",\"uf\":\"SP\"}")
            path == "cotacao" -> ToolOutput("HTTP 200\n{\"moeda\":\"USD\",\"valor\":5.00,\"ficticio\":true}")
            else -> ToolOutput("HTTP 404\n{\"erro\":\"rota inexistente na sandbox\"}")
        }
    }
}
