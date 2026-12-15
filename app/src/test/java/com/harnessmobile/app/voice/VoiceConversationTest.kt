package com.harnessmobile.app.voice

import com.harnessmobile.app.voice.VoiceConversation.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceConversationTest {
    /** Records what the conversation asks of the phone; speech ends only when the test calls [spoke]. */
    private class FakePort : VoiceConversation.Port {
        override var talk = true
        override var continuousVoice = false
        override var running = false
        override var outcomeId: Long? = 1
        override var approvalId: Long? = null
        var accessibility = true
        val log = mutableListOf<String>()
        val delayed = mutableListOf<() -> Unit>()
        var onRun: (() -> Unit)? = null
        var onCancel: (() -> Unit)? = null
        private var afterSpeech: (() -> Unit)? = null

        override fun speak(text: String, then: () -> Unit) { log += "say: $text"; afterSpeech = then }
        override fun listen(phase: Phase) { log += "listen $phase" }
        override fun listenLater(ms: Long, phase: Phase) { log += "later $phase" }
        override fun takeOver() { afterSpeech = null }
        override fun showCard(request: String, onRun: () -> Unit, onCancel: () -> Unit): Boolean {
            log += "card: $request"; this.onRun = onRun; this.onCancel = onCancel
            return accessibility
        }
        override fun hideCard() { log += "hide" }
        override fun newConversation() { log += "new chat" }
        override fun send(request: String) { log += "send: $request"; running = true }
        override fun resolveApproval(id: Long, allowed: Boolean) { log += "approval $id ${if (allowed) "yes" else "no"}" }
        override fun after(ms: Long, block: () -> Unit) { delayed += block }

        fun spoke() { val next = afterSpeech; afterSpeech = null; next?.invoke() }
        fun take(): List<String> = log.toList().also { log.clear() }
    }

    private val port = FakePort()
    private val voice = VoiceConversation(port)

    @Test
    fun `a request is confirmed, approved and answered by voice, then the next one needs no wake phrase`() {
        voice.confirm("manda mensagem pra Ana")
        assertEquals(listOf("card: manda mensagem pra Ana", "say: Entendi: manda mensagem pra Ana. Posso fazer?"), port.take())
        port.spoke()
        assertEquals(listOf("listen CONFIRM"), port.take())

        voice.heard(Phase.CONFIRM, "Sim, pode fazer")
        assertEquals(listOf("hide", "new chat", "send: manda mensagem pra Ana", "say: Certo."), port.take())
        port.spoke()
        assertEquals(listOf("later WAKE"), port.take())

        port.approvalId = 7
        voice.approvalAsked(7, "Enviar mensagem para Ana.\ntexto: chego às 8", sensitiveApp = false)
        assertEquals(listOf("say: Preciso da sua permissão: Enviar mensagem para Ana. Posso? Diga sim ou não."), port.take())
        voice.approvalAsked(7, "Enviar mensagem para Ana.", sensitiveApp = false)
        assertEquals("the same card is asked once", emptyList<String>(), port.take())
        port.spoke()
        assertEquals(listOf("listen APPROVE"), port.take())
        voice.heard(Phase.APPROVE, "pode")
        assertEquals(listOf("approval 7 yes", "later WAKE"), port.take())

        port.running = false; port.approvalId = null; port.outcomeId = 2
        voice.finished("done", "**Pronto.** Mandei para a [Ana](https://wa.me/1).")
        assertEquals(listOf("say: Pronto. Mandei para a Ana."), port.take())
        port.spoke()
        assertEquals(listOf("listen FOLLOW"), port.take())

        voice.heard(Phase.FOLLOW, "agora abre o spotify")
        assertEquals("a follow-up continues the same chat", listOf("hide", "send: agora abre o spotify", "say: Certo."), port.take())
        port.spoke(); port.take()
        port.running = false; port.outcomeId = 3
        voice.finished("done", "Abri o Spotify.")
        port.spoke(); port.take()

        voice.heard(Phase.FOLLOW, "valeu, obrigado")
        assertEquals(listOf("say: Até mais."), port.take())
        port.spoke()
        assertEquals(listOf("later WAKE"), port.take())
    }

    @Test
    fun `no cancels without running anything`() {
        voice.confirm("apaga as fotos")
        port.spoke(); port.take()
        voice.heard(Phase.CONFIRM, "não, deixa")
        assertEquals(listOf("hide", "say: Tudo bem, não vou fazer."), port.take())
        assertEquals(null, voice.pending)
        port.spoke()
        assertEquals(listOf("later WAKE"), port.take())
    }

    @Test
    fun `background talk can reword the request at most twice, then the card waits for a tap`() {
        voice.confirm("abre o youtube")
        port.spoke(); port.take()
        voice.heard(Phase.CONFIRM, "abre o youtube music")
        port.spoke()
        voice.heard(Phase.CONFIRM, "e o jornal de hoje")
        port.spoke(); port.take()
        voice.heard(Phase.CONFIRM, "previsão do tempo para amanhã")
        assertEquals("nothing more is read back or run", emptyList<String>(), port.take())
        assertEquals("e o jornal de hoje", voice.pending)
        port.onRun!!.invoke()
        assertEquals(listOf("hide", "new chat", "send: e o jornal de hoje", "say: Certo."), port.take())
    }

    @Test
    fun `silence while confirming asks once, then only the card buttons work`() {
        voice.confirm("liga a lanterna")
        port.spoke(); port.take()
        voice.silence(Phase.CONFIRM)
        assertEquals(listOf("say: Diga sim ou não."), port.take())
        port.spoke()
        assertEquals(listOf("listen CONFIRM"), port.take())
        voice.silence(Phase.CONFIRM)
        assertEquals(emptyList<String>(), port.take())
        port.onCancel!!.invoke()
        assertEquals(listOf("hide", "later WAKE"), port.take())
        assertFalse(port.log.any { it.startsWith("send") })
    }

    @Test
    fun `sensitive apps and continuous voice never take a spoken yes here`() {
        voice.confirm("paga o boleto")
        port.spoke(); voice.heard(Phase.CONFIRM, "sim"); port.spoke(); port.take()
        port.approvalId = 9
        voice.approvalAsked(9, "Tocar em Pagar", sensitiveApp = true)
        assertEquals(listOf("say: Essa permissão é em app de banco, compras ou e-mail. Toque em Permitir na tela."), port.take())
        port.spoke()
        assertEquals("it does not listen for a yes", listOf("later WAKE"), port.take())

        val other = FakePort().apply { continuousVoice = true }
        val v = VoiceConversation(other)
        v.confirm("manda mensagem pra Bia")
        other.spoke(); v.heard(Phase.CONFIRM, "pode"); other.take()
        other.approvalId = 3
        v.approvalAsked(3, "Enviar mensagem", sensitiveApp = false)
        assertEquals("continuous voice answers approvals itself", emptyList<String>(), other.take())
    }

    @Test
    fun `a late answer after a banking card is asked never approves it`() {
        voice.confirm("paga a conta de luz")
        port.spoke(); voice.heard(Phase.CONFIRM, "sim"); port.spoke()
        port.approvalId = 5
        voice.approvalAsked(5, "Tocar em Continuar", sensitiveApp = false)
        port.spoke(); port.take()
        // Tapped Permitir; the next call of the same model turn asks again, now in a banking app.
        port.approvalId = 6
        voice.approvalAsked(6, "Tocar em Pagar", sensitiveApp = true)
        port.take()
        voice.heard(Phase.APPROVE, "sim")
        voice.silence(Phase.APPROVE)
        assertEquals(listOf("later WAKE", "later WAKE"), port.take())
    }

    @Test
    fun `an approval answer that is not understood is asked once more, then left to the card`() {
        voice.confirm("manda email pro chefe")
        port.spoke(); voice.heard(Phase.CONFIRM, "sim"); port.spoke(); port.take()
        port.approvalId = 4
        voice.approvalAsked(4, "Enviar e-mail", sensitiveApp = false)
        port.spoke(); port.take()
        voice.heard(Phase.APPROVE, "hmm talvez depois do almoço")
        assertEquals(listOf("say: Não entendi. Diga sim ou não."), port.take())
        port.spoke(); port.take()
        voice.silence(Phase.APPROVE)
        assertEquals(listOf("later WAKE"), port.take())
        assertFalse(port.log.any { it.startsWith("approval") })
    }

    @Test
    fun `a request that never started does not make the next run speak`() {
        voice.confirm("abre o mapa")
        port.spoke(); voice.heard(Phase.CONFIRM, "sim")
        port.running = false
        port.delayed.forEach { it() }
        assertFalse(voice.voiceRun)
        port.take()
        voice.finished("done", "Resposta de outra tarefa")
        assertEquals(emptyList<String>(), port.take())
    }

    @Test
    fun `a stopped run says so and goes back to the wake phrase`() {
        voice.confirm("rola o feed")
        port.spoke(); voice.heard(Phase.CONFIRM, "sim"); port.spoke(); port.take()
        assertTrue(voice.voiceRun)
        voice.finished("cancelled", "Parado.")
        assertEquals(listOf("say: Parei."), port.take())
        port.spoke()
        assertEquals(listOf("later WAKE"), port.take())
    }

    @Test
    fun `without Conversa por voz or Accessibility it only shows or reports the request`() {
        port.talk = false
        voice.confirm("abre a câmera")
        assertEquals(listOf("card: abre a câmera"), port.take())
        port.onRun!!.invoke()
        assertEquals(listOf("hide", "new chat", "send: abre a câmera", "later WAKE"), port.take())
        port.running = false; port.outcomeId = 5
        voice.finished("done", "Abri a câmera.")
        assertEquals("nothing is spoken", emptyList<String>(), port.take())

        val off = FakePort().apply { accessibility = false }
        VoiceConversation(off).confirm("abre o relógio")
        assertEquals(listOf("card: abre o relógio", "later WAKE"), off.take())
    }

    @Test
    fun `a follow-up with the wake phrase or silence`() {
        voice.confirm("que horas são")
        port.spoke(); voice.heard(Phase.CONFIRM, "sim"); port.spoke()
        port.running = false; port.outcomeId = 6
        voice.finished("done", "São 10h.")
        port.spoke(); port.take()
        voice.heard(Phase.FOLLOW, "ok digit liga o wi-fi")
        assertEquals(listOf("hide", "send: liga o wi-fi", "say: Certo."), port.take())
        port.spoke(); port.running = false; port.outcomeId = 7
        voice.finished("done", "Liguei.")
        port.spoke(); port.take()
        voice.silence(Phase.FOLLOW)
        assertEquals(listOf("listen FOLLOW"), port.take())
        voice.silence(Phase.FOLLOW)
        assertEquals(listOf("later WAKE"), port.take())
    }
}
