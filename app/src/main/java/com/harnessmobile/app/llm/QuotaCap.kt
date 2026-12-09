package com.harnessmobile.app.llm

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * A 429 that is not a short rate limit but a daily (or monthly) quota: retrying in seconds is useless, the provider
 * opens again at a fixed time. Recognized by wording ("daily", "per day", "token cap") or a `resets_at` field.
 */
object QuotaCap {
    private val LONG = Regex("""daily|per day|per-day|/day|today|token cap|quota exceeded|monthly|per month|resets_at|limite di[áa]rio""", RegexOption.IGNORE_CASE)
    private val RESET = Regex(""""?(?:resets_at|reset_at|resetAt)"?\s*[:=]\s*"([^"]+)"""")
    private val VISIT = Regex("""https?://[^\s"'\\,}]+""")

    fun isLongCap(message: String): Boolean = "429" in message.take(12) && LONG.containsMatchIn(message) || RESET.containsMatchIn(message)

    /** When it opens again, from `resets_at` (ISO-8601), in epoch ms; null when not given. Spaces some gateways add are tolerated. */
    fun resetsAt(message: String): Long? {
        val raw = RESET.find(message)?.groupValues?.get(1)?.replace(" ", "")?.takeIf { it.isNotBlank() } ?: return null
        return runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()
    }

    /** "às 21:00" (or "amanhã às 21:00") in the phone's time zone. */
    fun resetText(message: String, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String? {
        val at = resetsAt(message) ?: return null
        val t = Instant.ofEpochMilli(at).atZone(zone)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val hm = t.format(DateTimeFormatter.ofPattern("HH:mm"))
        return when (t.toLocalDate()) {
            today -> "hoje às $hm"
            today.plusDays(1) -> "amanhã às $hm"
            else -> t.format(DateTimeFormatter.ofPattern("dd/MM 'às' HH:mm"))
        }
    }

    /** The page the provider asks to visit (account check, upgrade), when the error names one. */
    fun link(message: String): String? = VISIT.find(message)?.value
}
