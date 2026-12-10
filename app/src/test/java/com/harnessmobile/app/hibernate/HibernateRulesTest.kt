package com.harnessmobile.app.hibernate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HibernateRulesTest {
    private fun app(pkg: String, service: Long = 60_000, system: Boolean = false, launcher: Boolean = false) =
        AppActivity(pkg, pkg, service, 1, 0, 0, system, launcher)
    private val bank: (String) -> Boolean = { it == "com.nu.production" }

    @Test
    fun `never hibernates whatsapp, banks, alarms, launcher, system apps or Digit`() {
        listOf(
            app("com.whatsapp"), app("com.nu.production"), app("com.google.android.deskclock"), app("com.x.alarmclock"),
            app("com.launcher", launcher = true), app("com.android.phone", system = true), app("ai.digit.agent"),
        ).forEach { assertNotNull(it.pkg, HibernateRules.neverReason(it, "ai.digit.agent", bank)) }
        assertNull(HibernateRules.neverReason(app("com.instagram.android"), "ai.digit.agent", bank))
    }

    @Test
    fun `ranks by background service time and skips idle apps`() {
        val ranked = HibernateRules.rank(listOf(app("a", 1_000), app("b", 90_000), app("idle", 0).copy(serviceStarts = 0)))
        assertEquals(listOf("b", "a"), ranked.map { it.pkg })
    }

    @Test
    fun `the preview says what stops and when it comes back`() {
        assertTrue(HibernateRules.preview(HibernateRule("p", "Instagram")).contains("até você abrir"))
        assertTrue(HibernateRules.preview(HibernateRule("p", "Instagram", allowSync = true)).contains("notificações continuam"))
        assertTrue(HibernateRules.adbCommand("com.x", false).contains("RUN_ANY_IN_BACKGROUND ignore"))
    }
}
