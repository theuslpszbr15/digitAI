package com.harnessmobile.app.agent

import com.harnessmobile.app.data.AppSettings
import com.harnessmobile.app.llm.ProviderConfig

/**
 * Picks the model for a request. With a "simple" provider set in Agente, short one-step requests go to it (cheap, fast
 * or local) and everything else to the active model; when the simple one fails, the active model takes over.
 * The rule is plain on purpose: it is easy to predict which model a request will use.
 */
object ModelRouter {
    private val COMPLEX = Regex(
        """formul|cadastr|preench|compar|pesquis|resum|relat|planilh|e depois|depois disso|então|em seguida|vários|várias|todos os|todas as|""" +
            """passo a passo|organiz|analis|escrev|redij|traduz|código|program""",
        RegexOption.IGNORE_CASE,
    )

    fun isSimple(prompt: String, hasImages: Boolean, plan: Boolean): Boolean {
        val p = prompt.trim()
        if (hasImages || plan || p.length > 120 || p.count { it == '\n' } > 1) return false
        if (COMPLEX.containsMatchIn(p)) return false
        return Regex("""\be\b""").findAll(p.lowercase()).count() <= 1
    }

    /** The provider to use instead of the active one, or null to keep the active one. */
    fun pick(settings: AppSettings, prompt: String, hasImages: Boolean, plan: Boolean, hasKey: (ProviderConfig) -> Boolean): ProviderConfig? {
        val simple = settings.routerSimpleProviderId?.let { id -> settings.providers.firstOrNull { it.id == id } } ?: return null
        if (simple.id == settings.activeProvider?.id || !hasKey(simple)) return null
        return if (isSimple(prompt, hasImages, plan)) simple else null
    }

    fun costUsd(p: ProviderConfig, tokensIn: Int, tokensOut: Int): Double {
        val (pin, pout) = priceFor(p) ?: return 0.0
        return tokensIn * pin / 1_000_000 + tokensOut * pout / 1_000_000
    }

    /**
     * US$ per 1M tokens (input, output): the provider's own fields when set (Modelos › Editar), otherwise a list
     * price for well-known model families; null when nothing is known, so money limits cannot apply.
     */
    fun priceFor(p: ProviderConfig): Pair<Double, Double>? {
        if (p.priceIn > 0 || p.priceOut > 0) return p.priceIn to p.priceOut
        val m = p.model.lowercase()
        return DEFAULT_PRICES.firstOrNull { (key, _) -> key in m }?.second
    }

    /** Public list prices (US$/1M tokens), most specific first. Edit the provider to override them. */
    val DEFAULT_PRICES: List<Pair<String, Pair<Double, Double>>> = listOf(
        "gpt-4o-mini" to (0.15 to 0.60), "gpt-4o" to (2.50 to 10.0),
        "gpt-4.1-nano" to (0.10 to 0.40), "gpt-4.1-mini" to (0.40 to 1.60), "gpt-4.1" to (2.0 to 8.0),
        "o4-mini" to (1.10 to 4.40), "o3-mini" to (1.10 to 4.40),
        "claude-opus" to (15.0 to 75.0), "claude-sonnet" to (3.0 to 15.0), "claude-3-5-sonnet" to (3.0 to 15.0),
        "claude-haiku" to (0.80 to 4.0), "claude-3-5-haiku" to (0.80 to 4.0),
        "gemini-2.5-pro" to (1.25 to 10.0), "gemini-2.5-flash-lite" to (0.10 to 0.40), "gemini-2.5-flash" to (0.30 to 2.50),
        "gemini-2.0-flash" to (0.10 to 0.40),
        "deepseek-reasoner" to (0.55 to 2.19), "deepseek-chat" to (0.27 to 1.10),
        "mistral-large" to (2.0 to 6.0), "mistral-small" to (0.10 to 0.30),
    )
}
