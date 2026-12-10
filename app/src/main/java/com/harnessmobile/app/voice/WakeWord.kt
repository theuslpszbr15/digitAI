package com.harnessmobile.app.voice

import java.text.Normalizer

/**
 * "Ok Digit": finds the wake phrase in what the on-device recognizer heard, and what came after it in the same
 * sentence ("ok digit abre o spotify" → "abre o spotify"). Recognizers spell the name in several ways.
 */
object WakeWord {
    private val PHRASE = Regex("""\b(ok|okay|oquei|oque|oi|ei|hey|o)\s*,?\s*(digit|digite|digito|digiti|dijit|didjit|diget|dichit|dig it)\b""")

    private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("\\s+"), " ").trim()

    fun heard(text: String): Boolean = PHRASE.containsMatchIn(norm(text))

    /** The request spoken right after the wake phrase, or "" when the person paused after it. */
    fun requestAfter(text: String): String {
        val n = norm(text)
        val m = PHRASE.find(n) ?: return ""
        // Accent stripping keeps one letter per letter in Portuguese, so the cut maps back onto the original text.
        val original = text.replace(Regex("\\s+"), " ").trim()
        val rest = if (original.length == n.length) original.substring(m.range.last + 1) else n.substring(m.range.last + 1)
        return rest.trim().trimStart(',', '.', ' ').trim()
    }
}
