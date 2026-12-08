package com.harnessmobile.app.tools

/**
 * Decides, from the visible label of a button, whether tapping it sends something out of the phone, spends money or
 * destroys data. This is code, not a prompt: a model that ignores its instructions still cannot tap these without the
 * user's approval. Labels are matched at the start, in Portuguese, English and Spanish, so "Enviar mensagem" and
 * "Pay $12.00" match while "Não enviar" does not.
 */
object SensitiveActions {
    private val VERBS = Regex(
        """^[\W_]*(enviar|envie|send|submit|pagar|pague|pay|comprar|compre|buy|purchase|confirmar|confirme|confirm|""" +
            """finalizar|finalize|place order|fazer pedido|pedir|order|transferir|transfira|transfer|apagar|excluir|deletar|delete|eliminar|""" +
            """publicar|postar|post|tweetar|assinar|subscribe|doar|donate|sacar|withdraw|depositar|deposit|ligar|discar|chamar|call|dial)\b""",
    )

    fun isSensitiveLabel(label: String?): Boolean {
        val text = label?.trim()?.lowercase().orEmpty()
        return text.isNotEmpty() && VERBS.containsMatchIn(text)
    }

    fun anySensitive(labels: Collection<String>) = labels.any(::isSensitiveLabel)

    /** The text shown in the approval card for a tap: what is being pressed and what the form holds right now. */
    fun describeTap(labels: List<String>, app: String?, form: String): String {
        val what = labels.firstOrNull(::isSensitiveLabel) ?: labels.firstOrNull() ?: "um elemento"
        return buildString {
            append("Tocar em «").append(what.take(80)).append('»')
            if (!app.isNullOrBlank()) append(" no app ").append(app)
            if (form.isNotBlank()) append("\n\nO que está nos campos agora:\n").append(form)
        }
    }
}
