package com.harnessmobile.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewAssetLoader
import com.harnessmobile.app.HarnessApp
import com.harnessmobile.app.agent.AgentService
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@OptIn(FlowPreview::class)
class MainActivity : ComponentActivity() {
    private lateinit var webView: WebView
    private lateinit var bridge: DigitBridge
    private var pageReady = false

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { pushSettings() }

    private val imagePicker =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty() && ::bridge.isInitialized) bridge.addFiles(uris)
        }

    private val voiceLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val spoken = result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (result.resultCode == RESULT_OK && !spoken.isNullOrBlank() && ::bridge.isInitialized) bridge.onVoice(spoken)
        }

    private fun speechIntent() = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, java.util.Locale.getDefault().toLanguageTag())
        .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Fale o que o Digit deve fazer")

    /** Not every phone ships a speech recognizer (Google app, Samsung, ...); the mic button is hidden when none answers. */
    fun voiceAvailable(): Boolean = speechIntent().resolveActivity(packageManager) != null

    fun startVoice() {
        try {
            voiceLauncher.launch(speechIntent())
        } catch (e: Exception) {
            push("voice", buildJsonObject { put("error", "Este aparelho não tem reconhecimento de voz") })
        }
    }

    fun pickImages() = imagePicker.launch(arrayOf("image/*", "application/pdf", "text/*", "application/json"))

    /** Export: the user picks where the file goes (Downloads, Drive…); import: the user picks the file. */
    private val exportLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri == null) return@registerForActivityResult
            lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val message = runCatching {
                    val text = (application as com.harnessmobile.app.HarnessApp).session.exportConversations()
                    contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) }
                    "Conversas exportadas. As chaves de API não vão no arquivo."
                }.getOrElse { "Não consegui exportar: ${it.message}" }
                push("toast", buildJsonObject { put("message", message) })
            }
        }

    private val importLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val message = runCatching {
                    val text = contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
                    val added = (application as com.harnessmobile.app.HarnessApp).session.importConversations(text)
                    if (added == 0) "Nenhuma conversa nova nesse arquivo" else "$added conversa${if (added > 1) "s" else ""} importada${if (added > 1) "s" else ""}"
                }.getOrElse { "Não consegui importar: ${it.message}" }
                push("toast", buildJsonObject { put("message", message) })
            }
        }

    fun exportConversations() = exportLauncher.launch("digit-conversas-${java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())}.json")
    fun importConversations() = importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))

    /** "Mandar para o PC": copies of the chosen files go to the folder the computer page lists. */
    private val pcFilesPicker =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isEmpty()) return@registerForActivityResult
            lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val dir = com.harnessmobile.app.mirror.MirrorService.outbox(application as com.harnessmobile.app.HarnessApp)
                var ok = 0
                uris.forEach { uri ->
                    runCatching {
                        val name = contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                            if (c.moveToFirst()) c.getString(0) else null
                        }?.let(com.harnessmobile.app.mirror.MirrorServer::safeName) ?: "arquivo-${System.currentTimeMillis()}"
                        contentResolver.openInputStream(uri)!!.use { input -> java.io.File(dir, name).outputStream().use { input.copyTo(it) } }
                        ok++
                    }
                }
                push("toast", buildJsonObject { put("message", if (ok == 0) "Não consegui copiar os arquivos" else "$ok arquivo${if (ok > 1) "s" else ""} pronto${if (ok > 1) "s" else ""} para baixar no PC") })
                pushSettings()
            }
        }

    fun pickFilesForPc() = pcFilesPicker.launch(arrayOf("*/*"))

    /** "Escolher arquivo" in IA no celular: copies a model (hundreds of MB) into the IA-local folder. */
    private val onDevicePicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val message = runCatching {
                    val name = contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    }?.let(com.harnessmobile.app.mirror.MirrorServer::safeName) ?: throw IllegalArgumentException("arquivo sem nome")
                    if (name.substringAfterLast('.').lowercase() !in com.harnessmobile.app.llm.OnDeviceModels.EXTENSIONS)
                        throw IllegalArgumentException("Use um arquivo .task ou .litertlm")
                    push("toast", buildJsonObject { put("message", "Copiando $name… pode levar um minuto") })
                    val dest = java.io.File(com.harnessmobile.app.llm.OnDeviceModels.folder(this@MainActivity), name)
                    val tmp = java.io.File(dest.path + ".parcial")
                    contentResolver.openInputStream(uri)!!.use { input -> tmp.outputStream().use { input.copyTo(it, 1 shl 20) } }
                    tmp.renameTo(dest)
                    "$name pronto. Toque em Usar"
                }.getOrElse { "Não consegui copiar: ${it.message}" }
                push("toast", buildJsonObject { put("message", message) })
                pushSettings()
            }
        }

    fun pickOnDeviceModel() = onDevicePicker.launch(arrayOf("*/*"))

    /** Backup: settings, routines, shortcuts, skills, memory and lessons in one file, never the API keys or tokens. */
    private val backupExport =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri == null) return@registerForActivityResult
            lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val message = runCatching {
                    contentResolver.openOutputStream(uri)!!.use { it.write(com.harnessmobile.app.data.Backup.export(application as com.harnessmobile.app.HarnessApp).toByteArray()) }
                    "Backup salvo. Chaves de API e tokens não vão no arquivo."
                }.getOrElse { "Não consegui salvar o backup: ${it.message}" }
                push("toast", buildJsonObject { put("message", message) })
            }
        }

    private val backupImport =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val message = runCatching {
                    val text = contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
                    com.harnessmobile.app.data.Backup.import(application as com.harnessmobile.app.HarnessApp, text)
                }.getOrElse { "Não consegui ler o backup: ${it.message}" }
                push("toast", buildJsonObject { put("message", message) })
                pushSettings()
            }
        }

    fun exportBackup() = backupExport.launch("digit-backup-${java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())}.json")
    fun importBackup() = backupImport.launch(arrayOf("application/json", "text/plain", "*/*"))

    /** Share sheet and the quick tile: only prefill the composer, never start the agent by themselves. */
    private fun handleIncoming(intent: Intent?) {
        if (intent == null || !::bridge.isInitialized) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                val stream = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                bridge.offerPrefill(text, listOfNotNull(stream), focus = true, typeHint = intent.type)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val streams = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                bridge.offerPrefill(intent.getStringExtra(Intent.EXTRA_TEXT), streams.orEmpty().take(ImageAttachments.MAX_ATTACHMENTS), focus = true, typeHint = intent.type)
            }
            else -> when {
                intent.getBooleanExtra(EXTRA_VOICE, false) -> window.decorView.postDelayed({ startVoice() }, 500)
                intent.getBooleanExtra(EXTRA_QUICK, false) -> bridge.offerPrefill(null, emptyList(), focus = true)
                intent.getStringExtra(EXTRA_CIRCLE) != null -> {
                    val file = java.io.File(intent.getStringExtra(EXTRA_CIRCLE)!!)
                    // Only pictures Digit itself wrote to its cache are accepted here.
                    if (file.canonicalPath.startsWith(java.io.File(cacheDir, "circle").canonicalPath) && file.exists()) {
                        bridge.offerPrefill("Sobre o que circulei: ", emptyList(), focus = true)
                        bridge.addImages(listOf(Uri.fromFile(file)))
                    }
                }
                intent.getStringExtra(EXTRA_NOTICE) != null -> push("toast", buildJsonObject { put("message", intent.getStringExtra(EXTRA_NOTICE)!!.take(300)) })
            }
        }
        // Handled once: a rotation or a task switch must not refill the composer.
        intent.action = null
        intent.removeExtra(EXTRA_QUICK)
        intent.removeExtra(EXTRA_VOICE)
        intent.removeExtra(EXTRA_CIRCLE)
        intent.removeExtra(EXTRA_NOTICE)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncoming(intent)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AgentService.createChannels(this)
        val app = application as HarnessApp

        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        // Some phones ship with the system WebView disabled or mid-update; explain it instead of crashing.
        val created = try {
            WebView(this)
        } catch (e: Throwable) {
            showWebViewProblem(e)
            return
        }
        webView = created.apply {
            setBackgroundColor(Color.parseColor("#0E0C0A"))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            // The UI ships inside the APK: never serve it from the HTTP cache, or an update keeps showing the old screens.
            settings.cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
            val ui = getSharedPreferences("webview", MODE_PRIVATE)
            if (ui.getInt("uiVersion", 0) != com.harnessmobile.app.BuildConfig.VERSION_CODE) {
                clearCache(true)
                ui.edit().putInt("uiVersion", com.harnessmobile.app.BuildConfig.VERSION_CODE).apply()
            }
            overScrollMode = WebView.OVER_SCROLL_NEVER
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                    assetLoader.shouldInterceptRequest(request.url)

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (request.url.host == APP_HOST) return false
                    startActivity(Intent(Intent.ACTION_VIEW, request.url))
                    return true
                }

                override fun onPageFinished(view: WebView, url: String) {
                    pageReady = true
                    ViewCompat.requestApplyInsets(view)
                    pushInsets()
                    pushState()
                    pushSettings()
                    flushQueued()
                }
            }
        }
        bridge = DigitBridge(this) { type, payload -> push(type, payload) }
        webView.addJavascriptInterface(bridge, "DigitNative")
        setContentView(webView)

        ViewCompat.setOnApplyWindowInsetsListener(webView) { _, insets ->
            lastInsets = insets
            pushInsets()
            WindowInsetsCompat.CONSUMED
        }

        webView.loadUrl("https://$APP_HOST/assets/web/index.html")
        handleIncoming(intent)

        val session = app.session
        lifecycleScope.launch {
            merge(
                session.items, session.running, session.status, session.pendingApproval, session.conversations,
                session.currentId, session.sync, session.question, session.todos, session.plan, session.paused, session.tokens, session.lastRun, session.queue, session.memorySuggestions, session.shortcutOffer, session.outcome, com.harnessmobile.app.mirror.MirrorService.status, com.harnessmobile.app.agent.SubAgentBoard.cards,
            )
                .debounce(40)
                .collect { pushState() }
        }
        lifecycleScope.launch { app.runs.version.debounce(60).collect { pushRuns() } }
        lifecycleScope.launch { app.memory.facts.collect { pushSettings() } }
        lifecycleScope.launch { app.schedule.tasks.collect { pushSettings() } }
        lifecycleScope.launch { app.linux.state.collect { pushSettings() } }
        lifecycleScope.launch { app.updater.state.collect { pushSettings() } }
        lifecycleScope.launch { app.settings.settings.collect { pushSettings() } }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (pageReady) webView.evaluateJavascript("window.digit && window.digit.back()", null)
                else moveTaskToBack(true)
            }
        })
    }

    override fun onResume() {
        super.onResume()
        (application as HarnessApp).updater.checkIfStale()
        // Permissions may have changed in system settings.
        pushSettings()
        (application as HarnessApp).session.syncInBackground()
        // A microphone service cannot start in the background (after a reboot, say): it comes back when Digit opens.
        if ((application as HarnessApp).settings.settings.value.wakeWord && !com.harnessmobile.app.voice.WakeWordService.running &&
            com.harnessmobile.app.voice.WakeWordService.available(this)) com.harnessmobile.app.voice.WakeWordService.start(this)
    }

    private var lastInsets: WindowInsetsCompat? = null

    private fun pushInsets() {
        insetsJson()?.let { push("insets", it) }
    }

    fun insetsJson(): JsonObject? {
        val insets = lastInsets ?: ViewCompat.getRootWindowInsets(webView) ?: return null
        val density = resources.displayMetrics.density
        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
        return buildJsonObject {
            put("top", bars.top / density)
            put("bottom", maxOf(bars.bottom, ime.bottom) / density)
            put("left", bars.left / density)
            put("right", bars.right / density)
            put("keyboard", ime.bottom > 0)
        }
    }

    private fun pushState() = push("state", bridge.stateJson())
    private fun pushRuns() { if (::bridge.isInitialized) push("runs", bridge.runsJson()) }
    private fun pushSettings() {
        if (!::bridge.isInitialized) return
        val json = bridge.settingsJson()
        applySystemBars(json["theme"]?.let { (it as JsonPrimitive).content } ?: "escuro")
        push("settings", json)
    }

    fun isSystemDark() =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun applySystemBars(theme: String) {
        val light = theme == "claro" || (theme == "sistema" && !isSystemDark())
        runOnUiThread {
            webView.setBackgroundColor(Color.parseColor(if (light) "#FAF7F2" else "#0E0C0A"))
            WindowCompat.getInsetsController(window, webView).apply {
                isAppearanceLightStatusBars = light
                isAppearanceLightNavigationBars = light
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        pushSettings()
    }

    private val queuedEvents = mutableListOf<Pair<String, JsonElement>>()

    private fun push(type: String, payload: JsonElement) {
        if (!pageReady) {
            // State is re-sent when the page finishes loading; one-off events (a shared image decoded early) must wait for it.
            if (type in ONE_OFF_EVENTS) synchronized(queuedEvents) { queuedEvents += type to payload }
            return
        }
        val script = "window.digit && window.digit.receive(${JsonPrimitive(type)}, $payload)"
        runOnUiThread { webView.evaluateJavascript(script, null) }
    }

    private fun flushQueued() {
        val pending = synchronized(queuedEvents) { queuedEvents.toList().also { queuedEvents.clear() } }
        pending.forEach { (t, p) -> push(t, p) }
    }

    /** Before Android 13 there is no runtime prompt, so send the user to the app's notification settings instead. */
    fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startActivity(
                Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName),
            )
        }
    }

    private fun showWebViewProblem(error: Throwable) {
        val pad = (24 * resources.displayMetrics.density).toInt()
        val column = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(pad, pad * 3, pad, pad)
            setBackgroundColor(Color.parseColor("#0E0C0A"))
        }
        column.addView(android.widget.TextView(this).apply {
            text = "O Digit precisa do \"Android System WebView\""
            setTextColor(Color.parseColor("#F6F1EA"))
            textSize = 20f
        })
        column.addView(android.widget.TextView(this).apply {
            text = "Ele está desativado ou desatualizado neste aparelho. Ative-o em Configurações › Apps, ou atualize-o na Play Store, e abra o Digit de novo.\n\n${error.message.orEmpty().take(200)}"
            setTextColor(Color.parseColor("#B5ADA2"))
            setPadding(0, pad / 2, 0, pad)
        })
        column.addView(android.widget.Button(this).apply {
            text = "Abrir na Play Store"
            setOnClickListener {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.google.android.webview")))
            }
        })
        setContentView(column)
    }

    override fun onDestroy() {
        if (::webView.isInitialized) webView.destroy()
        super.onDestroy()
    }

    companion object {
        const val APP_HOST = "appassets.androidplatform.net"
        const val EXTRA_QUICK = "digit.quick"
        const val EXTRA_VOICE = "digit.voice"
        const val EXTRA_CIRCLE = "digit.circle"
        const val EXTRA_NOTICE = "digit.notice"
        private val ONE_OFF_EVENTS = setOf("attachment", "attachmentError", "voice", "prefillReady")
    }
}
