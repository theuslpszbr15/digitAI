package com.harnessmobile.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.speech.RecognizerIntent
import android.util.Base64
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.ByteArrayOutputStream

@OptIn(FlowPreview::class)
class MainActivity : ComponentActivity() {
    private lateinit var webView: WebView
    private lateinit var bridge: DigitBridge
    private var pageReady = false

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { pushSettings() }

    private val imagePicker =
        registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
            if (uris.isEmpty()) return@registerForActivityResult
            lifecycleScope.launch(Dispatchers.IO) {
                val images = uris.take(4).mapNotNull { uri -> runCatching { encodeImage(uri) }.getOrNull() }
                push("images", buildJsonObject {
                    put("ok", images.isNotEmpty())
                    if (images.isEmpty()) put("message", "Não foi possível abrir a imagem.")
                    putJsonArray("images") {
                        images.forEach { data -> addJsonObject { put("base64", data); put("mimeType", "image/jpeg") } }
                    }
                })
            }
        }

    fun pickImages() = imagePicker.launch("image/*")

    /** Downscales to at most 1280 px and re-encodes as JPEG so screenshots and photos stay cheap to send. */
    private fun encodeImage(uri: Uri): String {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1280) sample *= 2
        val decoded = contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error("Imagem inválida")
        val scale = minOf(1f, 1280f / maxOf(decoded.width, decoded.height))
        val bitmap = if (scale < 1f) {
            Bitmap.createScaledBitmap(decoded, (decoded.width * scale).toInt(), (decoded.height * scale).toInt(), true)
        } else decoded
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private val dictation =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            push("dictation", buildJsonObject {
                put("ok", text != null)
                if (text != null) put("text", text)
            })
        }

    fun startDictation() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Fale com o Digit")
        try {
            dictation.launch(intent)
        } catch (e: ActivityNotFoundException) {
            push("dictation", buildJsonObject {
                put("ok", false)
                put("message", "Nenhum reconhecimento de voz disponível neste aparelho.")
            })
        }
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

        webView = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#212121"))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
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
                    push("update", bridge.updateJson())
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

        val session = app.session
        lifecycleScope.launch {
            merge(
                session.items, session.running, session.status, session.pendingApproval, session.conversations,
                session.currentId, session.sync, session.question, session.todos,
            )
                .debounce(40)
                .collect { pushState() }
        }
        lifecycleScope.launch { app.memory.facts.collect { pushSettings() } }
        lifecycleScope.launch { app.settings.settings.collect { pushSettings() } }
        lifecycleScope.launch { app.updater.state.collect { push("update", bridge.updateJson()) } }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (pageReady) webView.evaluateJavascript("window.digit && window.digit.back()", null)
                else moveTaskToBack(true)
            }
        })
    }

    override fun onResume() {
        super.onResume()
        // Permissions may have changed in system settings.
        pushSettings()
        (application as HarnessApp).session.syncInBackground()
        (application as HarnessApp).updater.checkInBackground()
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
    private fun pushSettings() {
        if (!::bridge.isInitialized) return
        val json = bridge.settingsJson()
        applySystemBars(json["theme"]?.let { (it as JsonPrimitive).content } ?: "escuro")
        push("settings", json)
    }

    fun isSystemDark() =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun applySystemBars(theme: String) {
        val light = theme in LIGHT_THEMES || (theme == "sistema" && !isSystemDark())
        val background = THEME_BACKGROUNDS[theme] ?: if (light) "#ffffff" else "#212121"
        runOnUiThread {
            webView.setBackgroundColor(Color.parseColor(background))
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

    private fun push(type: String, payload: JsonElement) {
        if (!pageReady) return
        val script = "window.digit && window.digit.receive(${JsonPrimitive(type)}, $payload)"
        runOnUiThread { webView.evaluateJavascript(script, null) }
    }

    fun requestNotificationPermission() = notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)

    override fun onStart() {
        super.onStart()
        foreground.value = true
    }

    override fun onStop() {
        foreground.value = false
        super.onStop()
    }

    override fun onDestroy() {
        bridge.shutdown()
        webView.destroy()
        super.onDestroy()
    }

    companion object {
        const val APP_HOST = "appassets.androidplatform.net"

        /** True while the chat is on screen; the floating island only shows outside the app. */
        val foreground = MutableStateFlow(false)

        /** Theme keys the web UI understands; the colour themes come from the Dynamic Island. */
        val THEME_BACKGROUNDS = mapOf(
            "escuro" to "#212121", "claro" to "#ffffff",
            "obsidiana" to "#000000", "grafite" to "#1C1C1E", "ardosia" to "#1E2533", "oceano" to "#0A1F36",
            "floresta" to "#0F261C", "cafe" to "#2B1D15", "ameixa" to "#2A1633", "cereja" to "#330F18",
            "porcelana" to "#F2F2F7",
        )
        val LIGHT_THEMES = setOf("claro", "porcelana")
        val THEMES = THEME_BACKGROUNDS.keys + "sistema"
    }
}
