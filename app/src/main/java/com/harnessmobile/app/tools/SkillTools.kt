package com.harnessmobile.app.tools

import com.harnessmobile.app.data.SettingsRepository
import com.harnessmobile.app.data.Skill
import kotlinx.serialization.json.JsonObject

/** Skills: the prompt lists names and descriptions; the instructions come in only when the agent asks for them. */
fun skillTools(settings: SettingsRepository): List<Tool> = listOf(LoadSkill(settings), SaveSkill(settings))

private class LoadSkill(private val settings: SettingsRepository) : Tool {
    override val name = "load_skill"
    override val group = ToolGroups.AGENT
    override val description = "Carrega as instruções completas de uma skill da lista SKILLS do prompt. Use antes de começar uma tarefa que combine com a descrição dela."
    override val parameters = schema { string("name", "Nome da skill", required = true) }
    override suspend fun execute(args: JsonObject): ToolOutput {
        val q = args.reqStr("name").trim()
        val all = settings.settings.value.skills.filter { it.enabled }
        val skill = all.firstOrNull { it.name.equals(q, true) } ?: all.firstOrNull { it.name.contains(q, true) || q.contains(it.name, true) }
            ?: throw ToolException("Não há skill \"$q\". Skills: ${all.joinToString { it.name }.ifEmpty { "nenhuma" }}")
        return ToolOutput("SKILL ${skill.name}\n\n${skill.body}")
    }
}

private class SaveSkill(private val settings: SettingsRepository) : Tool {
    override val name = "save_skill"
    override val group = ToolGroups.AGENT
    override val baseRisk = Risk.MEDIUM
    override val description = "Salva (ou atualiza) uma skill: instruções reutilizáveis que você aprendeu sobre um app ou tipo de tarefa " +
        "(onde ficam os menus, a ordem certa, armadilhas). Use quando o usuário pedir ou depois de descobrir algo difícil. Sem senhas nem dados pessoais."
    override val parameters = schema {
        string("name", "Nome curto, ex.: Alight Motion", required = true)
        string("description", "Quando usar, em uma frase", required = true)
        string("instructions", "As instruções, em markdown", required = true)
    }
    override fun needsApproval(args: JsonObject) = true
    override fun approvalDetail(args: JsonObject) = "Salvar a skill \"${args.str("name")}\": ${args.str("description")}\n\n${args.str("instructions").orEmpty().take(600)}"
    override suspend fun execute(args: JsonObject): ToolOutput {
        val name = args.reqStr("name").trim().take(60)
        val body = SensitiveData.mask(args.reqStr("instructions")).take(40_000)
        settings.update { s ->
            val old = s.skills.firstOrNull { it.name.equals(name, true) }
            val skill = Skill(old?.id ?: java.util.UUID.randomUUID().toString().take(8), name, args.reqStr("description").take(400), body, source = "agente")
            s.copy(skills = s.skills.filterNot { it.id == skill.id } + skill)
        }
        return ToolOutput("Skill \"$name\" salva. Ela aparece em Configurações › Skills.")
    }
}
