package com.harnessmobile.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceTextTest {
    @Test
    fun `reads short spoken replies`() {
        listOf("Sim", "pode", "Pode sim!", "faz", "isso mesmo.", "ok digit, pode", "manda ver").forEach { assertEquals(it, VoiceText.Reply.YES, VoiceText.reply(it)) }
        listOf("não", "Nao.", "cancela", "deixa pra lá", "melhor não").forEach { assertEquals(it, VoiceText.Reply.NO, VoiceText.reply(it)) }
        listOf("tchau", "Valeu, obrigado", "é só isso", "pode parar", "nada não").forEach { assertEquals(it, VoiceText.Reply.END, VoiceText.reply(it)) }
        listOf("", "sim manda mensagem pro João", "abre o spotify", "não sei qual app usar").forEach { assertEquals(it, VoiceText.Reply.OTHER, VoiceText.reply(it)) }
    }

    @Test
    fun `a yes or no can go on after the answer`() {
        listOf("Sim, pode fazer", "sim claro", "Claro que sim", "Pode mandar").forEach { assertEquals(it, VoiceText.Reply.YES, VoiceText.answer(it)) }
        listOf("Não, deixa", "não, cancela", "nao precisa").forEach { assertEquals(it, VoiceText.Reply.NO, VoiceText.answer(it)) }
        listOf("pode abrir o spotify em vez disso", "abre o youtube", "isso não").forEach { assertEquals(it, VoiceText.Reply.OTHER, VoiceText.answer(it)) }
    }

    @Test
    fun `speaks words without markdown, links or code`() {
        assertEquals("Pronto. Abri o Spotify e toquei a playlist Foco.", VoiceText.speakable("**Pronto.** Abri o *Spotify* e toquei a playlist `Foco`."))
        assertEquals("Veja o site e o link", VoiceText.speakable("Veja [o site](https://a.b/c) e https://x.y/z"))
        assertEquals("Passos: abrir ajustes ligar o Wi-Fi", VoiceText.speakable("Passos:\n- abrir ajustes\n1. ligar o Wi-Fi\n```kotlin\nval x = 1\n```"))
    }

    @Test
    fun `long answers stop at a sentence`() {
        val long = "Primeira frase curta. " + "palavra ".repeat(60)
        val said = VoiceText.speakable(long, max = 120)
        assertTrue(said, said.length <= 121)
        assertTrue(said, said.endsWith("…") || said.endsWith("."))
        assertEquals("Uma. Duas.", VoiceText.speakable("Uma. Duas. " + "x".repeat(200), max = 20))
    }

    @Test
    fun `asks approval with the first line of the summary`() {
        assertEquals("Preciso da sua permissão: Enviar mensagem para João. Posso? Diga sim ou não.", VoiceText.approvalQuestion("Enviar mensagem para João.\ntexto: oi"))
        assertEquals("Posso continuar? Diga sim ou não.", VoiceText.approvalQuestion("  "))
    }
}
