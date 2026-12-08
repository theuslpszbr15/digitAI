package com.harnessmobile.app.llm

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorHintsTest {
    @Test
    fun `explains the common provider failures`() {
        assertTrue(ErrorHints.explain(LlmException("HTTP 401: invalid api key", 401)).contains("chave"))
        assertTrue(ErrorHints.explain(LlmException("HTTP 404: model gemini-2.0-flash not found", 404)).contains("Buscar modelos"))
        assertTrue(ErrorHints.explain(LlmException("HTTP 400: this model does not support tools", 400)).contains("ferramentas"))
        assertTrue(ErrorHints.explain(LlmException("HTTP 400: maximum context length exceeded, too many tokens", 400)).contains("janela"))
        assertTrue(ErrorHints.explain(LlmException("HTTP 429: quota", 429)).contains("Limite"))
        assertTrue(ErrorHints.explain(LlmException("HTTP 503", 503)).contains("instável"))
        assertTrue(ErrorHints.explain(LlmException("Falha de rede: timeout")).contains("conexão"))
    }

    @Test
    fun `a model that is not found any more`() {
        assertTrue(ErrorHints.explain(LlmException("HTTP 410: model has reached its end of life", 410)).contains("aposentado"))
    }

    @Test
    fun `keeps the original message and stays quiet for unknown errors`() {
        val e = LlmException("HTTP 401: nope", 401)
        assertTrue(ErrorHints.explain(e).endsWith("HTTP 401: nope"))
        assertNull(ErrorHints.hintFor(418, "short and stout"))
    }

    @Test
    fun `an exhausted balance is not a bad key and falls back`() {
        val raw = """HTTP 402: {"error":{"code":"user_balance_exhausted","message":"insufficient balance","type":"permission_error"}}"""
        assertTrue(ErrorHints.hintFor(402, raw)!!.contains("saldo"))
        assertTrue(FallbackClient.shouldFallBack(LlmException(raw, 402)))
    }
}
