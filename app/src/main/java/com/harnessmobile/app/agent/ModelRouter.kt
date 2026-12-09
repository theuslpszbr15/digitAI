package com.harnessmobile.app.agent

import com.harnessmobile.app.data.AppSettings
import com.harnessmobile.app.llm.ProviderConfig

/**
 * Picks the model for a request. With a "simple" provider set in Agente, requests that score as simple go to it
 * (cheap, fast or local) and everything else to the active model; when the simple one fails, the active model takes over.
 *
 * v2: the score counts what the request really asks for (separate actions, steps chained with "e"/"depois", heavy
 * verbs like fill/compare/summarize, length, images, plan mode) instead of a yes/no rule, and the bar adapts to how
 * the simple model actually did: when its recent routed runs went wrong (errors, stops, or the user said "fez errado"),
 * only the most trivial requests keep going to it.
 */
object ModelRouter {
    private val COMPLEX = Regex(
        """formul|cadastr|preench|compar|pesquis|resum|relat|planilh|vários|várias|todos os|todas as|""" +
            """passo a passo|organiz|analis|escrev|redij|traduz|código|program|calcul|agend|lista de|desenh|edit[ae]|anima|projeto|paisag|montag|vídeo|layout""",
        RegexOption.IGNORE_CASE,
    )
    private val CHAIN = Regex("""\b(e depois|depois disso|depois|então|em seguida|e também|aí)\b|[;,]\s*(e\s+)?(abr|mand|envi|lig|toc|digit|busc|procur)""", RegexOption.IGNORE_CASE)
    private val ACTION = Regex(
        """\b(abr[aei]\w*|mand[aeo]\w*|envi[aeo]\w*|lig[aeu]\w*|deslig\w*|toc[aeo]\w*|digit\w*|busc\w*|procur\w*|apag\w*|""" +
            """salv\w*|compartilh\w*|respond\w*|copi\w*|baix\w*|instal\w*|fech\w*|marc\w*|cri[ae]\w*|fa[çz]\w*|adicion\w*|coloq\w*|coloc\w*|escolh\w*|selecion\w*|mont\w*)""",
        RegexOption.IGNORE_CASE,
    )

    /** 0 = trivial (one action), higher = more steps or reasoning. Requests scoring above the bar go to the strong model. */
    fun complexity(prompt: String, hasImages: Boolean, plan: Boolean): Int {
        val p = prompt.trim()
        var score = 0
        if (hasImages || plan) score += 4
        score += (p.length - 60).coerceAtLeast(0) / 50
        score += p.count { it == '\n' }
        score += COMPLEX.findAll(p).map { it.value.lowercase() }.distinct().count() * 2
        score += CHAIN.findAll(p).count()
        score += (ACTION.findAll(p).count() - 1).coerceAtLeast(0)
        return score
    }

    fun isSimple(prompt: String, hasImages: Boolean, plan: Boolean, bar: Int = DEFAULT_BAR): Boolean = complexity(prompt, hasImages, plan) <= bar

    /** How strict to be: the default bar, or 0 when the simple model failed in at least 40% of its last routed runs. */
    fun bar(recent: List<RunSummary>, simpleModel: String): Int {
        val routed = recent.filter { it.route?.startsWith("roteador") == true && it.model == simpleModel }.take(10)
        if (routed.size < 4) return DEFAULT_BAR
        val bad = routed.count { it.status == "error" || it.status == "stopped" || it.verdict == "wrong" }
        return if (bad * 10 >= routed.size * 4) 0 else DEFAULT_BAR
    }

    const val DEFAULT_BAR = 1

    /** The provider to use instead of the active one, or null to keep the active one. */
    fun pick(
        settings: AppSettings, prompt: String, hasImages: Boolean, plan: Boolean,
        recent: List<RunSummary> = emptyList(), hasKey: (ProviderConfig) -> Boolean,
    ): ProviderConfig? {
        val simple = settings.routerSimpleProviderId?.let { id -> settings.providers.firstOrNull { it.id == id } } ?: return null
        if (simple.id == settings.activeProvider?.id || !hasKey(simple)) return null
        // A model the capability test showed cannot call tools is never picked for an agent run.
        if (simple.caps[simple.model]?.tools == false) return null
        return if (isSimple(prompt, hasImages, plan, bar(recent, simple.model))) simple else null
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
