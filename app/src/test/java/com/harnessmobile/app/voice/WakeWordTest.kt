package com.harnessmobile.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeWordTest {
    @Test
    fun `hears the phrase in the spellings recognizers use`() {
        listOf("ok digit", "Okay, Digit", "oi digite", "OK DIGIT abre o spotify", "ei dijit", "Ok dígito toca música", "oquei diget").forEach { assertTrue(it, WakeWord.heard(it)) }
        listOf("ok", "digital", "ok digital", "o digitador chegou", "ok vamos digitar").forEach { assertFalse(it, WakeWord.heard(it)) }
    }

    @Test
    fun `keeps the request said in the same breath`() {
        assertEquals("abre o Spotify", WakeWord.requestAfter("Ok Digit, abre o Spotify"))
        assertEquals("manda cheguei pra mãe", WakeWord.requestAfter("ok digit manda cheguei pra mãe"))
        assertEquals("", WakeWord.requestAfter("ok digit"))
    }
}
