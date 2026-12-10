package com.harnessmobile.app.routines

import com.harnessmobile.app.agent.ShortcutStep
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Calendar

/**
 * Rotinas visuais: a trigger block plus action blocks, built by tapping, no text to the model. A routine runs its
 * steps one by one through the same policy as the agent: sending, paying and deleting always ask, even here.
 */
@Serializable
data class Routine(
    val id: String,
    val name: String,
    val trigger: RoutineTrigger,
    val actions: List<RoutineAction>,
    /** Paused routines keep their blocks but never fire. New routines start paused until the user reviews them. */
    val enabled: Boolean = false,
    val lastRunAt: Long = 0,
)

/**
 * [kind]: "time" (HH:MM on [days], 1 = domingo … 7 = sábado, empty = every day), "wifi" (joining a Wi-Fi network;
 * [ssid] empty = any), "notification" (from [app], optionally containing [text]), "charging", "headset".
 */
@Serializable
data class RoutineTrigger(val kind: String, val time: String = "", val days: List<Int> = emptyList(), val ssid: String = "", val app: String = "", val text: String = "")

/** [kind]: open_app, tap, type, message, media ([text] = play, pause, next, previous), wait, back, home. */
@Serializable
data class RoutineAction(val kind: String, val app: String = "", val text: String = "", val contact: String = "", val field: String = "", val seconds: Int = 0)

object RoutineRules {
    val TRIGGERS = setOf("time", "wifi", "notification", "charging", "headset")
    val ACTIONS = setOf("open_app", "tap", "type", "message", "media", "wait", "back", "home")
    val MEDIA = mapOf("play" to "Tocar música", "pause" to "Pausar música", "next" to "Próxima música", "previous" to "Música anterior")
    private val DAY = listOf("", "dom", "seg", "ter", "qua", "qui", "sex", "sáb")

    /** The phone steps a routine runs, in order. A message ends with a tap on Enviar, which always asks for approval. */
    fun steps(r: Routine): List<ShortcutStep> = r.actions.flatMap { a ->
        when (a.kind) {
            "open_app" -> listOf(step("open_app") { put("app", a.app) })
            "tap" -> listOf(step("find_and_tap") { put("text", a.text) })
            "type" -> listOf(step("type_text") { put("text", a.text); if (a.field.isNotBlank()) put("field", a.field) })
            "message" -> listOf(
                step("open_app") { put("app", a.app.ifBlank { "WhatsApp" }) },
                step("find_and_tap") { put("text", a.contact) },
                step("type_text") { put("text", a.text) },
                step("find_and_tap") { put("text", "Enviar") },
            )
            "wait" -> listOf(step("wait") { put("seconds", a.seconds.coerceIn(1, 60)) })
            "media" -> listOf(step("media_control") { put("action", a.text.takeIf { it in MEDIA } ?: "play"); if (a.app.isNotBlank()) put("app", a.app) })
            "back" -> listOf(step("press_key") { put("key", "back") })
            "home" -> listOf(step("press_key") { put("key", "home") })
            else -> emptyList()
        }
    }

    private fun step(tool: String, args: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) = ShortcutStep(tool, buildJsonObject(args))

    /** Problems that keep a routine from being turned on; empty means it can be activated. */
    fun problems(r: Routine): List<String> = buildList {
        if (r.name.isBlank()) add("Dê um nome à rotina")
        if (r.trigger.kind !in TRIGGERS) add("Escolha quando ela roda")
        if (r.trigger.kind == "time" && !Regex("""^([01]\d|2[0-3]):[0-5]\d$""").matches(r.trigger.time)) add("Horário inválido (use HH:MM)")
        if (r.trigger.kind == "notification" && r.trigger.app.isBlank()) add("Escolha o app da notificação")
        if (r.actions.isEmpty()) add("Adicione pelo menos uma ação")
        r.actions.forEachIndexed { i, a ->
            val n = i + 1
            when (a.kind) {
                "open_app" -> if (a.app.isBlank()) add("Ação $n: escolha o app")
                "tap" -> if (a.text.isBlank()) add("Ação $n: diga em qual texto tocar")
                "type" -> if (a.text.isBlank()) add("Ação $n: escreva o texto")
                "message" -> if (a.contact.isBlank() || a.text.isBlank()) add("Ação $n: contato e mensagem")
                !in ACTIONS -> add("Ação $n: tipo desconhecido")
            }
            if (com.harnessmobile.app.ime.ImeAssist.containsSensitive(a.text)) add("Ação $n: rotinas não guardam CPF, cartão ou senha")
        }
    }

    fun describeTrigger(t: RoutineTrigger): String = when (t.kind) {
        "time" -> "Às ${t.time}" + if (t.days.isEmpty() || t.days.size == 7) ", todo dia" else ", " + t.days.sorted().joinToString { DAY.getOrElse(it) { "?" } }
        "wifi" -> if (t.ssid.isBlank()) "Ao conectar em qualquer Wi-Fi" else "Ao chegar no Wi-Fi “${t.ssid}”"
        "notification" -> "Quando chegar notificação de ${t.app}" + if (t.text.isNotBlank()) " com “${t.text}”" else ""
        "charging" -> "Ao começar a carregar"
        "headset" -> "Ao conectar o fone"
        else -> "Gatilho desconhecido"
    }

    /** One line per action, with what will ask for approval: the preview shown before activating. */
    fun describe(r: Routine): List<String> = r.actions.map { a ->
        when (a.kind) {
            "open_app" -> "Abrir ${a.app}"
            "tap" -> "Tocar em “${a.text}”"
            "type" -> "Digitar “${a.text}”" + if (a.field.isNotBlank()) " em ${a.field}" else ""
            "message" -> "Mandar “${a.text}” para ${a.contact} no ${a.app.ifBlank { "WhatsApp" }} (pede sua aprovação antes de enviar)"
            "wait" -> "Esperar ${a.seconds.coerceIn(1, 60)} s"
            "media" -> (MEDIA[a.text] ?: MEDIA.getValue("play")) + (if (a.app.isNotBlank()) " no ${a.app}" else "") + ", sem abrir o app"
            "back" -> "Voltar"
            "home" -> "Ir para a tela inicial"
            else -> a.kind
        }
    }

    /** Next time a "time" trigger fires after [now], in the phone's time zone; null for other kinds or a bad time. */
    fun nextTime(t: RoutineTrigger, now: Long, cal: Calendar = Calendar.getInstance()): Long? {
        if (t.kind != "time") return null
        val (h, m) = t.time.split(":").mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 } ?: return null
        cal.timeInMillis = now
        cal.set(Calendar.HOUR_OF_DAY, h); cal.set(Calendar.MINUTE, m); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
        repeat(8) {
            if (cal.timeInMillis > now && (t.days.isEmpty() || cal.get(Calendar.DAY_OF_WEEK) in t.days)) return cal.timeInMillis
            cal.add(Calendar.DAY_OF_MONTH, 1)
        }
        return null
    }

    /** Whether a notification from [pkg]/[label] with [content] matches a notification trigger. */
    fun matchesNotification(t: RoutineTrigger, pkg: String, label: String, content: String): Boolean =
        t.kind == "notification" && (t.app.equals(pkg, true) || t.app.equals(label, true)) &&
            (t.text.isBlank() || content.contains(t.text, ignoreCase = true))
}
