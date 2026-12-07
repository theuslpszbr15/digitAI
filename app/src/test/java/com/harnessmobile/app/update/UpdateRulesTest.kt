package com.harnessmobile.app.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateRulesTest {
    @Test
    fun `compares versions numerically`() {
        assertTrue(UpdateRules.isNewer("0.6.1", "0.6.0"))
        assertTrue(UpdateRules.isNewer("v0.10.0", "0.9.9"))
        assertTrue(UpdateRules.isNewer("1.0", "0.9.9"))
        assertFalse(UpdateRules.isNewer("0.6.0", "0.6.0"))
        assertFalse(UpdateRules.isNewer("0.5.9", "0.6.0"))
        assertFalse(UpdateRules.isNewer("sem-numero", "0.6.0"))
        assertTrue(UpdateRules.isNewer("0.6.1-beta", "0.6.0"))
    }

    private fun release(extra: String = "", assets: String = """[{"name":"digit-0.6.1.apk","size":9000000,"browser_download_url":"https://github.com/o/r/releases/download/v0.6.1/digit-0.6.1.apk","digest":"sha256:${"ab".repeat(32)}"}]""") =
        Json.parseToJsonElement("""{"tag_name":"v0.6.1","body":"Corrige coisas","draft":false,"prerelease":false$extra,"assets":$assets}""").jsonObject

    @Test
    fun `reads the apk asset and its digest`() {
        val info = UpdateRules.parseRelease(release())!!
        assertEquals("0.6.1", info.version)
        assertEquals(9_000_000L, info.sizeBytes)
        assertEquals("ab".repeat(32), info.sha256)
        assertEquals("Corrige coisas", info.notes)
    }

    @Test
    fun `ignores drafts, pre-releases and releases without an apk`() {
        assertNull(UpdateRules.parseRelease(Json.parseToJsonElement("""{"tag_name":"v1","prerelease":true,"assets":[]}""").jsonObject))
        assertNull(UpdateRules.parseRelease(release(assets = """[{"name":"notas.txt","browser_download_url":"https://github.com/x"}]""")))
    }

    @Test
    fun `a missing or malformed digest is simply absent`() {
        val info = UpdateRules.parseRelease(release(assets = """[{"name":"a.apk","size":1,"browser_download_url":"https://github.com/a.apk","digest":"md5:zz"}]"""))!!
        assertNull(info.sha256)
    }

    @Test
    fun `only github https links are trusted`() {
        assertTrue(UpdateRules.isTrustedUrl("https://github.com/o/r/releases/download/v1/a.apk"))
        assertTrue(UpdateRules.isTrustedUrl("https://objects.githubusercontent.com/x"))
        assertFalse(UpdateRules.isTrustedUrl("http://github.com/a.apk"))
        assertFalse(UpdateRules.isTrustedUrl("https://evil.example.com/github.com/a.apk"))
        assertFalse(UpdateRules.isTrustedUrl("https://github.com.evil.io/a.apk"))
    }
}
