package com.harnessmobile.app.update

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/** A published build that can replace the installed one. */
data class UpdateInfo(val version: String, val notes: String, val url: String, val sizeBytes: Long, val sha256: String?)

/** Version maths and release parsing, kept free of Android so it can be unit tested. */
object UpdateRules {
    /** "v0.6.1" or "0.6.1-beta" → [0, 6, 1]; null when there are no digits. */
    fun parts(version: String): List<Int>? =
        Regex("""\d+(\.\d+)*""").find(version)?.value?.split('.')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.isNotEmpty() }

    fun isNewer(remote: String, installed: String): Boolean {
        val a = parts(remote) ?: return false
        val b = parts(installed) ?: return true
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** The APK of a GitHub release object, or null for drafts, pre-releases and releases without an APK. */
    fun parseRelease(release: JsonObject): UpdateInfo? {
        if ((release["draft"] as? JsonPrimitive)?.booleanOrNull == true || (release["prerelease"] as? JsonPrimitive)?.booleanOrNull == true) return null
        val tag = (release["tag_name"] as? JsonPrimitive)?.contentOrNull ?: return null
        val asset = (release["assets"] as? JsonArray)?.map { it.jsonObject }
            ?.firstOrNull { (it["name"] as? JsonPrimitive)?.contentOrNull?.endsWith(".apk", ignoreCase = true) == true } ?: return null
        val url = (asset["browser_download_url"] as? JsonPrimitive)?.contentOrNull ?: return null
        val digest = (asset["digest"] as? JsonPrimitive)?.contentOrNull?.removePrefix("sha256:")?.lowercase()?.takeIf { Regex("[0-9a-f]{64}").matches(it) }
        return UpdateInfo(
            version = tag.removePrefix("v"),
            notes = releaseNotes((release["body"] as? JsonPrimitive)?.contentOrNull.orEmpty()),
            url = url,
            sizeBytes = (asset["size"] as? JsonPrimitive)?.longOrNull ?: 0,
            sha256 = digest,
        )
    }

    /** Only GitHub download links are trusted, even if a release body or API answer tried to point elsewhere. */
    fun isTrustedUrl(url: String): Boolean {
        val u = runCatching { java.net.URI(url) }.getOrNull() ?: return false
        return u.scheme == "https" && (u.host == "github.com" || u.host?.endsWith(".githubusercontent.com") == true)
    }

    /** What changed, without the install/check sections every release repeats; capped so the bar stays light. */
    fun releaseNotes(body: String): String =
        body.replace("\r", "").split(Regex("""(?m)^##\s+(Instalar|Conferir)\b""")).first().trim().take(3_000)
}