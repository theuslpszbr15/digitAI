package com.harnessmobile.app.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentsHeuristicsTest {
    @Test
    fun `recognises the clear all control of several vendors and languages`() {
        val samples = listOf(
            "Limpar todos os Recentes", // Xiaomi, pt
            "Limpar tudo", // Pixel, pt
            "Fechar tudo", // Samsung, pt
            "Clear all", // AOSP
            "Close all",
            "Alle schließen", // Samsung, de
            "Tout effacer",
            "Cerrar todo",
            "Chiudi tutto",
            "Очистить все",
            "すべて閉じる",
            "全部清除",
            "모두 닫기",
            "Tümünü temizle",
        )
        samples.forEach { assertTrue(it, RecentsHeuristics.isClearAll(it, "", "")) }
        samples.forEach { assertTrue(it, RecentsHeuristics.isClearAll("", it, "")) }
    }

    @Test
    fun `recognises the clear all control by resource id when the label is unknown`() {
        assertTrue(RecentsHeuristics.isClearAll("", "", "com.miui.home:id/clearAnimView"))
        assertTrue(RecentsHeuristics.isClearAll("", "", "com.android.launcher3:id/clear_all"))
        assertTrue(RecentsHeuristics.isClearAll("", "", "com.sec.android.app.launcher:id/clear_all_button"))
    }

    @Test
    fun `does not mistake ordinary controls for clear all`() {
        assertFalse(RecentsHeuristics.isClearAll("Chrome", "Chrome,Desbloqueado", "com.miui.home:id/title"))
        assertFalse(RecentsHeuristics.isClearAll("Limpar cache", "", ""))
        assertFalse(RecentsHeuristics.isClearAll("Close", "", ""))
    }

    @Test
    fun `card description must start with the whole app label`() {
        assertTrue(RecentsHeuristics.cardMatches("Chrome,Desbloqueado", "Chrome"))
        assertTrue(RecentsHeuristics.cardMatches("Chrome", "chrome"))
        assertTrue(RecentsHeuristics.cardMatches("WhatsApp. Toque duas vezes para abrir", "WhatsApp"))
        assertFalse(RecentsHeuristics.cardMatches("Chrome Beta", "Chrome"))
        assertFalse(RecentsHeuristics.cardMatches("Calculadora", "Calc"))
        assertFalse(RecentsHeuristics.cardMatches("", "Chrome"))
    }

    @Test
    fun `finds installed apps among the strings on screen`() {
        val installed = listOf("Chrome", "WhatsApp", "Calculadora", "Digit")
        val onScreen = listOf("Chrome,Desbloqueado", "12:30", "Calculadora", "Limpar todos os Recentes", "Bateria 80%", "Chrome")
        assertEquals(listOf("Chrome", "Calculadora"), RecentsHeuristics.appsOnScreen(onScreen, installed))
    }
}
