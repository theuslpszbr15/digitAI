package com.harnessmobile.app.device

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.Base64
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import com.harnessmobile.app.llm.ImageData
import com.harnessmobile.app.tools.ToolException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/**
 * An off-screen WebView the agent drives like Playwright: open, read (numbered elements), click, type, eval, screenshot.
 * It never touches the user's screen, so it works while other apps are in front.
 */
class HeadlessBrowser(private val context: Context) {
    private var web: WebView? = null
    private var pageDone: CompletableDeferred<Unit>? = null

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun view(): WebView = withContext(Dispatchers.Main) {
        web ?: WebView(context.applicationContext).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    pageDone?.complete(Unit)
                }
            }
            layoutTo(this)
            web = this
        }
    }

    private fun layoutTo(view: WebView) {
        val w = View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY)
        val h = View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY)
        view.measure(w, h)
        view.layout(0, 0, WIDTH, HEIGHT)
    }

    suspend fun open(url: String): String {
        val view = view()
        val done = CompletableDeferred<Unit>()
        withContext(Dispatchers.Main) {
            pageDone = done
            view.loadUrl(url)
        }
        withTimeoutOrNull(25_000) { done.await() } ?: return "A página demorou mais de 25 s; conteúdo parcial:\n" + read()
        delay(600)
        return read()
    }

    /** Runs JS and returns its JSON-decoded result as a string. */
    suspend fun eval(script: String): String {
        val view = view()
        val raw = withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<String?> { cont -> view.evaluateJavascript(script) { cont.resume(it) } }
        }
        if (raw == null || raw == "null") return ""
        return runCatching { (Json.parseToJsonElement(raw) as? JsonPrimitive)?.contentOrNull ?: raw }.getOrDefault(raw)
    }

    /** Labels of the elements from the last [read], keyed by their [n] index, so a click can be judged before it happens. */
    @Volatile
    var lastLabels: Map<Int, String> = emptyMap()
        private set

    suspend fun read(maxText: Int = 6000): String {
        requireOpen()
        val snapshot = eval("($SNAPSHOT_JS)($maxText)")
        lastLabels = Regex("""^\[(\d+)] (.*)$""", RegexOption.MULTILINE).findAll(snapshot)
            .associate { it.groupValues[1].toInt() to it.groupValues[2] }
        return snapshot
    }

    suspend fun click(index: Int): String {
        requireOpen()
        val r = eval("(function(){var e=document.querySelector('[data-digit=\"$index\"]');if(!e)return 'missing';e.scrollIntoView({block:'center'});e.click();return 'ok'})()")
        if (r == "missing") throw ToolException("Elemento $index não existe; chame browser_read de novo.")
        return settleAndRead()
    }

    suspend fun type(index: Int, text: String, submit: Boolean): String {
        requireOpen()
        val js = """
            (function(){var e=document.querySelector('[data-digit="$index"]');if(!e)return 'missing';
            e.focus();var proto=e.tagName==='TEXTAREA'?HTMLTextAreaElement.prototype:HTMLInputElement.prototype;
            var set=Object.getOwnPropertyDescriptor(proto,'value');if(set&&set.set&&e.tagName!=='SELECT'){set.set.call(e,${JsonPrimitive(text)})}else{e.value=${JsonPrimitive(text)}}
            e.dispatchEvent(new Event('input',{bubbles:true}));e.dispatchEvent(new Event('change',{bubbles:true}));
            if($submit){var k={key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true};e.dispatchEvent(new KeyboardEvent('keydown',k));
            e.dispatchEvent(new KeyboardEvent('keyup',k));if(e.form){e.form.requestSubmit?e.form.requestSubmit():e.form.submit()}}
            return 'ok'})()
        """.trimIndent()
        if (eval(js) == "missing") throw ToolException("Elemento $index não existe; chame browser_read de novo.")
        return if (submit) settleAndRead() else "Texto digitado."
    }

    suspend fun scroll(down: Boolean): String {
        requireOpen()
        eval("window.scrollBy(0, ${if (down) 1 else -1} * window.innerHeight * 0.8)")
        delay(300)
        return read()
    }

    suspend fun back(): String {
        val view = view()
        val can = withContext(Dispatchers.Main) { view.canGoBack().also { if (it) view.goBack() } }
        if (!can) throw ToolException("Não há página anterior.")
        return settleAndRead()
    }

    suspend fun screenshot(): Pair<ImageData, String> {
        val view = view()
        requireOpen()
        val bitmap = withContext(Dispatchers.Main) {
            layoutTo(view)
            Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        return withContext(Dispatchers.Default) {
            val scaled = Bitmap.createScaledBitmap(bitmap, WIDTH * 2 / 3, HEIGHT * 2 / 3, true)
            val bytes = ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.JPEG, 70, it) }.toByteArray()
            ImageData(Base64.encodeToString(bytes, Base64.NO_WRAP)) to "Captura da página (${scaled.width}x${scaled.height})."
        }
    }

    suspend fun currentUrl(): String? = withContext(Dispatchers.Main) { web?.url }

    private suspend fun settleAndRead(): String {
        val view = view()
        val done = CompletableDeferred<Unit>()
        withContext(Dispatchers.Main) { pageDone = done }
        // A click may or may not navigate; wait briefly for a load, then for the DOM to settle.
        withTimeoutOrNull(4_000) { done.await() }
        delay(700)
        return "URL: ${withContext(Dispatchers.Main) { view.url }}\n" + read()
    }

    private suspend fun requireOpen() {
        if (currentUrl().isNullOrEmpty()) throw ToolException("Nenhuma página aberta; use browser_open primeiro.")
    }

    suspend fun close() = withContext(Dispatchers.Main) {
        web?.destroy()
        web = null
    }

    companion object {
        const val WIDTH = 1080
        const val HEIGHT = 2000

        /** Marks visible interactive elements with data-digit and returns a compact outline plus page text. */
        private val SNAPSHOT_JS = """
            function(maxText){
              var sel='a[href],button,input,textarea,select,summary,[role=button],[role=link],[role=tab],[role=menuitem],[role=checkbox],[onclick],[contenteditable=true]';
              var out=[],n=0;
              document.querySelectorAll('[data-digit]').forEach(function(e){e.removeAttribute('data-digit')});
              document.querySelectorAll(sel).forEach(function(e){
                var r=e.getBoundingClientRect();var s=getComputedStyle(e);
                if(r.width<2||r.height<2||s.visibility==='hidden'||s.display==='none')return;
                if(n>=150)return;
                e.setAttribute('data-digit',n);
                var t=(e.innerText||e.value||e.getAttribute('aria-label')||e.getAttribute('placeholder')||e.getAttribute('title')||e.getAttribute('alt')||'').replace(/\s+/g,' ').trim().slice(0,90);
                var tag=e.tagName.toLowerCase();var kind=tag==='input'?'input['+(e.type||'text')+']':tag;
                var extra=tag==='a'?' → '+(e.getAttribute('href')||'').slice(0,80):'';
                var vis=(r.bottom<0||r.top>innerHeight)?' (fora da tela)':'';
                out.push('['+n+'] '+kind+(t?' "'+t+'"':'')+extra+vis);n++;
              });
              var text=(document.body?document.body.innerText:'').replace(/\n{3,}/g,'\n\n').trim();
              if(text.length>maxText)text=text.slice(0,maxText)+'\n…[texto cortado]';
              return 'Título: '+document.title+'\nURL: '+location.href+'\n\nELEMENTOS\n'+(out.join('\n')||'(nenhum)')+'\n\nTEXTO\n'+text;
            }
        """.trimIndent()
    }
}
