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
    @Volatile private var loadError: String? = null

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun view(): WebView = withContext(Dispatchers.Main) {
        web ?: WebView(context.applicationContext).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            webViewClient = object : WebViewClient() {
                override fun onReceivedError(view: WebView, request: android.webkit.WebResourceRequest, error: android.webkit.WebResourceError) {
                    if (request.isForMainFrame) { loadError = error.description?.toString() ?: "erro ${error.errorCode}"; pageDone?.complete(Unit) }
                }

                override fun onReceivedSslError(view: WebView, handler: android.webkit.SslErrorHandler, error: android.net.http.SslError) {
                    // Never accept a bad certificate; say so instead of hanging until the timeout.
                    handler.cancel()
                    loadError = "certificado/conexão segura recusada (SSL ${error.primaryError})"
                    pageDone?.complete(Unit)
                }

                override fun onReceivedHttpError(view: WebView, request: android.webkit.WebResourceRequest, response: android.webkit.WebResourceResponse) {
                    if (request.isForMainFrame && response.statusCode >= 400) loadError = "HTTP ${response.statusCode}"
                }
                override fun onPageFinished(view: WebView, url: String) {
                    pageDone?.complete(Unit)
                    if (visits.lastOrNull()?.first != url) visits += Triple(url, view.title.orEmpty(), System.currentTimeMillis())
                    while (visits.size > 50) visits.removeAt(0)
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
            loadError = null
            view.loadUrl(url)
        }
        withTimeoutOrNull(25_000) { done.await() } ?: return "A página demorou mais de 25 s; conteúdo parcial:\n" + read()
        loadError?.let { err ->
            if (currentUrl().let { it.isNullOrEmpty() || it == "about:blank" }) throw ToolException("Não consegui abrir $url: $err")
            return "Aviso: $err\n" + read()
        }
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

    suspend fun title(): String? = withContext(Dispatchers.Main) { web?.title }

    /** Pages visited in this browser (URL, title, when), newest last; the visible tab and the trace read it. */
    val visits = java.util.concurrent.CopyOnWriteArrayList<Triple<String, String, Long>>()

    suspend fun forward(): String {
        val view = view()
        val can = withContext(Dispatchers.Main) { view.canGoForward().also { if (it) view.goForward() } }
        if (!can) throw ToolException("Não há página seguinte.")
        return settleAndRead()
    }

    suspend fun reload(): String { requireOpen(); withContext(Dispatchers.Main) { web?.reload() }; return settleAndRead() }

    suspend fun stopLoading() = withContext(Dispatchers.Main) { web?.stopLoading(); Unit }

    /** The user tapped the visible tab at ([fx], [fy]) as fractions of the page view. */
    suspend fun tapAt(fx: Double, fy: Double): String {
        requireOpen()
        eval("(function(){var e=document.elementFromPoint(${fx.coerceIn(0.0, 1.0)}*innerWidth,${fy.coerceIn(0.0, 1.0)}*innerHeight);if(!e)return 'none';(e.closest('a,button,input,textarea,select,label,[role=button],[onclick]')||e).click();if(e.focus)e.focus();return 'ok'})()")
        return settleAndRead()
    }

    /**
     * Playwright-style locator: [by] = text, role, label, placeholder, testid or css; [value] the text/role/selector;
     * [name] narrows a role by its accessible name. Returns the matched element's index (marked as data-digit).
     */
    private suspend fun locate(by: String, value: String, name: String?, nth: Int): Int? {
        requireOpen()
        read()
        val js = """
            (function(by,v,name,nth){
              function label(e){return (e.getAttribute('aria-label')||e.innerText||e.value||e.getAttribute('placeholder')||e.getAttribute('title')||e.getAttribute('alt')||'').replace(/\s+/g,' ').trim()}
              function role(e){var r=e.getAttribute('role');if(r)return r;var t=e.tagName.toLowerCase();
                if(t==='a'&&e.href)return 'link';if(t==='button'||(t==='input'&&/^(button|submit|reset)$/.test(e.type)))return 'button';
                if(t==='input'&&e.type==='checkbox')return 'checkbox';if(t==='input'&&e.type==='radio')return 'radio';
                if(t==='input'||t==='textarea')return 'textbox';if(t==='select')return 'combobox';if(/^h[1-6]$/.test(t))return 'heading';return ''}
              function visible(e){var r=e.getBoundingClientRect(),s=getComputedStyle(e);return r.width>1&&r.height>1&&s.visibility!=='hidden'&&s.display!=='none'}
              var low=(v||'').toLowerCase(),all=[];
              if(by==='css'){all=[].slice.call(document.querySelectorAll(v))}
              else if(by==='testid'){all=[].slice.call(document.querySelectorAll('[data-testid="'+v+'"],[data-test-id="'+v+'"],[data-test="'+v+'"]'))}
              else if(by==='label'){[].slice.call(document.querySelectorAll('label')).forEach(function(l){if(label(l).toLowerCase().indexOf(low)>=0){var c=l.control||l.querySelector('input,textarea,select');if(c)all.push(c)}});
                [].slice.call(document.querySelectorAll('[aria-label]')).forEach(function(e){if(e.getAttribute('aria-label').toLowerCase().indexOf(low)>=0)all.push(e)})}
              else if(by==='placeholder'){all=[].slice.call(document.querySelectorAll('[placeholder]')).filter(function(e){return e.getAttribute('placeholder').toLowerCase().indexOf(low)>=0})}
              else if(by==='role'){all=[].slice.call(document.querySelectorAll('*')).filter(function(e){return role(e)===low&&(!name||label(e).toLowerCase().indexOf(name.toLowerCase())>=0)})}
              else {var exact=[],part=[];[].slice.call(document.querySelectorAll('a,button,input,textarea,select,summary,label,[role],[onclick],h1,h2,h3,li,span,div,p,td'))
                .forEach(function(e){var t=label(e).toLowerCase();if(!t)return;if(t===low)exact.push(e);else if(t.indexOf(low)>=0&&t.length<low.length+60)part.push(e)});
                all=exact.concat(part).filter(function(e,i,a){return !a.some(function(o){return o!==e&&e.contains(o)})})}
              all=all.filter(visible);var e=all[nth];if(!e)return -1;
              var idx=e.getAttribute('data-digit');if(idx===null){idx=String(1000+nth);e.setAttribute('data-digit',idx)}
              e.scrollIntoView({block:'center'});return idx})(${JsonPrimitive(by)},${JsonPrimitive(value)},${JsonPrimitive(name ?: "")},$nth)
        """.trimIndent()
        return eval(js).toIntOrNull()?.takeIf { it >= 0 }
    }

    /** Waits until the target exists (Playwright's auto-wait), up to [timeoutMs]. */
    private suspend fun waitLocate(by: String, value: String, name: String?, nth: Int, timeoutMs: Long): Int {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            locate(by, value, name, nth)?.let { return it }
            if (System.currentTimeMillis() > deadline) throw ToolException("Nada encontrado por $by=\"$value\"${name?.let { " ($it)" } ?: ""} em ${timeoutMs / 1000} s. Use browser_read para ver a página.")
            delay(400)
        }
    }

    suspend fun clickBy(by: String, value: String, name: String?, nth: Int, timeoutMs: Long): String = click(waitLocate(by, value, name, nth, timeoutMs))

    suspend fun fillBy(by: String, value: String, name: String?, nth: Int, text: String, submit: Boolean, timeoutMs: Long): String =
        type(waitLocate(by, value, name, nth, timeoutMs), text, submit)

    suspend fun waitFor(by: String, value: String, timeoutMs: Long): String {
        waitLocate(by, value, null, 0, timeoutMs)
        return "Encontrado ($by=\"$value\").\n" + read()
    }

    /** Playwright `expect`: title, url or text must contain [value]; returns PASSOU/FALHOU with what was there. */
    suspend fun expect(what: String, value: String, timeoutMs: Long): String {
        requireOpen()
        val deadline = System.currentTimeMillis() + timeoutMs
        var got = ""
        while (true) {
            got = when (what) {
                "title" -> title().orEmpty()
                "url" -> currentUrl().orEmpty()
                else -> eval("document.body?document.body.innerText:''")
            }
            if (got.contains(value, ignoreCase = true)) return "PASSOU: $what contém \"$value\"."
            if (System.currentTimeMillis() > deadline) return "FALHOU: $what não contém \"$value\" (atual: ${got.replace('\n', ' ').take(300)})."
            delay(400)
        }
    }

    /** JPEG of the page for the visible tab; null when nothing is open. */
    suspend fun snapshot(): String? {
        if (currentUrl().isNullOrEmpty()) return null
        val (image, _) = screenshot()
        return "data:${image.mimeType};base64,${image.base64}"
    }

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
