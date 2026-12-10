package com.harnessmobile.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RunVideoTest {
    @Test
    fun `captions say what the agent did and mark failures and denials`() {
        assertEquals("Passo 2 · Tocou em “Enviar”", RunVideo.caption(TraceStep(2, "find_and_tap", """{"text":"Enviar"}""")))
        assertEquals("Passo 1 · Abriu WhatsApp", RunVideo.caption(TraceStep(1, "open_app", """{"app":"WhatsApp"}""")))
        val failed = RunVideo.caption(TraceStep(3, "find_and_tap", """{"text":"Salvar"}""", output = "ERRO: texto não encontrado", error = true))
        assertTrue(failed.contains("falhou: texto não encontrado"))
        assertTrue(RunVideo.caption(TraceStep(4, "tap_element", """{"index":7}""", decision = "negado")).endsWith("você negou"))
    }

    @Test
    fun `typed CPF never shows in a caption`() {
        val c = RunVideo.caption(TraceStep(5, "type_text", """{"text":"529.982.247-25"}"""))
        assertFalse(c.contains("529.982.247-25"))
    }

    @Test
    fun `shots follow recording order and know before from after`() {
        val shots = RunVideo.shots(listOf("002-s2a.jpg", "000-s1b.jpg", "001-s1a.jpg", "notes.txt"))
        assertEquals(listOf(1, 1, 2), shots.map { it.step })
        assertEquals(listOf(false, true, true), shots.map { it.after })
    }
}
