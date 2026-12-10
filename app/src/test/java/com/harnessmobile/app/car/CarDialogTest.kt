package com.harnessmobile.app.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CarDialogTest {
    private val msg = CarMessage("k1", "WhatsApp", "Maria", "Chegou?", canReply = true)

    @Test
    fun `reads, takes the dictation and sends only after a clear yes`() {
        val d = CarDialog()
        assertTrue((d.announce(msg) as CarStep.Say).text.endsWith("Quer responder?"))
        assertEquals(CarStep.Say("O que eu respondo?", true), d.heard("sim"))
        val confirm = d.heard("Cheguei, tô subindo") as CarStep.Say
        assertTrue(confirm.text.contains("Cheguei, tô subindo") && confirm.thenListen)
        assertEquals(CarStep.Send(msg, "Cheguei, tô subindo"), d.heard("Sim"))
    }

    @Test
    fun `anything but a clear yes, silence or an error does not send`() {
        listOf("não", "sim mas muda o texto", "talvez", "").forEach { answer ->
            val d = CarDialog()
            d.announce(msg); d.heard("responder"); d.heard("ok já vou")
            val step = if (answer.isEmpty()) d.timeout() else d.heard(answer)
            assertTrue("$answer → $step", step !is CarStep.Send)
        }
    }

    @Test
    fun `no reply offered when the app has no reply action, and exit works anytime`() {
        val d = CarDialog()
        assertEquals(false, (d.announce(msg.copy(canReply = false)) as CarStep.Say).thenListen)
        d.announce(msg)
        assertEquals(CarStep.Exit, d.heard("sair do modo carro"))
    }
}
