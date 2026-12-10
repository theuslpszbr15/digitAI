package com.harnessmobile.app.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImeAssistTest {
    @Test
    fun `password and pin fields never get AI`() {
        assertTrue(ImeAssist.isSecretField(0x1 or 0x80)) // text password
        assertTrue(ImeAssist.isSecretField(0x1 or 0xe0)) // web password
        assertTrue(ImeAssist.isSecretField(0x2 or 0x10)) // number password (PIN)
        assertFalse(ImeAssist.isSecretField(0x1)) // plain text
        assertFalse(ImeAssist.isSecretField(0x1 or 0x20)) // e-mail
    }

    @Test
    fun `finds CPF, card and secrets inside a longer text`() {
        assertTrue(ImeAssist.containsSensitive("meu cpf é 529.982.247-25, obrigado"))
        assertTrue(ImeAssist.containsSensitive("cartão 4111 1111 1111 1111 vence 10/28"))
        assertTrue(ImeAssist.containsSensitive("a senha: hunter2"))
        assertFalse(ImeAssist.containsSensitive("chego às 19h, pedido 12345"))
        assertFalse(ImeAssist.containsSensitive("111.111.111-11")) // not a valid CPF
    }

    @Test
    fun `rewrite without selection replaces the field and answers are unwrapped`() {
        assertTrue(ImeAssist.replacesWholeField(ImeAssist.Action.REWRITE, ""))
        assertFalse(ImeAssist.replacesWholeField(ImeAssist.Action.REWRITE, "trecho"))
        assertFalse(ImeAssist.replacesWholeField(ImeAssist.Action.COMPLETE, ""))
        assertEquals("Oi, tudo bem?", ImeAssist.clean("\"Oi, tudo bem?\""))
        assertEquals("texto", ImeAssist.clean("```\ntexto\n```"))
    }
}
