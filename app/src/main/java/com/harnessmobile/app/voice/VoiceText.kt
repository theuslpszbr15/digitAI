package com.harnessmobile.app.voice

/** Pure helpers for the voice conversation: what to say out loud and how to read a short spoken reply. */
object VoiceText {
    enum class Reply { YES, NO, END, OTHER }

    private val yes = Regex("""^(sim|pode|pode sim|pode fazer|pode ir|faz|faça|faz sim|fazer|isso|isso mesmo|ok|okay|beleza|claro|confirmo|confirma|manda|manda ver|vai|bora|positivo|aham|uhum|com certeza)( sim| pode| por favor| aí)?$""")
    private val no = Regex("""^(não|nao|cancela|cancelar|negativo|deixa|deixa pra lá|deixa para lá|esquece|melhor não|não pode|nem)( não| obrigado| obrigada)?$""")
    private val end = Regex("""^(tchau|até mais|até logo|valeu|obrigado|obrigada|brigado|só isso|é só isso|era só isso|pode parar|para|pare|parar|chega|encerrar|encerra|sair|fim|nada|nada não)( digit)?( obrigado| obrigada| valeu)?$""")

    fun normalize(s: String): String = s.lowercase()
        .replace(Regex("""[.,!?;:"“”]"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()
        .replace(Regex("""^(ok |okay )?digit\b\s*"""), "")
        .trim()

    /** Reads a short reply: yes and no answer a question, end closes the conversation; anything else is a new request. */
    fun reply(heard: String): Reply {
        val t = normalize(heard)
        return when {
            t.isEmpty() -> Reply.OTHER
            yes.matches(t) -> Reply.YES
            no.matches(t) -> Reply.NO
            end.matches(t) -> Reply.END
            else -> Reply.OTHER
        }
    }

    private val yesStart = Regex("""^(sim|claro|com certeza|confirmo|confirma|autorizo|pode fazer|pode sim|pode mandar|pode ir|pode enviar|faz sim|faça sim)(\s|$)""")
    private val noStart = Regex("""^(não|nao|cancela|cancelar|deixa|esquece|negativo)(\s|$)""")

    /** For a yes/no question the sentence may go on after the answer ("sim, pode fazer", "não, deixa"). */
    fun answer(heard: String): Reply {
        val exact = reply(heard)
        if (exact != Reply.OTHER) return exact
        val t = normalize(heard)
        return when {
            yesStart.containsMatchIn(t) -> Reply.YES
            noStart.containsMatchIn(t) -> Reply.NO
            else -> Reply.OTHER
        }
    }

    private val explicitYes = Regex("""^(sim|pode|pode sim|pode fazer|pode mandar|pode enviar|pode ir|confirmo|confirma|autorizo)( sim| pode| por favor)?$""")

    /**
     * A voice reply to an approval card. [asked]: the question was just read out loud (Ok Digit), so a natural answer
     * counts; otherwise (continuous voice hears the whole run) only explicit words do, never fillers like "ok" or "isso".
     * In banking, shopping and e-mail apps ([sensitiveApp]) a yes by voice never approves; a no always denies.
     */
    fun approvalReply(heard: String, asked: Boolean, sensitiveApp: Boolean): Reply {
        val explicit = explicitYes.matches(normalize(heard))
        val r = when {
            explicit -> Reply.YES
            asked -> answer(heard)
            else -> reply(heard)
        }
        return when {
            r != Reply.YES -> r
            sensitiveApp -> Reply.OTHER
            !asked && !explicit -> Reply.OTHER
            else -> Reply.YES
        }
    }

    /** Any spoken yes, natural ("ok", "isso") or explicit ("pode enviar"), to explain why it did not approve. */
    fun saidYes(heard: String): Boolean = reply(heard) == Reply.YES || explicitYes.matches(normalize(heard))

    /** Markdown and links read badly by voice: keep the words, drop the symbols, stop at a sentence near [max] chars. */
    fun speakable(text: String, max: Int = 280): String {
        val t = text
            .replace(Regex("""```[\s\S]*?```"""), " ")
            .replace(Regex("""!\[[^\]]*]\([^)]*\)"""), " ")
            .replace(Regex("""\[([^\]]+)]\([^)]*\)"""), "$1")
            .replace(Regex("""https?://\S+"""), "o link")
            .replace(Regex("""^\s*([-+]|\d+\.)\s+""", RegexOption.MULTILINE), "")
            .replace(Regex("""[*_`#>|~]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .replace(Regex("""\s+([.,!?;:])"""), "$1")
            .trim()
        if (t.length <= max) return t
        val cut = t.take(max)
        val end = cut.lastIndexOfAny(charArrayOf('.', '!', '?'))
        if (end >= max / 2) return cut.take(end + 1)
        val words = cut.substringBeforeLast(' ').trimEnd(',', ';', ':')
        return if (words.endsWith('.') || words.endsWith('!') || words.endsWith('?')) words else "$words…"
    }

    /** The approval question out loud: the first line of what the tool is about to do, then "Posso?". */
    fun approvalQuestion(summary: String): String {
        val first = speakable(summary.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty(), 160).trimEnd('.')
        return if (first.isBlank()) "Posso continuar? Diga sim ou não." else "Preciso da sua permissão: $first. Posso? Diga sim ou não."
    }
}
