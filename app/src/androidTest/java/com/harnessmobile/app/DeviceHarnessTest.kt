package com.harnessmobile.app

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.harnessmobile.app.agent.RunFrames
import com.harnessmobile.app.agent.TraceStore
import com.harnessmobile.app.device.HarnessAccessibilityService
import com.harnessmobile.app.device.HeadlessBrowser
import com.harnessmobile.app.tools.browserTools
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Runs on the phone itself, no internet needed: `gradlew connectedDebugAndroidTest`.
 * Covers what JVM tests cannot: the real WebView behind the agent's browser, Android bitmaps for the run GIF,
 * and (when Digit's Accessibility is on) reading the real screen.
 */
@RunWith(AndroidJUnit4::class)
class DeviceHarnessTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun args(vararg pairs: Pair<String, Any>) =
        JsonObject(pairs.associate { (k, v) -> k to if (v is Number) JsonPrimitive(v) else if (v is Boolean) JsonPrimitive(v) else JsonPrimitive(v.toString()) })

    private val form = """
        <html><head><title>Cadastro</title></head><body>
        <h1>Cadastro</h1>
        <label for="n">Nome</label><input id="n" placeholder="Seu nome">
        <label><input type="checkbox" id="ok"> Aceito os termos</label>
        <button onclick="document.title='enviado:'+document.getElementById('n').value+':'+document.getElementById('ok').checked;document.getElementById('r').innerText='Pedido criado'">Enviar</button>
        <p id="r"></p>
        </body></html>
    """.trimIndent()

    @Test
    fun playwrightStyleLocatorsFillClickAndExpect() = runBlocking {
        val browser = HeadlessBrowser(context)
        val tools = browserTools(browser).associateBy { it.name }
        val url = "data:text/html;base64," + android.util.Base64.encodeToString(form.toByteArray(), android.util.Base64.NO_WRAP)
        // The tool only opens http(s); the test page is local so it runs without internet.
        val opened = browser.open(url)
        assertTrue(opened, opened.contains("Cadastro"))

        tools["browser_fill"]!!.execute(args("by" to "label", "value" to "Nome", "text" to "Ana"))
        tools["browser_click_by"]!!.execute(args("by" to "text", "value" to "Aceito os termos"))
        tools["browser_click_by"]!!.execute(args("by" to "role", "value" to "button", "name" to "Enviar"))

        val wait = tools["browser_wait"]!!.execute(args("by" to "text", "value" to "Pedido criado", "timeout" to 5)).text
        assertTrue(wait, wait.startsWith("Encontrado"))
        val title = tools["browser_expect"]!!.execute(args("what" to "title", "value" to "enviado:Ana:true")).text
        assertTrue(title, title.startsWith("PASSOU"))
        val miss = tools["browser_expect"]!!.execute(args("what" to "text", "value" to "não existe", "timeout" to 1)).text
        assertTrue(miss, miss.startsWith("FALHOU"))
        assertTrue((browser.snapshot() ?: "").startsWith("data:image/jpeg;base64,"))
        browser.close()
    }

    @Test
    fun runFramesBecomeAGif() {
        val store = TraceStore(File(context.cacheDir, "runs-test").apply { deleteRecursively(); mkdirs() })
        listOf(Color.RED, Color.GREEN, Color.BLUE).forEach { color ->
            val bmp = Bitmap.createBitmap(720, 1280, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
            RunFrames.save(store, "run-1", ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray())
        }
        assertEquals(3, RunFrames.count(store, "run-1"))
        val gif = RunFrames.gif(store, "run-1")!!
        assertEquals("GIF89a", String(gif, 0, 6))
        assertTrue(gif.size > 1_000)
    }

    @Test
    fun accessibilityReadsTheRealScreen() = runBlocking {
        val service = HarnessAccessibilityService.instance
        assumeTrue("Ligue a Acessibilidade do Digit para este teste", service != null)
        val screen = service!!.readScreen()
        assertTrue(screen, screen.isNotBlank())
        assertTrue(service.foregroundPackage().orEmpty().isNotBlank())
    }
}
