package com.harnessmobile.app.llm

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReasoningTest {
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content

    @Test
    fun `nothing is sent when no level was chosen`() {
        assertTrue(Reasoning.params("deepseek", "").isEmpty())
        assertTrue(Reasoning.params("openai", null).isEmpty())
    }

    @Test
    fun `each family gets its own fields`() {
        Reasoning.params("openai", "high").let { assertEquals("high", it.s("reasoning_effort")) }
        Reasoning.params("deepseek", "max").let {
            assertEquals("enabled", it["thinking"]!!.jsonObject.s("type"))
            assertEquals("max", it.s("reasoning_effort"))
        }
        Reasoning.params("qwen", "low").let { assertTrue(it["enable_thinking"]!!.jsonPrimitive.boolean); assertEquals("low", it.s("reasoning_effort")) }
        Reasoning.params("openrouter", "medium").let { assertEquals("medium", it["reasoning"]!!.jsonObject.s("effort")) }
        Reasoning.params("string-thinking", "high").let { assertEquals("high", it.s("thinking")) }
        Reasoning.params("together", "high").let { assertTrue(it["reasoning"]!!.jsonObject["enabled"]!!.jsonPrimitive.boolean) }
    }

    @Test
    fun `off disables thinking in the way each family understands`() {
        assertEquals("disabled", Reasoning.params("deepseek", "off")["thinking"]!!.jsonObject.s("type"))
        assertFalse(Reasoning.params("qwen", "off")["enable_thinking"]!!.jsonPrimitive.boolean)
        assertEquals("none", Reasoning.params("openrouter", "off")["reasoning"]!!.jsonObject.s("effort"))
        assertNull(Reasoning.params("deepseek", "off").s("reasoning_effort"))
    }

    @Test
    fun `a gateway can rename a level`() {
        assertEquals("ultra", Reasoning.params("openai", "max", mapOf("max" to "ultra")).s("reasoning_effort"))
    }

    @Test
    fun `reasoning text is found under any of the three field names`() {
        for (field in listOf("reasoning_content", "reasoning", "reasoning_text")) {
            assertEquals("pensando", Reasoning.textOf(JsonObject(mapOf(field to JsonPrimitive("pensando")))))
        }
        assertNull(Reasoning.textOf(JsonObject(emptyMap())))
    }

    @Test
    fun `request carries tuning and echoes reasoning for thinking models`() {
        val client = OpenAiCompatibleClient(
            "https://x/v1", "k", "m", false, reasoningEffort = "high",
            tuning = OpenAiTuning(thinkingFormat = "deepseek", maxTokens = 2048, maxTokensField = "max_tokens", systemRole = "developer", replayReasoning = true),
        )
        val history = listOf(
            ChatMessage.User("oi"),
            ChatMessage.Assistant("ok", reasoning = "primeiro penso"),
            ChatMessage.User("de novo"),
        )
        val req = client.buildRequest("sys", history, emptyList())
        assertEquals("2048", req.s("max_tokens"))
        assertEquals("enabled", req["thinking"]!!.jsonObject.s("type"))
        val messages = req["messages"]!!.jsonArray.map { it.jsonObject }
        assertEquals("developer", messages[0].s("role"))
        assertEquals("primeiro penso", messages[2].s("reasoning_content"))
    }

    @Test
    fun `streamed reasoning is kept only when it has to be replayed`() {
        val chunks = listOf(
            """{"choices":[{"delta":{"reasoning_content":"pen"}}]}""",
            """{"choices":[{"delta":{"reasoning_content":"so"}}]}""",
            """{"choices":[{"delta":{"content":"oi"}}]}""",
        )
        val keep = OpenAiStream({}, keepReasoning = true).also { s -> chunks.forEach(s::feed) }.result()
        assertEquals("penso", keep.reasoning)
        val drop = OpenAiStream({}, keepReasoning = false).also { s -> chunks.forEach(s::feed) }.result()
        assertNull(drop.reasoning)
        assertEquals("oi", drop.text)
    }
}
