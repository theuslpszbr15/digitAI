package com.harnessmobile.app.llm

/** Turns raw provider errors into a short hint the user can act on; the original message is always kept. */
object ErrorHints {
    fun explain(e: Exception): String {
        val raw = e.message ?: e.toString()
        val hint = if (e is LlmException) hintFor(e.statusCode, raw) else null
        return if (hint == null) raw else "$hint\n\n$raw"
    }

    internal fun hintFor(status: Int?, message: String): String? {
        val m = message.lowercase()
        return when {
            "sem responder" in m -> "Os modelos de raciocínio e os planos gratuitos podem demorar para começar. Aumente \"Esperar o modelo\" em Agente, ou escolha um modelo mais rápido."
            status == 402 || "insufficient balance" in m || "balance_exhausted" in m || "insufficient_quota" in m || "insufficient credit" in m ->
                "Acabou o saldo/crédito da sua conta nesse provedor. A chave está certa; recarregue no site do provedor ou use outro provedor."
            status == 401 || status == 403 -> "A chave foi recusada. Confira o provedor e a chave em Modelos › Editar (use Testar)."
            (status == 404 || status == 410) && ("model" in m || "end of life" in m || "function '" in m || "page not found" in m) -> "O modelo não existe nesse provedor, ou foi aposentado. Use Buscar modelos e escolha outro."
            (status == 400 || status == 422) && ("tool" in m || "function" in m) &&
                ("not support" in m || "unsupported" in m || "does not support" in m || "tool choice requires" in m || "tool-call-parser" in m) ->
                "Este modelo parece não aceitar ferramentas, e o Digit precisa delas para controlar o celular. Escolha um modelo com suporte a function calling."
            status == 413 || ((status == 400) && ("context" in m || "too long" in m || "maximum" in m && "token" in m)) ->
                "A conversa ficou maior que a janela do modelo. Comece uma nova conversa ou use um modelo com contexto maior."
            status == 429 && QuotaCap.isLongCap(message) ->
                "Você atingiu o limite diário deste provedor" + (QuotaCap.resetText(message)?.let { "; ele libera de novo $it" } ?: "") +
                    ". Esperar alguns minutos não resolve: troque de modelo (ou defina um modelo reserva em Agente)" +
                    (QuotaCap.link(message)?.let { ". O provedor pede para visitar $it" } ?: "") + "."
            status == 429 -> "Limite de uso ou cota do provedor atingido. Aguarde um pouco ou troque de modelo."
            status != null && status >= 500 -> "O provedor está instável agora. Tente de novo em instantes ou troque de modelo."
            "falha de rede" in m || "conexão interrompida" in m -> "Sem conexão com o provedor. Confira a internet (e a URL, se for um servidor próprio)."
            status == 400 || status == 422 -> "O provedor recusou o pedido. O texto técnico abaixo diz o motivo; se persistir, troque de modelo na faixa acima do campo de mensagem."
            else -> null
        }
    }
}
