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
            setBackgroundColor(Color.parseColor("#161616"))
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
        val light = theme == "claro" || (theme == "sistema" && !isSystemDark())
        runOnUiThread {
            webView.setBackgroundColor(Color.parseColor(if (light) "#fafaf9" else "#161616"))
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
            setBackgroundColor(Color.parseColor("#161616"))
        }
        column.addView(android.widget.TextView(this).apply {
            text = "O Digit precisa do \"Android System WebView\""
            setTextColor(Color.WHITE)
            textSize = 20f
        })
        column.addView(android.widget.TextView(this).apply {
            text = "Ele está desativado ou desatualizado neste aparelho. Ative-o em Configurações › Apps, ou atualize-o na Play Store, e abra o Digit de novo.\n\n${error.message.orEmpty().take(200)}"
            setTextColor(Color.parseColor("#A3A3A3"))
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
        webView.destroy()
        super.onDestroy()
    }

    companion object {
        const val APP_HOST = "appassets.androidplatform.net"
    }
}
