package com.harnessmobile.app.tools

import android.content.Context
import com.harnessmobile.app.device.ScreenText
import kotlinx.serialization.json.JsonObject

/** "Traduz essa tela", "lê pra mim": the same actions as the Quick Settings tiles, for the agent. */
fun screenTextTools(context: Context): List<Tool> = listOf(TranslateScreen(context), ReadAloud(context))

private class TranslateScreen(private val context: Context) : Tool {
    override val name = "translate_screen"
    override val description = "Traduz o texto do app aberto para o idioma do celular e mostra a tradução por cima da tela (o usuário toca para fechar). " +
        "Use quando o usuário pedir para traduzir a tela; depois responda com um resumo e não toque em mais nada."
    override val parameters = schema {}
    override suspend fun execute(args: JsonObject) = ToolOutput(ScreenText.translate(context))
}

private class ReadAloud(private val context: Context) : Tool {
    override val name = "read_aloud"
    override val description = "Lê em voz alta, com a voz do celular, o texto da tela aberta, ou o 'text' informado. " +
        "Aparece um controle com Pausar e Parar. Use quando o usuário pedir para ler algo."
    override val parameters = schema { string("text", "Texto para ler; vazio = a tela aberta") }
    override suspend fun execute(args: JsonObject) = ToolOutput(ScreenText.readAloud(context, args.str("text")?.takeIf { it.isNotBlank() }))
}
