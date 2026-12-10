package com.harnessmobile.app.car

import java.text.Normalizer

/** A notification the car mode may read: only from apps the user allowed. [canReply] when it has a reply action. */
data class CarMessage(val key: String, val app: String, val sender: String, val text: String, val canReply: Boolean)

/** What the car screen must do next. */
sealed interface CarStep {
    data class Say(val text: String, val thenListen: Boolean) : CarStep
    data class Send(val message: CarMessage, val reply: String) : CarStep
    data object Exit : CarStep
    data object Idle : CarStep
}

/**
 * The voice conversation of Modo carro. Pure state machine: reads a message, offers to reply, takes the dictation,
 * reads it back and only sends after a clear "sim". Anything else cancels the send.
 */
class CarDialog {
    private enum class State { IDLE, ANNOUNCED, DICTATING, CONFIRMING }

    private var state = State.IDLE
    private var current: CarMessage? = null
    private var draft = ""

    val busy get() = state != State.IDLE

    fun announce(m: CarMessage): CarStep {
        current = m
        state = if (m.canReply) State.ANNOUNCED else State.IDLE
        val head = "Mensagem de ${m.sender} no ${m.app}: ${m.text.take(400)}."
        return CarStep.Say(if (m.canReply) "$head Quer responder?" else head, thenListen = m.canReply)
    }

    fun heard(raw: String): CarStep {
        val t = norm(raw)
        if (EXIT.containsMatchIn(t)) { reset(); return CarStep.Exit }
        val m = current ?: return CarStep.Idle
        return when (state) {
            State.IDLE -> CarStep.Idle
            State.ANNOUNCED -> when {
                REPEAT.containsMatchIn(t) -> announce(m)
                YES_REPLY.containsMatchIn(t) -> { state = State.DICTATING; CarStep.Say("O que eu respondo?", thenListen = true) }
                else -> { reset(); CarStep.Say("Tudo bem.", thenListen = false) }
            }
            State.DICTATING -> {
                val text = raw.trim()
                if (text.isEmpty()) { reset(); CarStep.Say("Não entendi. Deixei sem resposta.", thenListen = false) }
                else { draft = text; state = State.CONFIRMING; CarStep.Say("Vou mandar para ${m.sender}: $text. Confirma?", thenListen = true) }
            }
            State.CONFIRMING -> if (CONFIRM.matches(t)) { val send = CarStep.Send(m, draft); reset(); send }
                else { reset(); CarStep.Say("Não enviei.", thenListen = false) }
        }
    }

    /** Silence or a recognizer error: never treated as a yes. */
    fun timeout(): CarStep { val was = state; reset(); return if (was == State.CONFIRMING) CarStep.Say("Não enviei.", false) else CarStep.Idle }

    private fun reset() { state = State.IDLE; current = null; draft = "" }

    companion object {
        private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("[^a-z ]"), " ").replace(Regex("\\s+"), " ").trim()
        private val EXIT = Regex("""\b(sair do modo carro|sai do modo carro|desligar modo carro|encerrar modo carro)\b""")
        private val REPEAT = Regex("""\b(repete|repetir|de novo|outra vez)\b""")
        private val YES_REPLY = Regex("""^(sim|quero|responde|responder|pode responder|bora|claro)\b""")
        /** Only a short, clear yes sends; "sim mas muda" or "não sim" do not. */
        private val CONFIRM = Regex("""^(sim|confirmo|confirma|pode mandar|pode enviar|manda|envia|enviar|isso|sim pode mandar|sim confirma)$""")
    }
}
