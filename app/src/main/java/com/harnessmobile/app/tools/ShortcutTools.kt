package com.harnessmobile.app.tools

import com.harnessmobile.app.agent.ShortcutRecorder
import com.harnessmobile.app.agent.ShortcutStore
import kotlinx.serialization.json.JsonObject

/** Replays a saved path; the agent loop runs it step by step through the policy (see AgentLoop.runShortcut). */
class RunShortcut : Tool {
    override val name = "run_shortcut"
    override val group = ToolGroups.AGENT
    override val description =
        "Repete um ATALHO salvo (caminho que você já fez antes, ex.: abrir o app e chegar no projeto) em segundos, sem precisar ler e pensar cada tela. " +
            "Use SEMPRE que um atalho da lista ATALHOS combinar com o começo do pedido; depois continue a partir da tela que ele devolve. " +
            "Se um passo falhar, ele para e devolve a tela atual."
    override val parameters = schema { string("name", "Nome do atalho, exatamente como na lista", required = true) }
    override suspend fun execute(args: JsonObject): ToolOutput = throw ToolException("run_shortcut só roda dentro de uma tarefa.")
}

/** Saves the actions done so far in this task as a named shortcut. */
class SaveShortcut(private val store: ShortcutStore, private val recorder: () -> ShortcutRecorder?) : Tool {
    override val name = "save_shortcut"
    override val group = ToolGroups.AGENT
    override val description =
        "Salva as ações que você fez ATÉ AGORA nesta tarefa como um atalho com nome, para repetir depois com run_shortcut. " +
            "Use quando chegar num lugar que o usuário volta sempre (ex.: \"Abrir Alight Motion no projeto Paisagem\"), antes de começar o trabalho em si. " +
            "Senhas, CPF e cartão nunca entram em atalhos."
    override val parameters = schema { string("name", "Nome curto que diga onde o atalho chega", required = true) }
    override suspend fun execute(args: JsonObject): ToolOutput {
        val rec = recorder() ?: throw ToolException("Nenhuma tarefa em andamento.")
        if (rec.unsafe) throw ToolException("Esta tarefa digitou um dado sensível; ela não vira atalho.")
        val sc = rec.shortcut(args.reqStr("name").trim().take(80), "agente") ?: throw ToolException("Ainda não há ações suficientes (mínimo 2) para um atalho.")
        val stored = store.save(sc)
        return ToolOutput("Atalho \"${stored.name}\" salvo com ${stored.steps.size} passos.")
    }
}
