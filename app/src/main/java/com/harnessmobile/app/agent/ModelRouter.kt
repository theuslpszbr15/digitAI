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

    fun costUsd(p: ProviderConfig, tokensIn: Int, tokensOut: Int) = tokensIn * p.priceIn / 1_000_000 + tokensOut * p.priceOut / 1_000_000
}
