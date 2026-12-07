package com.harnessmobile.app.llm

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Turns one thinking level into the request fields each family of OpenAI-compatible gateways expects.
 * The formats and field names follow the harness' pi-ai adapter, so a level that works there works here.
 */
object Reasoning {
    val levels = listOf("off", "minimal", "low", "medium", "high", "xhigh", "max")

    val formats = listOf("openai", "deepseek", "zai", "qwen", "openrouter", "together", "string-thinking", "ant-ling")

    /** Request fields for [effort]; empty when no level was chosen (the provider keeps its own default). */
    fun params(format: String, effort: String?, effortMap: Map<String, String> = emptyMap()): JsonObject {
        val level = effort?.trim().orEmpty()
        if (level.isEmpty()) return JsonObject(emptyMap())
        val off = level == "off"
        val wire = effortMap[level] ?: level
        return buildJsonObject {
            when (format) {
                "deepseek" -> {
                    putJsonObject("thinking") { put("type", if (off) "disabled" else "enabled") }
                    if (!off) put("reasoning_effort", wire)
                }
                "zai" -> {
                    putJsonObject("thinking") {
                        put("type", if (off) "disabled" else "enabled")
                        if (!off) put("clear_thinking", false)
                    }
                    if (!off) put("reasoning_effort", wire)
                }
                "qwen" -> {
                    put("enable_thinking", !off)
                    if (!off) put("reasoning_effort", wire)
                }
                "openrouter" -> putJsonObject("reasoning") { put("effort", if (off) "none" else wire) }
                "ant-ling" -> if (!off) putJsonObject("reasoning") { put("effort", wire) }
                "together" -> {
                    putJsonObject("reasoning") { put("enabled", !off) }
                    if (!off) put("reasoning_effort", wire)
                }
                "string-thinking" -> put("thinking", if (off) "none" else wire)
                else -> put("reasoning_effort", if (off) "none" else wire)
            }
        }
    }

    /** The reasoning text a response or stream chunk carries; gateways spell the field three ways. */
    fun textOf(obj: JsonObject): String? =
        listOf("reasoning_content", "reasoning", "reasoning_text")
            .firstNotNullOfOrNull { ((obj[it] as? JsonPrimitive)?.takeIf { p -> p.isString })?.content?.takeIf { s -> s.isNotEmpty() } }
}
