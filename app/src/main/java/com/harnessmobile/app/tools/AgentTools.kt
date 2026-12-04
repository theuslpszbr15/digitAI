package com.harnessmobile.app.tools

import com.harnessmobile.app.data.MemoryStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class Todo(val id: Int, val text: String, val done: Boolean = false)

/** What agent-level tools need from the running session. */
interface AgentHooks {
    suspend fun ask(question: String, options: List<String>): String
    fun notify(title: String, text: String)
    var todos: List<Todo>
    val memory: MemoryStore
}

fun agentTools(hooks: AgentHooks): List<Tool> = listOf(TodoTool(hooks), AskUser(hooks), Notify(hooks), MemorySave(hooks), MemoryDelete(hooks))

private abstract class AgentTool : Tool {
    override val group = ToolGroups.AGENT
}

private class TodoTool(private val hooks: AgentHooks) : AgentTool() {
    override val name = "todo"
    override val description =
        "Lista de passos desta conversa. Em tarefas com 3+ etapas, crie os passos antes e marque cada um ao concluir. " +
            "Ações: list, add (text), toggle (id), clear."
    override val parameters = schema {
        string("action", "Ação", required = true, enum = listOf("list", "add", "toggle", "clear"))
        string("text", "Texto do passo (add)")
        integer("id", "Id do passo (toggle)")
    }

    override suspend fun execute(args: JsonObject): ToolOutput {
        when (args.reqStr("action")) {
            "add" -> {
                val text = args.reqStr("text")
                hooks.todos = hooks.todos + Todo((hooks.todos.maxOfOrNull { it.id } ?: 0) + 1, text.take(200))
            }
            "toggle" -> {
                val id = args.reqInt("id")
                if (hooks.todos.none { it.id == id }) throw ToolException("Passo $id não existe.")
                hooks.todos = hooks.todos.map { if (it.id == id) it.copy(done = !it.done) else it }
            }
            "clear" -> hooks.todos = emptyList()
            "list" -> Unit
            else -> throw ToolException("Ação inválida.")
        }
        return ToolOutput(render(hooks.todos))
    }

    private fun render(todos: List<Todo>) =
        if (todos.isEmpty()) "(lista vazia)" else todos.joinToString("\n") { "${if (it.done) "[x]" else "[ ]"} ${it.id}. ${it.text}" }
}

private class AskUser(private val hooks: AgentHooks) : AgentTool() {
    override val name = "ask_user"
    override val description =
        "Pergunta algo ao usuário e espera a resposta. Use quando faltar informação ou houver escolha (qual contato, qual conta, confirmar compra). " +
            "Dê de 2 a 5 opções curtas quando possível; o usuário também pode escrever livremente."
    override val parameters = schema {
        string("question", "Pergunta curta e direta", required = true)
        stringArray("options", "Opções sugeridas (opcional)")
    }

    override suspend fun execute(args: JsonObject): ToolOutput {
        val answer = hooks.ask(args.reqStr("question"), args.strings("options").map { it.take(80) }.take(6))
        return ToolOutput("Resposta do usuário: $answer")
    }
}

private class Notify(private val hooks: AgentHooks) : AgentTool() {
    override val name = "notify"
    override val description = "Mostra uma notificação no celular (ex.: avisar quando uma tarefa longa terminar ou um lembrete)."
    override val parameters = schema {
        string("title", "Título", required = true)
        string("text", "Texto")
    }

    override suspend fun execute(args: JsonObject): ToolOutput {
        hooks.notify(args.reqStr("title").take(80), args.str("text").orEmpty().take(400))
        return ToolOutput("Notificação enviada.")
    }
}

private class MemorySave(private val hooks: AgentHooks) : AgentTool() {
    override val name = "memory_save"
    override val description =
        "Guarda um fato duradouro sobre o usuário ou preferências (ex.: \"prefere o Chrome\", \"o contato Mãe é Maria\"). " +
            "Fica disponível em todas as conversas. Não guarde senhas nem dados sensíveis."
    override val parameters = schema { string("text", "Fato em uma frase", required = true) }

    override suspend fun execute(args: JsonObject): ToolOutput {
        val fact = try {
            hooks.memory.add(args.reqStr("text"))
        } catch (e: IllegalArgumentException) {
            throw ToolException(e.message ?: "Inválido")
        }
        return ToolOutput("Memorizado (id ${fact.id}).")
    }
}

private class MemoryDelete(private val hooks: AgentHooks) : AgentTool() {
    override val name = "memory_delete"
    override val description = "Apaga um fato da memória pelo id (veja a seção MEMÓRIA do prompt)."
    override val parameters = schema { string("id", "Id do fato", required = true) }

    override suspend fun execute(args: JsonObject): ToolOutput {
        if (!hooks.memory.remove(args.reqStr("id"))) throw ToolException("Id não encontrado.")
        return ToolOutput("Apagado da memória.")
    }
}
