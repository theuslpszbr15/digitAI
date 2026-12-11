package com.harnessmobile.app.tools

import com.harnessmobile.app.HarnessApp
import com.harnessmobile.app.routines.Routine
import com.harnessmobile.app.routines.RoutineAction
import com.harnessmobile.app.routines.RoutineEngine
import com.harnessmobile.app.routines.RoutineRules
import com.harnessmobile.app.routines.RoutineTrigger
import kotlinx.serialization.json.JsonObject
import java.text.Normalizer
import java.util.UUID

/**
 * Rotina por voz: "toda vez que eu conectar o fone, dá play no Spotify" becomes the same trigger + blocks the
 * Rotinas screen builds. It is saved paused; the user reviews the preview and turns it on there.
 */
class CreateRoutine(private val app: HarnessApp) : Tool {
    override val name = "create_routine"
    override val group = ToolGroups.AGENT
    override val description = "Cria uma rotina (gatilho + ações em blocos) quando o usuário pedir algo que deve acontecer sozinho " +
        "(\"toda vez que…\", \"quando eu chegar…\", \"todo dia às…\"). A rotina nasce pausada; o usuário ativa em Configurações › Rotinas. " +
        "Gatilhos: time (time HH:MM, days), wifi (ssid; vazio = qualquer), notification (app, text), charging, headset. " +
        "Ações: open_app (app), media (text = play|pause|next|previous, app = player opcional; toca sem abrir o app), tap (text do botão), " +
        "type (text, field), message (app, contact, text; pede aprovação antes de enviar), wait (seconds), back, home. " +
        "Para música prefira media, não open_app + tap."
    override val parameters = schema {
        string("name", "Nome curto da rotina", required = true)
        string("trigger", "Quando roda", required = true, enum = RoutineRules.TRIGGERS.toList())
        string("time", "HH:MM, para trigger=time")
        stringArray("days", "Dias para trigger=time: dom, seg, ter, qua, qui, sex, sáb (vazio = todo dia)")
        string("ssid", "Nome do Wi-Fi, para trigger=wifi")
        string("app", "App da notificação, para trigger=notification")
        string("text", "Texto que a notificação deve conter (opcional)")
        objectArray("actions", "Blocos de ação, em ordem", required = true) {
            string("kind", "Tipo", required = true, enum = RoutineRules.ACTIONS.toList())
            string("app", "App (open_app, message, media)")
            string("text", "Texto (tap, type, message) ou play/pause/next/previous (media)")
            string("contact", "Contato (message)")
            string("field", "Campo onde digitar (type)")
            integer("seconds", "Segundos (wait)")
        }
    }

    override suspend fun execute(args: JsonObject): ToolOutput {
        val r = build(args)
        val problems = RoutineRules.problems(r)
        app.settings.update { s -> s.copy(routines = s.routines + r) }
        RoutineEngine.rescheduleAll(app)
        return ToolOutput(buildString {
            appendLine("Rotina \"${r.name}\" criada e PAUSADA (o usuário ativa em Configurações › Rotinas).")
            appendLine("Quando: ${RoutineRules.describeTrigger(r.trigger)}")
            RoutineRules.describe(r).forEachIndexed { i, s -> appendLine("${i + 1}. $s") }
            if (problems.isNotEmpty()) appendLine("Falta ajustar antes de ativar: ${problems.joinToString("; ")}")
            append("Diga ao usuário o resumo acima e que ele toque em Ativar na rotina depois de conferir.")
        })
    }

    companion object {
        private val DAYS = mapOf("dom" to 1, "seg" to 2, "ter" to 3, "qua" to 4, "qui" to 5, "sex" to 6, "sab" to 7)
        private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").trim()

        /** The routine described by the tool arguments; unknown blocks are dropped and the problems list says what is missing. */
        fun build(args: JsonObject): Routine {
            val kind = args.reqStr("trigger").trim().lowercase()
            if (kind !in RoutineRules.TRIGGERS) throw ToolException("Gatilho desconhecido: $kind. Use: ${RoutineRules.TRIGGERS.joinToString()}")
            val days = args.strings("days").mapNotNull { d -> d.trim().toIntOrNull()?.takeIf { it in 1..7 } ?: DAYS[norm(d).take(3)] }.distinct().sorted()
            val trigger = RoutineTrigger(
                kind = kind,
                time = args.str("time")?.trim().orEmpty().let { t -> Regex("""^(\d):""").replace(t) { "0${it.groupValues[1]}:" } },
                days = days, ssid = args.str("ssid")?.trim().orEmpty(), app = args.str("app")?.trim().orEmpty(), text = args.str("text")?.trim().orEmpty(),
            )
            val actions = args.array("actions").orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { a ->
                val k = a.str("kind")?.trim()?.lowercase() ?: return@mapNotNull null
                if (k !in RoutineRules.ACTIONS) return@mapNotNull null
                RoutineAction(
                    kind = k, app = a.str("app")?.trim().orEmpty(),
                    text = a.str("text")?.trim().orEmpty().let { if (k == "media") it.lowercase().ifBlank { "play" } else it },
                    contact = a.str("contact")?.trim().orEmpty(), field = a.str("field")?.trim().orEmpty(),
                    seconds = if (k == "wait") (a.int("seconds") ?: 3).coerceIn(1, 60) else 0,
                )
            }
            if (actions.isEmpty()) throw ToolException("Informe pelo menos uma ação válida em actions.")
            return Routine(UUID.randomUUID().toString().take(8), args.reqStr("name").trim().take(60), trigger, actions.take(30), enabled = false)
        }
    }
}
