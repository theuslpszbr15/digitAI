package com.harnessmobile.app.llm

import kotlinx.serialization.Serializable

@Serializable
enum class ProviderKind { OPENAI_COMPATIBLE, ANTHROPIC, ON_DEVICE }

@Serializable
data class ProviderConfig(
    val id: String,
    val name: String,
    val kind: ProviderKind,
    val baseUrl: String,
    val model: String,
    val vision: Boolean,
    /** Catalog entry this was created from (see assets/providers.json); lets the editor offer that provider's model list. */
    val preset: String = "",
    /** Extra HTTP headers sent on every request (gateways, routing hints). The API key never goes here. */
    val headers: Map<String, String> = emptyMap(),
    /** Context window of [model] in tokens; 0 = unknown. Drives the conversation-compaction budget. */
    val contextWindow: Int = 0,
    /** Output cap in tokens; 0 = leave it to the provider (Anthropic always sends one). */
    val maxTokens: Int = 0,
    /** Chosen thinking level: "" = provider default (nothing sent), "off", "minimal", "low", "medium", "high", "xhigh", "max". */
    val reasoning: String = "",
    /** How the thinking level travels on the wire; "" = auto (plain `reasoning_effort`). */
    val thinkingFormat: String = "",
    /** Request field that caps the output ("max_tokens" or "max_completion_tokens"); "" = not sent. */
    val maxTokensField: String = "",
    /** Role of the system prompt: "system" or "developer". */
    val systemRole: String = "system",
    /** Echo the model's reasoning back on assistant messages (`reasoning_content`), which DeepSeek-style thinking models require. */
    val replayReasoning: Boolean = false,
    /** Wire spelling for a level, when a gateway names them differently (e.g. max → ultra). */
    val effortMap: Map<String, String> = emptyMap(),
    /** Automatic retries on 429/5xx, 0 to 5. */
    val retries: Int = 3,
    /** Models the user ticked for quick access in the chat; [model] is the one in use and always counts as one. */
    val favorites: List<String> = emptyList(),
    /** Price in US dollars per 1 million input / output tokens, set by the user; 0 = unknown (local models are free). */
    val priceIn: Double = 0.0,
    val priceOut: Double = 0.0,
    /** Models of this provider that turned out to refuse images; screenshots stay off for them only. */
    val textOnlyModels: List<String> = emptyList(),
    /** What "Testar modelos" found for each model: tool calls, images, the error and the time. */
    val caps: Map<String, ModelCaps> = emptyMap(),
    /** When a request last came back "no balance/credit" (HTTP 402), in ms; 0 = never. */
    val noBalanceAt: Long = 0,
    /** Daily/monthly quota hit (HTTP 429 with a reset time): closed until then, in ms; 0 = open. */
    val blockedUntil: Long = 0,
)

/** Result of the capability test for one model; null = could not tell (see [error]). */
@Serializable
data class ModelCaps(val tools: Boolean? = null, val vision: Boolean? = null, val error: String? = null, val millis: Long = 0, val at: Long = 0)

/** Whether [ProviderConfig.model] gets images: the provider's switch, minus the models known to refuse them. */
val ProviderConfig.seesImages: Boolean get() = vision && model !in textOnlyModels

/** Model runs on this phone or the local network (Ollama, LM Studio…), so nothing leaves for the internet. */
val ProviderConfig.isLocal: Boolean
    get() = kind == ProviderKind.ON_DEVICE || runCatching { java.net.URI(baseUrl.trim()).host }.getOrNull()
        ?.let { com.harnessmobile.app.net.CleartextGuard.isLocalHost(it) } == true

fun ProviderConfig.createClient(apiKey: String): LlmClient = when (kind) {
    ProviderKind.OPENAI_COMPATIBLE -> OpenAiCompatibleClient(
        baseUrl = baseUrl,
        apiKey = apiKey,
        model = model,
        supportsVision = seesImages,
        extraHeaders = (if (baseUrl.contains("openrouter.ai")) mapOf("X-Title" to "Digit") else emptyMap()) + headers,
        // Gemini 3.x thinks at length by default; an agent step needs speed more than depth.
        reasoningEffort = reasoning.ifBlank { if (baseUrl.contains("generativelanguage.googleapis.com")) "low" else null },
        tuning = OpenAiTuning(
            thinkingFormat = thinkingFormat.ifBlank { "openai" },
            effortMap = effortMap,
            maxTokens = maxTokens,
            maxTokensField = maxTokensField,
            systemRole = systemRole.ifBlank { "system" },
            replayReasoning = replayReasoning,
            retries = retries.coerceIn(0, 5),
        ),
    )
    ProviderKind.ANTHROPIC -> AnthropicClient(
        baseUrl = baseUrl, apiKey = apiKey, model = model, supportsVision = seesImages,
        maxTokens = maxTokens.takeIf { it > 0 } ?: 4096, extraHeaders = headers, retries = retries.coerceIn(0, 5),
    )
    ProviderKind.ON_DEVICE -> OnDeviceClient(model)
}
