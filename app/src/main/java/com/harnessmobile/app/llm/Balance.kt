package com.harnessmobile.app.llm

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Request

/** What a provider says is left on the account; [amount] null = it does not tell (Groq, NVIDIA and most others). */
data class Balance(val amount: Double?, val currency: String?, val exhausted: Boolean, val source: String, val at: Long = System.currentTimeMillis()) {
    /** Under about US$ 0.50 (or ¥ 3), or already out. */
    val low: Boolean get() = exhausted || (amount != null && amount < if (currency == "CNY") 3.0 else 0.5)

    fun toJson(id: String) = buildJsonObject {
        put("id", id); put("amount", amount); put("currency", currency); put("exhausted", exhausted); put("low", low); put("source", source); put("at", at)
    }
}

/**
 * Reads the balance from the APIs that expose one: DeepSeek (`/user/balance`), OpenRouter (`/credits`) and
 * one-api/new-api gateways such as MaiToken (`/dashboard/billing/subscription` + `/usage`). Any failure is "unknown".
 */
object BalanceCheck {
    suspend fun fetch(p: ProviderConfig, apiKey: String): Balance? = withContext(Dispatchers.IO) {
        if (apiKey.isBlank() || p.kind != ProviderKind.OPENAI_COMPATIBLE) return@withContext null
        val base = p.baseUrl.trimEnd('/')
        runCatching {
            when {
                "api.deepseek.com" in base -> get("https://api.deepseek.com/user/balance", apiKey)?.let(::deepseek)
                "openrouter.ai" in base -> get("$base/credits", apiKey)?.let(::openRouter)
                else -> oneApi(base, apiKey)
            }
        }.getOrNull()
    }

    internal fun deepseek(o: JsonObject): Balance? {
        val info = (o["balance_infos"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
        val amount = (info["total_balance"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
        val available = (o["is_available"] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() ?: true
        return Balance(amount, (info["currency"] as? JsonPrimitive)?.contentOrNull, !available || (amount != null && amount <= 0), "DeepSeek /user/balance")
    }

    internal fun openRouter(o: JsonObject): Balance? {
        val d = o["data"] as? JsonObject ?: return null
        val total = (d["total_credits"] as? JsonPrimitive)?.doubleOrNull ?: return null
        val used = (d["total_usage"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
        val left = total - used
        return Balance(left, "USD", left <= 0, "OpenRouter /credits")
    }

    private fun oneApi(base: String, key: String): Balance? {
        val sub = get("$base/dashboard/billing/subscription", key) ?: return null
        val limit = (sub["hard_limit_usd"] as? JsonPrimitive)?.doubleOrNull ?: return null
        // Gateways report an "unlimited" key as a huge limit: no balance worth showing.
        if (limit >= 100_000_000) return null
        val usage = get("$base/dashboard/billing/usage", key)?.let { (it["total_usage"] as? JsonPrimitive)?.doubleOrNull } ?: 0.0
        val left = limit - usage / 100.0
        return Balance(left, "USD", left <= 0, "cobrança do gateway")
    }

    private fun get(url: String, key: String): JsonObject? {
        val req = Request.Builder().url(url).header("Authorization", "Bearer $key").header("Accept", "application/json").build()
        return defaultHttpClient.newBuilder().callTimeout(java.time.Duration.ofSeconds(6)).build().newCall(req).execute().use { r ->
            if (!r.isSuccessful) null else runCatching { LlmJson.parseToJsonElement(r.body?.string().orEmpty()).jsonObject }.getOrNull()
        }
    }
}
