package com.harnessmobile.app.llm

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Interceptor
import okhttp3.Response
import java.util.concurrent.ConcurrentHashMap

/** Limits the provider reported for this key, from its response headers or from a quota error; null = not reported. */
data class Quota(
    val limitTokens: Long? = null, val remainingTokens: Long? = null, val resetTokens: String? = null,
    val limitRequests: Long? = null, val remainingRequests: Long? = null,
    /** Daily cap from a quota error body (`used`/`limit`), e.g. "Daily prompt token cap reached". */
    val dailyLimit: Long? = null, val dailyUsed: Long? = null,
    val at: Long = System.currentTimeMillis(),
) {
    fun toJson() = buildJsonObject {
        put("limitTokens", limitTokens); put("remainingTokens", remainingTokens); put("resetTokens", resetTokens)
        put("limitRequests", limitRequests); put("remainingRequests", remainingRequests)
        put("dailyLimit", dailyLimit); put("dailyUsed", dailyUsed); put("at", at)
    }
}

/**
 * Watches every model response (an OkHttp interceptor on the shared client) and keeps, per host, what the provider
 * says is left: `x-ratelimit-*` (OpenAI, Groq, DeepSeek, most gateways), `anthropic-ratelimit-*`, and the
 * `used`/`limit` numbers some gateways put in a 429 body.
 */
object QuotaMeter {
    private val byHost = ConcurrentHashMap<String, Quota>()

    fun forUrl(baseUrl: String): Quota? = runCatching { java.net.URI(baseUrl.trim()).host }.getOrNull()?.let { byHost[it.lowercase()] }

    val interceptor = Interceptor { chain ->
        val res = chain.proceed(chain.request())
        runCatching { record(res) }
        res
    }

    private fun record(res: Response) {
        val host = res.request.url.host.lowercase()
        fun h(vararg names: String) = names.firstNotNullOfOrNull { res.header(it) }
        fun n(vararg names: String) = h(*names)?.trim()?.toLongOrNull()
        val prev = byHost[host]
        var q = prev ?: Quota()
        val limitTokens = n("x-ratelimit-limit-tokens", "anthropic-ratelimit-tokens-limit", "anthropic-ratelimit-input-tokens-limit")
        val remainingTokens = n("x-ratelimit-remaining-tokens", "anthropic-ratelimit-tokens-remaining", "anthropic-ratelimit-input-tokens-remaining")
        val limitReq = n("x-ratelimit-limit-requests", "anthropic-ratelimit-requests-limit")
        val remainingReq = n("x-ratelimit-remaining-requests", "anthropic-ratelimit-requests-remaining")
        if (limitTokens != null || remainingTokens != null || limitReq != null || remainingReq != null) {
            q = q.copy(
                limitTokens = limitTokens ?: q.limitTokens, remainingTokens = remainingTokens ?: q.remainingTokens,
                resetTokens = h("x-ratelimit-reset-tokens", "anthropic-ratelimit-tokens-reset") ?: q.resetTokens,
                limitRequests = limitReq ?: q.limitRequests, remainingRequests = remainingReq ?: q.remainingRequests,
                at = System.currentTimeMillis(),
            )
        }
        if (res.code == 429) parseCap(res.peekBody(8_192).string())?.let { (used, limit) -> q = q.copy(dailyUsed = used, dailyLimit = limit, at = System.currentTimeMillis()) }
        if (q != prev && (prev != null || q != Quota(at = q.at))) byHost[host] = q
    }

    /** `{"error":{..."used":260536,"limit":256000...}}` → (used, limit), searched anywhere in the body. */
    internal fun parseCap(body: String): Pair<Long, Long>? {
        val used = Regex(""""used"\s*:\s*(\d+)""").find(body)?.groupValues?.get(1)?.toLongOrNull() ?: return null
        val limit = Regex(""""limit"\s*:\s*(\d+)""").find(body)?.groupValues?.get(1)?.toLongOrNull() ?: return null
        return used to limit
    }

    @Suppress("unused")
    private fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.content?.toLongOrNull()
}
