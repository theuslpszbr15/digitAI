package com.harnessmobile.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {
    private val digest = "sha256:" + "a".repeat(64)

    private fun release(tag: String, apk: Boolean = true, sum: String? = digest, draft: Boolean = false) = """
        {"tag_name":"$tag","draft":$draft,"body":"notas $tag","assets":[
          ${if (apk) """{"name":"Digit.apk","size":10,"browser_download_url":"https://github.com/x/$tag.apk"${sum?.let { ",\"digest\":\"$it\"" } ?: ""}}""" else """{"name":"notes.txt"}"""}
        ]}
    """.trimIndent()

    @Test
    fun `versions compare numerically and ignore tag suffixes`() {
        assertTrue(AppReleases.isNewer("v0.10.0", "0.9.9"))
        assertTrue(AppReleases.isNewer("v0.4.0-teste", "0.3.0"))
        assertFalse(AppReleases.isNewer("v0.3.0-teste", "0.3.0"))
        assertFalse(AppReleases.isNewer("v0.2.0", "0.3.0"))
    }

    @Test
    fun `picks the newest release with a verified APK, skipping drafts and unchecked files`() {
        val body = "[${release("v0.5.0", draft = true)},${release("v0.6.0", sum = null)},${release("v0.7.0", apk = false)}," +
            "${release("v0.3.0-teste")},${release("v0.4.0")}]"
        val newest = AppReleases.newest(body)!!
        assertEquals("v0.4.0", newest.tag)
        assertEquals("a".repeat(64), newest.sha256)
    }

    @Test
    fun `no usable release yields null`() {
        assertNull(AppReleases.newest("[${release("v1.0.0", sum = null)}]"))
        assertNull(AppReleases.newest("not json"))
    }
}
