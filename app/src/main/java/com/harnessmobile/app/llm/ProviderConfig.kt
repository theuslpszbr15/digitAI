package com.harnessmobile.app.llm

import kotlinx.serialization.Serializable

@Serializable
enum class ProviderKind { OPENAI_COMPATIBLE, ANTHROPIC }

@Serializable
data class ProviderConfig(
    val id: String,
    val name: String,
    val kind: ProviderKind,
    val baseUrl: String,
    val model: String,
    val vision: Boolean,
)

data class ProviderPreset(
    val name: String,
    val kind: ProviderKind,
    val baseUrl: String,
    val model: String,
    val vision: Boolean,
    val keyHint: String,
)

/** Model names are suggestions; every field remains editable in Settings. */
object ProviderPresets {
    val all = listOf(
        ProviderPreset("DeepSeek", ProviderKind.OPENAI_COMPATIBLE, "https://api.deepseek.com/v1", "deepseek-chat", false, "platform.deepseek.com → API keys"),
        ProviderPreset("OpenAI", ProviderKind.OPENAI_COMPATIBLE, "https://api.openai.com/v1", "gpt-4o-mini", true, "platform.openai.com → API keys"),
        ProviderPreset("Anthropic (Claude)", ProviderKind.ANTHROPIC, "https://api.anthropic.com", "claude-sonnet-4-5", true, "console.anthropic.com → API keys"),
        ProviderPreset("Groq", ProviderKind.OPENAI_COMPATIBLE, "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile", false, "console.groq.com → API keys"),
        ProviderPreset("GitHub Models", ProviderKind.OPENAI_COMPATIBLE, "https://models.github.ai/inference", "openai/gpt-4.1-mini", true, "Token GitHub com escopo models:read"),
        ProviderPreset("OpenRouter", ProviderKind.OPENAI_COMPATIBLE, "https://openrouter.ai/api/v1", "openai/gpt-4o-mini", true, "openrouter.ai → Keys"),
        ProviderPreset("Google Gemini", ProviderKind.OPENAI_COMPATIBLE, "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-3.8-flash", true, "aistudio.google.com → API key (AIza… ou AQ.…)"),
        ProviderPreset(
            "Cloudflare Workers AI", ProviderKind.OPENAI_COMPATIBLE,
            "https://api.cloudflare.com/client/v4/accounts/SEU_ACCOUNT_ID/ai/v1", "@cf/meta/llama-3.3-70b-instruct-fp8-fast", false,
            "Troque SEU_ACCOUNT_ID na URL. Token em dash.cloudflare.com › Perfil › API Tokens (Workers AI)",
        ),
        ProviderPreset("Ollama / LM Studio (rede local)", ProviderKind.OPENAI_COMPATIBLE, "http://192.168.0.10:11434/v1", "qwen2.5:7b", false, "Normalmente sem chave"),
        ProviderPreset("Personalizado (compatível OpenAI)", ProviderKind.OPENAI_COMPATIBLE, "https://", "", false, "Chave do seu provedor"),
    )

    fun find(name: String) = all.firstOrNull { it.name == name }
}

fun ProviderConfig.createClient(apiKey: String): LlmClient = when (kind) {
    ProviderKind.OPENAI_COMPATIBLE -> OpenAiCompatibleClient(
        baseUrl = baseUrl,
        apiKey = apiKey,
        model = model,
        supportsVision = vision,
        extraHeaders = if (baseUrl.contains("openrouter.ai")) mapOf("X-Title" to "Digit") else emptyMap(),
        // Gemini 3.x thinks at length by default; an agent step needs speed more than depth.
        reasoningEffort = if (baseUrl.contains("generativelanguage.googleapis.com")) "low" else null,
    )
    ProviderKind.ANTHROPIC -> AnthropicClient(baseUrl = baseUrl, apiKey = apiKey, model = model, supportsVision = vision)
}
