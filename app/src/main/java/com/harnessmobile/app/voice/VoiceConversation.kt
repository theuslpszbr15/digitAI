package com.harnessmobile.app.voice

/**
 * The spoken side of Ok Digit with Conversa por voz, kept free of Android so every turn can be tested: the request is
 * read back and confirmed by voice, approvals of that run are asked out loud, the answer is spoken, and the next
 * request is heard without the wake phrase until "tchau" or silence. [WakeWordService] owns the recognizer, the voice
 * and the agent, and calls in here on the main thread.
 */
class VoiceConversation(private val port: Port) {
    enum class Phase { WAKE, REQUEST, CONFIRM, APPROVE, FOLLOW }

    interface Port {
        /** Conversa por voz is on. */
        val talk: Boolean
        /** Voz contínua has the microphone during runs and answers approvals itself. */
        val continuousVoice: Boolean
        val running: Boolean
        val outcomeId: Long?
        val approvalId: Long?
        fun speak(text: String, then: () -> Unit)
        fun listen(phase: Phase)
        /** Listens after [ms], unless the flow takes over again before. */
        fun listenLater(ms: Long, phase: Phase)
        /** Stops speech and listening and drops anything scheduled. */
        fun takeOver()
        /** Shows the request with Fazer / Cancelar; false when it cannot be shown (Accessibility off). */
        fun showCard(request: String, onRun: () -> Unit, onCancel: () -> Unit): Boolean
        fun hideCard()
        fun newConversation()
        fun send(request: String)
        fun resolveApproval(id: Long, allowed: Boolean)
        fun after(ms: Long, block: () -> Unit)
    }

    /** The request waiting for a yes (or a tap on the card). */
    var pending: String? = null; private set
    /** The run in progress was asked for here: its approvals are spoken and its answer is read out. */
    var voiceRun = false; private set
    private var askedApproval = -1L
    /** The card asked about is in a banking, shopping or e-mail app: only a tap approves it, whatever is heard later. */
    private var askedSensitive = false
    private var retries = 0

    /** A request was heard after the wake phrase: shown on the card and, with Conversa por voz, read back. */
    fun confirm(request: String) {
        port.takeOver()
        pending = request
        if (!port.showCard(request, onRun = { run(request, fresh = true) }, onCancel = { cancel() })) {
            pending = null
            port.listenLater(0, Phase.WAKE)
            return
        }
        if (port.talk) {
            retries = 0
            port.speak("Entendi: ${VoiceText.speakable(request, 140).trimEnd('.')}. Posso fazer?") { if (pending == request) port.listen(Phase.CONFIRM) }
        }
    }

    /** Cancelar on the card. */
    fun cancel() {
        port.takeOver()
        pending = null
        port.hideCard()
        port.listenLater(0, Phase.WAKE)
    }

    /** What the recognizer heard while listening for [phase]. */
    fun heard(phase: Phase, text: String) {
        when (phase) {
            Phase.CONFIRM -> confirmHeard(text)
            Phase.APPROVE -> approvalHeard(text)
            Phase.FOLLOW -> followHeard(text)
            Phase.WAKE, Phase.REQUEST -> Unit
        }
    }

    /** Silence or a recognizer error while listening for [phase]. */
    fun silence(phase: Phase) {
        when (phase) {
            // The card keeps its buttons: ask once more, then it waits for a tap; nothing runs without an answer.
            Phase.CONFIRM -> if (port.talk && pending != null && retries++ < 1) port.speak("Diga sim ou não.") { if (pending != null) port.listen(Phase.CONFIRM) }
            Phase.APPROVE -> approvalHeard("")
            Phase.FOLLOW -> followHeard("")
            Phase.WAKE, Phase.REQUEST -> Unit
        }
    }

    private fun confirmHeard(text: String) {
        val request = pending ?: return port.listenLater(0, Phase.WAKE)
        when (VoiceText.answer(text)) {
            VoiceText.Reply.YES -> run(request, fresh = true)
            VoiceText.Reply.NO, VoiceText.Reply.END -> {
                pending = null
                port.hideCard()
                port.speak("Tudo bem, não vou fazer.") { port.listenLater(0, Phase.WAKE) }
            }
            VoiceText.Reply.OTHER -> when {
                // Said another way: that becomes the request, read back again (twice at most, so background talk cannot loop it).
                text.length >= 3 && retries < 2 -> { val tries = retries + 1; confirm(text); retries = tries }
                retries++ < 1 -> port.listen(Phase.CONFIRM)
            }
        }
    }

    /** Runs a request heard here. The first one of a conversation opens a new chat; follow-ups continue it. */
    fun run(request: String, fresh: Boolean) {
        port.takeOver()
        pending = null
        port.hideCard()
        if (port.running) return port.listenLater(0, Phase.WAKE)
        if (fresh) port.newConversation()
        val before = port.outcomeId
        voiceRun = port.talk
        askedApproval = -1L
        askedSensitive = false
        port.send(request)
        // A request that never started (no model set up, say) must not leave a later run marked as a voice one.
        port.after(3_000) { if (voiceRun && !port.running && port.outcomeId == before) voiceRun = false }
        // Voz contínua has its own listener open during the run and would take spoken words as a correction.
        if (port.talk && !port.continuousVoice) port.speak("Certo.") { port.listenLater(0, Phase.WAKE) } else port.listenLater(1_000, Phase.WAKE)
    }

    /** The run asked for a permission: asked out loud only for runs started here, and never by voice in sensitive apps. */
    fun approvalAsked(id: Long, summary: String, sensitiveApp: Boolean) {
        if (!voiceRun || !port.talk || port.continuousVoice || id == askedApproval) return
        askedApproval = id
        askedSensitive = sensitiveApp
        retries = 0
        port.takeOver()
        if (sensitiveApp) {
            port.speak("Essa permissão é em app de banco, compras ou e-mail. Toque em Permitir na tela.") { port.listenLater(0, Phase.WAKE) }
            return
        }
        port.speak(VoiceText.approvalQuestion(summary)) { port.listen(Phase.APPROVE) }
    }

    private fun approvalHeard(text: String) {
        val id = port.approvalId
        // A late answer (or silence) for a card that only a tap approves never counts and never asks again.
        if (id == null || id != askedApproval || askedSensitive) return port.listenLater(0, Phase.WAKE)
        when (VoiceText.approvalReply(text, asked = true, sensitiveApp = false)) {
            VoiceText.Reply.YES -> { port.resolveApproval(id, true); port.listenLater(0, Phase.WAKE) }
            VoiceText.Reply.NO, VoiceText.Reply.END -> { port.resolveApproval(id, false); port.listenLater(0, Phase.WAKE) }
            // Not understood twice: the card on screen still waits for a tap.
            VoiceText.Reply.OTHER -> if (retries++ < 1) port.speak("Não entendi. Diga sim ou não.") { port.listen(Phase.APPROVE) } else port.listenLater(0, Phase.WAKE)
        }
    }

    /** A run ended. If it was started here, the answer is spoken and the next request is heard without the wake phrase. */
    fun finished(kind: String, text: String) {
        if (!voiceRun) return
        voiceRun = false
        port.takeOver()
        if (kind == "cancelled") return port.speak("Parei.") { port.listenLater(0, Phase.WAKE) }
        retries = 0
        port.speak(VoiceText.speakable(text).ifBlank { "Pronto." }) { port.listen(Phase.FOLLOW) }
    }

    private fun followHeard(text: String) {
        when (VoiceText.reply(text)) {
            VoiceText.Reply.END, VoiceText.Reply.NO -> port.speak("Até mais.") { port.listenLater(0, Phase.WAKE) }
            VoiceText.Reply.YES -> if (retries++ < 1) port.speak("Pode falar.") { port.listen(Phase.FOLLOW) } else port.listenLater(0, Phase.WAKE)
            VoiceText.Reply.OTHER -> when {
                text.isBlank() && retries++ < 1 -> port.listen(Phase.FOLLOW)
                text.isBlank() -> port.listenLater(0, Phase.WAKE)
                WakeWord.heard(text) -> WakeWord.requestAfter(text).let { if (it.length >= 3) run(it, fresh = false) else port.listen(Phase.FOLLOW) }
                else -> run(text, fresh = false)
            }
        }
    }
}
