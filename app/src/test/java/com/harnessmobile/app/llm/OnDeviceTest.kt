package com.harnessmobile.app.llm

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnDeviceTest {
    private val openApp = ToolSpec("open_app", "Abre um app pelo nome", buildJsonObject {
        put("type", "object")
        putJsonObject("properties") { putJsonObject("app") { put("type", "string") } }
        putJsonArray("required") { add(JsonPrimitive("app")) }
    })
    private val obscure = ToolSpec("browser_eval", "Roda JS no navegador", buildJsonObject { put("type", "object") })

    @Test
    fun `file names pick the chat format, the context and a short label`() {
        assertEquals(OnDevicePrompt.Template.GEMMA, OnDevicePrompt.template("Gemma3-1B-IT_multi-prefill-seq_q4_ekv4096.task"))
        assertEquals(OnDevicePrompt.Template.CHATML, OnDevicePrompt.template("Qwen2.5-1.5B-Instruct_seq128_q8_ekv1280.task"))
        assertEquals(4096, OnDevicePrompt.contextTokens("Gemma3-1B-IT_multi-prefill-seq_q4_ekv4096.task"))
        assertEquals(2048, OnDevicePrompt.contextTokens("modelo.litertlm"))
        assertEquals("Gemma3 1B IT", OnDeviceModels.label("Gemma3-1B-IT_multi-prefill-seq_q4_ekv4096.task"))
    }

    @Test
    fun `the prompt fits the model, keeps the newest turns and lists only essential tools`() {
        val long = (1..40).map { ChatMessage.User("pedido número $it " + "x".repeat(400)) }
        val prompt = OnDevicePrompt.build(OnDevicePrompt.Template.GEMMA, "Você é o Digit. " + "regra ".repeat(3000), long, listOf(openApp, obscure), 2048)
        assertTrue(prompt.length <= (2048 - 512) * 3 + 400)
        assertTrue(prompt.contains("pedido número 40"))
        assertFalse(prompt.contains("pedido número 1 "))
        assertTrue(prompt.contains("- open_app(app)"))
        assertFalse(prompt.contains("browser_eval"))
        assertTrue(prompt.endsWith("<start_of_turn>model\n"))
        val chatml = OnDevicePrompt.build(OnDevicePrompt.Template.CHATML, "sys", listOf(ChatMessage.User("oi")), emptyList(), 2048)
        assertTrue(chatml.startsWith("<|im_start|>system\nsys") && chatml.endsWith("<|im_start|>assistant\n"))
    }

    @Test
    fun `a json line becomes a tool call, anything else is the answer`() {
        val call = OnDevicePrompt.parse("Vou abrir.\n{\"tool\":\"open_app\",\"args\":{\"app\":\"Spotify\"}}<end_of_turn>") { "c1" }
        assertNull(call.text)
        assertEquals("open_app", call.toolCalls.single().name)
        assertEquals("Spotify", (call.toolCalls.single().arguments["app"] as JsonPrimitive).content)
        val text = OnDevicePrompt.parse("<think>hmm</think>Pronto, abri o Spotify.<|im_end|>") { "c2" }
        assertEquals("Pronto, abri o Spotify.", text.text)
        assertTrue(text.toolCalls.isEmpty())
        assertEquals("{\"tool\": quebrado", OnDevicePrompt.parse("{\"tool\": quebrado") { "c3" }.text)
    }

    @Test
    fun `earlier tool calls and results go back in words the model understands`() {
        val history = listOf(
            ChatMessage.User("abre o spotify"),
            ChatMessage.Assistant(null, listOf(ToolCall("c1", "open_app", buildJsonObject { put("app", "Spotify") }))),
            ChatMessage.ToolResult("c1", "open_app", "Spotify aberto"),
        )
        val p = OnDevicePrompt.build(OnDevicePrompt.Template.CHATML, "s", history, listOf(openApp), 4096)
        assertTrue(p.contains("<|im_start|>assistant\n{\"tool\":\"open_app\",\"args\":{\"app\":\"Spotify\"}}<|im_end|>"))
        assertTrue(p.contains("RESULTADO de open_app:\nSpotify aberto"))
    }
}
