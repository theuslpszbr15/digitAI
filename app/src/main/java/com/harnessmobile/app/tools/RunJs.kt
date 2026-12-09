package com.harnessmobile.app.tools

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.coroutines.resume

/**
 * Interpretador de código: runs JavaScript in a WebView of its own with the network blocked and no page loaded,
 * so the code can compute, parse and transform data but cannot reach the internet, the phone or the agent's browser.
 */
class RunJs(private val context: Context) : Tool {
    override val name = "run_js"
    override val group = ToolGroups.FILES
    override val description =
        "Roda JavaScript num ambiente isolado (sem internet, sem acesso ao celular) e devolve o valor do `return` e o que foi impresso com console.log. " +
            "Use para contas, estatística, converter/limpar dados, montar tabelas, datas e textos. Ex.: `const v=[3,5,8]; return v.reduce((a,b)=>a+b)/v.length`. Limite de 10 s."
    override val parameters = schema { string("code", "Corpo de uma função JS; use return para devolver o resultado", required = true) }

    private var web: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    private fun view(): WebView = web ?: WebView(context.applicationContext).apply {
        settings.javaScriptEnabled = true
        settings.blockNetworkLoads = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.domStorageEnabled = false
        loadDataWithBaseURL(null, "<html></html>", "text/html", "utf-8", null)
        web = this
    }

    override suspend fun execute(args: JsonObject): ToolOutput {
        val code = args.reqStr("code")
        val wrapped = """
            (function(){var __l=[];var console={log:function(){__l.push([].map.call(arguments,function(x){return typeof x==='object'?JSON.stringify(x):String(x)}).join(' '))}};
            console.error=console.log;console.warn=console.log;
            try{var __r=(function(){ $code
            })();return JSON.stringify({ok:true,r:__r===undefined?null:__r,l:__l})}catch(e){return JSON.stringify({ok:false,e:String(e),l:__l})}})()
        """.trimIndent()
        val raw = withTimeoutOrNull(10_000) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine<String?> { cont -> view().evaluateJavascript(wrapped) { cont.resume(it) } }
            }
        }
        if (raw == null) {
            // A runaway loop keeps that JS thread busy: throw the WebView away so the next call starts clean.
            withContext(Dispatchers.Main) { web?.destroy(); web = null }
            throw ToolException("O código passou de 10 s (laço infinito?) e foi interrompido.")
        }
        val json = runCatching { (Json.parseToJsonElement(raw) as? JsonPrimitive)?.contentOrNull }.getOrNull() ?: return ToolOutput(raw)
        val obj = Json.parseToJsonElement(json) as JsonObject
        val logs = (obj["l"] as? kotlinx.serialization.json.JsonArray)?.joinToString("\n") { (it as JsonPrimitive).content }.orEmpty()
        if ((obj["ok"] as? JsonPrimitive)?.content != "true") throw ToolException("Erro no JavaScript: ${(obj["e"] as? JsonPrimitive)?.content}" + if (logs.isNotEmpty()) "\nSaída:\n$logs" else "")
        val result = obj["r"].toString()
        return ToolOutput((if (logs.isNotEmpty()) "Saída:\n$logs\n\n" else "") + "Resultado: " + result.take(12_000))
    }
}
