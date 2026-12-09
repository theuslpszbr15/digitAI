package com.harnessmobile.app.llm

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

private class PartialCall(var id: String? = null, var name: String = "", val args: StringBuilder = StringBuilder())

private fun errorMessage(obj: JsonObject): String? {
    val error = obj["error"] ?: return null
    return ((error as? JsonObject)?.get("message") as? JsonPrimitive)?.contentOrNull ?: error.toString().take(300)
}

/** Assembles an OpenAI-style `chat.completion.chunk` stream (text deltas and fragmented tool calls) into one reply. */
internal class OpenAiStream(private val onText: (String) -> Unit, private val keepReasoning: Boolean = false) {
    private val text = StringBuilder()
    private val reasoning = StringBuilder()
    private val calls = linkedMapOf<Int, PartialCall>()
    private var lastIndex = -1
    private var usage: TokenUsage? = null

    /** True once anything usable arrived, so callers know a fallback would duplicate output. */
    var started = false
        private set

    fun feed(data: String) {
        if (data == "[DONE]" || data.isEmpty()) return
        val obj = runCatching { LlmJson.parseToJsonElement(data).jsonObject }.getOrNull() ?: return
        errorMessage(obj)?.let { throw LlmException("Erro do provedor: $it") }
        usageOf(obj)?.let { usage = it }
        val delta = ((obj["choices"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("delta") as? JsonObject ?: return
        if (keepReasoning) Reasoning.textOf(delta)?.let { reasoning.append(it) }
        (delta["content"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let {
            started = true
            text.append(it)
            onText(it)
        }
        (delta["tool_calls"] as? JsonArray)?.forEach { element ->
            val call = element as? JsonObject ?: return@forEach
            started = true
            val id = (call["id"] as? JsonPrimitive)?.contentOrNull
            // Gemini's compatibility layer omits `index`; a new id then means a new call.
            val index = (call["index"] as? JsonPrimitive)?.intOrNull ?: if (id != null) lastIndex + 1 else maxOf(lastIndex, 0)
            lastIndex = index
            val partial = calls.getOrPut(index) { PartialCall() }
            if (id != null && partial.id == null) partial.id = id
            (call["function"] as? JsonObject)?.let { fn ->
                (fn["name"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() && partial.name.isEmpty() }?.let { partial.name = it }
                when (val args = fn["arguments"]) {
                    is JsonPrimitive -> args.contentOrNull?.let { partial.args.append(it) }
                    is JsonObject -> partial.args.append(args.toString())
                    else -> Unit
                }
            }
        }
    }

    fun result(): LlmReply = LlmReply(
        text.toString().takeIf { it.isNotBlank() },
        calls.entries.filter { it.value.name.isNotEmpty() }.map { (i, p) ->
            ToolCall(p.id ?: "call_$i", p.name, parseArguments(p.args.toString()))
        },
        reasoning.toString().takeIf { keepReasoning && it.isNotEmpty() },
        usage,
    )
}

/** Assembles Anthropic Messages stream events (`content_block_start/delta`) into one reply. */
internal class AnthropicStream(private val onText: (String) -> Unit) {
    private val text = StringBuilder()
    private val calls = linkedMapOf<Int, PartialCall>()
    private var input = 0
    private var output = 0

    var started = false
        private set

    fun feed(data: String) {
        val obj = runCatching { LlmJson.parseToJsonElement(data).jsonObject }.getOrNull() ?: return
        when ((obj["type"] as? JsonPrimitive)?.contentOrNull) {
            "error" -> throw LlmException("Erro do provedor: ${errorMessage(obj) ?: data.take(300)}")
            "message_start" -> usageOf(obj["message"] as? JsonObject)?.let { input = it.input; output = maxOf(output, it.output) }
            "message_delta" -> usageOf(obj)?.let { output = maxOf(output, it.output); if (it.input > 0) input = it.input }
            "content_block_start" -> {
                val block = obj["content_block"] as? JsonObject ?: return
                if ((block["type"] as? JsonPrimitive)?.contentOrNull == "tool_use") {
                    started = true
                    val index = (obj["index"] as? JsonPrimitive)?.intOrNull ?: calls.size
                    calls[index] = PartialCall(
                        id = (block["id"] as? JsonPrimitive)?.contentOrNull,
                        name = (block["name"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                    )
                }
            }
            "content_block_delta" -> {
                val delta = obj["delta"] as? JsonObject ?: return
                when ((delta["type"] as? JsonPrimitive)?.contentOrNull) {
                    "text_delta" -> (delta["text"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let {
                        started = true
                        text.append(it)
                        onText(it)
                    }
                    "input_json_delta" -> {
                        val index = (obj["index"] as? JsonPrimitive)?.intOrNull ?: return
                        (delta["partial_json"] as? JsonPrimitive)?.contentOrNull?.let { calls[index]?.args?.append(it) }
                    }
                }
            }
        }
    }

    fun result(): LlmReply = LlmReply(
        text.toString().takeIf { it.isNotBlank() },
        calls.entries.map { (i, p) -> ToolCall(p.id ?: "call_$i", p.name, parseArguments(p.args.toString())) },
        usage = if (input > 0 || output > 0) TokenUsage(input, output) else null,
    )
}
