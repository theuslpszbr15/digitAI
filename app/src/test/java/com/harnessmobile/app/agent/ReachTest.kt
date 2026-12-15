package com.harnessmobile.app.agent

import com.harnessmobile.app.data.AppSettings
import com.harnessmobile.app.data.DEFAULT_BUBBLE_COLOR
import com.harnessmobile.app.device.BubbleStyle
import com.harnessmobile.app.device.ReadAloudRules
import com.harnessmobile.app.device.TranslateRules
import com.harnessmobile.app.mirror.RemoteRelay
import com.harnessmobile.app.pc.PcLink
import com.harnessmobile.app.routines.Routine
import com.harnessmobile.app.routines.RoutineTrigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ReachTest {
    @Test
    fun `each half of the cloud blob syncs on its own`() {
        assertEquals(CloudPlan.Plan(pullSettings = true, pullLibrary = false, push = true), CloudPlan.decide(1, 5, 9, 3))
        assertEquals(CloudPlan.Plan(pullSettings = false, pullLibrary = true, push = false), CloudPlan.decide(5, 5, 3, 9))
        assertEquals(CloudPlan.Plan(pullSettings = false, pullLibrary = false, push = false), CloudPlan.decide(5, 5, 9, 9))
    }

    @Test
    fun `routines arriving from another phone keep this phone's on and off, new ones start paused`() {
        val here = AppSettings(routines = listOf(Routine("a", "Fone", RoutineTrigger("headset"), emptyList(), enabled = true)))
        val other = here.copy(routines = listOf(
            Routine("a", "Fone renomeado", RoutineTrigger("headset"), emptyList(), enabled = false),
            Routine("b", "Nova", RoutineTrigger("charging"), emptyList(), enabled = true),
        ))
        val merged = here.withSynced(other.synced)
        assertEquals("Fone renomeado", merged.routines[0].name)
        assertTrue(merged.routines[0].enabled)
        assertFalse(merged.routines[1].enabled)
        // An old cloud copy without routines leaves the local ones alone.
        assertEquals(here.routines, here.withSynced(other.synced.copy(routines = null)).routines)
    }

    @Test
    fun `the old saved bubble default migrates once without changing custom settings`() {
        val old = AppSettings(bubbleColor = "#3FB950", bubbleSize = "P", settingsUpdatedAt = 42)
        val migrated = old.migrateBubbleColor()
        assertEquals(old.copy(bubbleColor = DEFAULT_BUBBLE_COLOR), migrated)
        assertSame(migrated, migrated.migrateBubbleColor())
        val custom = old.copy(bubbleColor = "#F472B6")
        assertSame(custom, custom.migrateBubbleColor())
    }

    @Test
    fun `bubble shows the chosen extras in a second line`() {
        assertEquals("48 mil tokens · 16% · passo 7 de 30 · Alight Motion", BubbleStyle.extras(listOf("tokens", "passo", "app"), 48_000, 300_000, 7, 30, "Alight Motion"))
        assertNull(BubbleStyle.extras(listOf("acao"), 48_000, 300_000, 7, 30, "Alight Motion"))
        assertEquals(72, BubbleStyle.sizeDp("g"))
        assertEquals(60, BubbleStyle.sizeDp("?"))
        assertEquals("1,5 mi tokens", BubbleStyle.formatTokens(1_500_000))
    }

    @Test
    fun `translation lines come back to the right place, gaps keep the original`() {
        assertEquals("1|Settings\n2|Sign in", TranslateRules.prompt(listOf("Settings", "Sign\nin")))
        val parsed = TranslateRules.parse("Aqui está:\n2|Entrar\n1| Configurações \n7|fora", 3)
        assertEquals(listOf("Configurações", "Entrar", null), parsed)
    }

    @Test
    fun `reading splits long text into sentences the voice accepts`() {
        val parts = ReadAloudRules.chunks(listOf("Título", "Primeira frase.", "Primeira frase.", "x".repeat(900)), max = 400)
        assertEquals("Título. Primeira frase.", parts[0])
        assertTrue(parts.all { it.length <= 400 })
        assertTrue(ReadAloudRules.chunks(listOf("  ", "")).isEmpty())
    }

    @Test
    fun `pc addresses are local network only and fill in the port`() {
        assertEquals("http://192.168.0.10:8766", PcLink.normalize("192.168.0.10"))
        assertEquals("http://10.0.0.5:9000", PcLink.normalize(" http://10.0.0.5:9000/ "))
        assertNull(PcLink.normalize("8.8.8.8"))
        assertNull(PcLink.normalize("192.168.0.300"))
        assertNull(PcLink.normalize("meu-pc"))
        assertEquals(0.5 to 1.0, PcLink.fraction(640, 900, 1281, 721).let { (x, y) -> Math.round(x * 100) / 100.0 to y })
    }

    @Test
    fun `the relay only runs over https`() {
        assertEquals("wss://digit-sync.x.workers.dev/v1/relay/phone", RemoteRelay.relayUrl("https://digit-sync.x.workers.dev/"))
        assertNull(RemoteRelay.relayUrl("http://192.168.0.2:8787"))
        assertEquals("https://a.dev/pc", RemoteRelay.pageUrl("https://a.dev/"))
    }
}
