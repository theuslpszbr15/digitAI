package com.harnessmobile.app.tools

import android.util.Base64
import com.harnessmobile.app.agent.SensitiveApps
import com.harnessmobile.app.data.VisualMemoryStore
import com.harnessmobile.app.device.HarnessAccessibilityService
import com.harnessmobile.app.ime.ImeAssist
import com.harnessmobile.app.llm.ImageData
import kotlinx.serialization.json.JsonObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Memória visual: keep the screen when the user asks, and find it again later. */
fun visualMemoryTools(store: VisualMemoryStore, lastUserText: () -> String): List<Tool> = listOf(RememberScreen(store, lastUserText), RecallVisual(store))

private class RememberScreen(private val store: VisualMemoryStore, private val lastUserText: () -> String) : Tool {
    override val name = "remember_screen"
    override val group = ToolGroups.AGENT
    override val description = "Guarda um print da tela atual com uma nota (\"preço do fone na loja X\", \"onde parei no app Y\"). " +
        "SÓ quando o usuário pedir para lembrar/guardar algo da tela. Bancos, senhas e dados sensíveis são recusados."
    override val parameters = schema { string("note", "O que lembrar, em poucas palavras, com o valor que importa", required = true) }

    override fun blockReason(args: JsonObject): String? =
        if (!VisualMemoryStore.userAsked(lastUserText())) "Memória visual só é criada quando o usuário pede para lembrar ou guardar algo" else null

    override suspend fun execute(args: JsonObject): ToolOutput {
        val service = HarnessAccessibilityService.require()
        val pkg = service.foregroundPackage().orEmpty()
        if (SensitiveApps.isBank(pkg) || SensitiveApps.isSensitive(pkg)) throw ToolException("Não guardo print de banco ou de app sensível ($pkg).")
        if (service.hasSensitiveOnScreen()) throw ToolException("A tela tem campo de senha, CPF ou cartão: não guardo esse print. Posso guardar só a nota com memory_save, sem o dado sensível.")
        val note = args.reqStr("note")
        if (ImeAssist.containsSensitive(note)) throw ToolException("A nota tem dado sensível; reescreva sem ele.")
        val (image, _) = service.screenshot(maxSide = 1080)
        val screen = service.screenKey().orEmpty()
        val label = runCatching { service.packageManager.getApplicationLabel(service.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
        val bytes = Base64.decode(image.base64, Base64.DEFAULT)
        val thumb = runCatching {
            val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            val small = android.graphics.Bitmap.createScaledBitmap(bmp, 240, (bmp.height * 240f / bmp.width).toInt().coerceAtLeast(1), true)
            java.io.ByteArrayOutputStream().also { small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 70, it) }.toByteArray()
        }.getOrNull()
        val m = store.add(note, label, screen.substringAfter('|', ""), bytes, thumb)
        return ToolOutput("Guardei (memória visual ${m.id}): \"${m.note}\" em $label. O usuário vê e apaga em Configurações › Agente › Memória visual.")
    }
}

private class RecallVisual(private val store: VisualMemoryStore) : Tool {
    override val name = "recall_visual"
    override val group = ToolGroups.AGENT
    override val description = "Procura nas memórias visuais (prints que o usuário pediu para lembrar) e devolve as notas e o print da melhor."
    override val parameters = schema { string("query", "O que procurar (ex.: preço do fone)", required = true) }

    override suspend fun execute(args: JsonObject): ToolOutput {
        val hits = store.search(args.reqStr("query"))
        if (hits.isEmpty()) return ToolOutput("Nenhuma memória visual guardada.")
        val fmt = SimpleDateFormat("dd/MM HH:mm", Locale("pt", "BR"))
        val text = hits.joinToString("\n") { "- [${it.id}] ${fmt.format(Date(it.createdAt))} · ${it.app}${if (it.screen.isNotBlank()) " · ${it.screen}" else ""}: ${it.note}" }
        val best = store.image(hits.first().id)?.let { ImageData(Base64.encodeToString(it, Base64.NO_WRAP), "image/jpeg") }
        return ToolOutput("Memórias visuais (a primeira vai como imagem):\n$text", best)
    }
}
