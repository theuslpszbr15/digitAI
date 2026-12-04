package com.harnessmobile.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.harnessmobile.app.device.HeadlessBrowser
import com.harnessmobile.app.tools.browserTools
import com.harnessmobile.app.tools.webTools
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Runs on a real device (needs internet): `gradlew connectedDebugAndroidTest`. */
@RunWith(AndroidJUnit4::class)
class DeviceToolsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun args(vararg pairs: Pair<String, Any>) =
        JsonObject(pairs.associate { (k, v) -> k to if (v is Number) JsonPrimitive(v) else JsonPrimitive(v.toString()) })

    @Test
    fun headlessBrowserOpensClicksAndCaptures() = runBlocking {
        val browser = HeadlessBrowser(context)
        val tools = browserTools(browser).associateBy { it.name }

        val page = tools["browser_open"]!!.execute(args("url" to "https://example.com")).text
        assertTrue(page, page.contains("Example Domain"))
        val link = Regex("\\[(\\d+)] a ").find(page)
        assertNotNull(page, link)

        val after = tools["browser_click"]!!.execute(args("index" to link!!.groupValues[1].toInt())).text
        assertTrue(after, after.contains("iana.org"))

        val title = tools["browser_eval"]!!.execute(args("script" to "document.title")).text
        assertTrue(title, title.isNotBlank())

        val shot = tools["browser_screenshot"]!!.execute(JsonObject(emptyMap()))
        assertTrue((shot.image?.base64?.length ?: 0) > 1000)
        browser.close()
    }

    @Test
    fun webSearchAndFetch() = runBlocking {
        val tools = webTools().associateBy { it.name }
        val results = tools["web_search"]!!.execute(args("query" to "Android accessibility service")).text
        assertTrue(results, results.contains("https://"))

        val page = tools["fetch_url"]!!.execute(args("url" to "https://example.com")).text
        assertTrue(page, page.startsWith("# Example Domain"))
    }
}
