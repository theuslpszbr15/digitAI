package com.harnessmobile.app.ime

import com.harnessmobile.app.tools.SensitiveData

/**
 * What the Digit keyboard asks the model, and the safety rules around it. Pure logic, no Android: the keyboard
 * service calls this and always shows the result for the user to insert (nothing is typed on its own).
 */
object ImeAssist {
    enum class Action(val label: String) { COMPLETE("Completar"), REWRITE("Reescrever"), SUMMARIZE("Resumir"), FILL("Preencher") }

    /** Field types where the keyboard never sends text anywhere nor offers AI: passwords and PINs. */
    fun isSecretField(inputType: Int): Boolean {
        val cls = inputType and 0x0000000f // TYPE_MASK_CLASS
        val variation = inputType and 0x00000ff0 // TYPE_MASK_VARIATION
        return (cls == 0x1 && variation in setOf(0x80, 0x90, 0xe0)) || // text password, visible password, web password
            (cls == 0x2 && variation == 0x10) // number password
    }

    private val CPF_ANY = Regex("""(?<!\d)\d{3}[.\s]?\d{3}[.\s]?\d{3}[-\s]?\d{2}(?!\d)""")
    private val CARD_ANY = Regex("""(?<!\d)(?:\d[ -]?){12,18}\d(?!\d)""")
    private val SECRET_WORDS = Regex("""(?i)\b(senha|password|pin|cvv|cvc|token|c[oó]digo de seguran[cç]a)\b\s*[:=]?\s*\S+""")

    /** True when [text] carries a CPF, a card number or a "senha: …"-like secret anywhere in it. */
    fun containsSensitive(text: String): Boolean =
        CPF_ANY.findAll(text).any { SensitiveData.isCpf(it.value) } ||
            CARD_ANY.findAll(text).any { SensitiveData.isCard(it.value) } ||
            SECRET_WORDS.containsMatchIn(text)

    const val SYSTEM = "Você é o teclado do Digit. Responda SOMENTE com o texto a inserir no campo, sem aspas, sem explicações, " +
        "no mesmo idioma e tom do usuário. Nunca invente senhas, CPF, cartão ou códigos."

    /** The request for [action] over the text around the cursor; [instruction] is what the user typed for Preencher. */
    fun prompt(action: Action, before: String, selected: String, after: String, instruction: String = "", app: String = ""): String = buildString {
        val where = if (app.isNotBlank()) " (app: $app)" else ""
        when (action) {
            Action.COMPLETE -> append("Continue o texto a partir do cursor$where, com no máximo 2 frases. Devolva só a continuação.\n\nTexto:\n").append(before.takeLast(2_000))
            Action.REWRITE -> append("Reescreva melhor$where (claro, correto, mesmo sentido e tamanho parecido):\n\n").append(selected.ifBlank { before + after }.take(4_000))
            Action.SUMMARIZE -> append("Resuma em poucas linhas$where:\n\n").append(selected.ifBlank { before + after }.take(8_000))
            Action.FILL -> append("Escreva o texto para este campo$where seguindo o pedido: ").append(instruction.take(500))
                .append(if (before.isNotBlank()) "\n\nO campo já tem:\n${before.takeLast(1_000)}" else "")
        }
    }

    /** Rewrite and summary replace the selection, or the whole field when nothing is selected; the others insert at the cursor. */
    fun replacesWholeField(action: Action, selected: String) = (action == Action.REWRITE || action == Action.SUMMARIZE) && selected.isEmpty()

    /** Model answers sometimes come wrapped in quotes or a code fence: strip that, keep the text. */
    fun clean(reply: String): String =
        reply.trim().removePrefix("```").removeSuffix("```").trim()
            .let { if (it.length > 1 && it.first() in "\"“'" && it.last() in "\"”'") it.substring(1, it.length - 1) else it }
}
