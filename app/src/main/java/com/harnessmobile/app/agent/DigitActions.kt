package com.harnessmobile.app.agent

import android.accessibilityservice.AccessibilityService
import android.content.Context
import com.harnessmobile.app.HarnessApp
import com.harnessmobile.app.device.HarnessAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One-tap actions that start from outside the chat: the widget, Quick Settings tiles and the bubble. */
object DigitActions {
    private val scope = CoroutineScope(Dispatchers.Main)

    const val EXPLAIN_PROMPT =
        "Leia a tela que está aberta agora (read_screen; screenshot se for imagem, vídeo ou jogo) e me diga em poucas linhas o que é, " +
            "o que importa nela e o que dá para fazer ali. Não toque em nada e não abra nenhum app."

    /** "O que é isso?": a read-only run over whatever app is in front; the answer comes in the bubble and a notification. */
    fun explainScreen(context: Context) {
        val app = context.applicationContext as HarnessApp
        scope.launch {
            // From a tile the notification shade is still down: close it so the agent reads the app, not the shade.
            HarnessAccessibilityService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            delay(600)
            if (HarnessAccessibilityService.instance == null) {
                com.harnessmobile.app.agent.AgentService.postMessage(app, "Digit", "Ligue a Acessibilidade do Digit para ele ler a tela.")
                return@launch
            }
            app.session.newConversation()
            app.session.send(EXPLAIN_PROMPT, title = "O que é isso?", readOnly = true)
        }
    }

    fun runShortcut(context: Context, name: String) {
        val app = context.applicationContext as HarnessApp
        scope.launch {
            app.session.newConversation()
            app.session.send("Rode o atalho \"$name\"")
        }
    }

    /**
     * "Desfazer": the actions of the last task, newest first, handed to the agent with the rule that only what can be
     * reversed on screen is reversed (typed text erased, toggles back, screens back); sent messages and payments are not.
     */
    fun undoPrompt(trace: RunTrace): String? {
        val done = trace.steps.filter { !it.error && it.decision != "negado" && it.decision != "bloqueado" && it.tool !in READS }
        if (done.isEmpty()) return null
        val list = done.reversed().take(25).joinToString("\n") { "- ${it.tool} ${it.args.take(160)}" }
        return "Desfaça o que você fez na tarefa \"${trace.prompt.take(120)}\", na ordem inversa e só o que puder ser revertido na tela: " +
            "apague o que digitou, volte opções que ligou/desligou, desmarque o que marcou e volte para a tela de antes. " +
            "Mensagens enviadas, pagamentos e coisas apagadas não voltam: diga quais não deu para desfazer. " +
            "Leia a tela antes de cada passo. Ações feitas (da última para a primeira):\n$list"
    }

    private val READS = setOf("read_screen", "screenshot", "wait", "wait_for_text", "todo", "memory_save", "ask_user", "notify", "web_search", "fetch_url", "browser_read", "browser_screenshot", "browser_expect")
}
