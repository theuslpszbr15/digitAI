package com.harnessmobile.app.compat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OemGuidesTest {
    @Test
    fun `picks a guide from manufacturer or brand`() {
        assertTrue(OemGuides.forDevice("Xiaomi", "POCO").family.startsWith("Xiaomi"))
        assertTrue(OemGuides.forDevice("samsung", "samsung").family.startsWith("Samsung"))
        assertTrue(OemGuides.forDevice("OPPO", "realme").family.startsWith("OPPO"))
        assertTrue(OemGuides.forDevice("HUAWEI", "HONOR").family.startsWith("Huawei"))
        assertTrue(OemGuides.forDevice("motorola", "motorola").family.startsWith("Motorola"))
    }

    @Test
    fun `unknown vendors get the generic Android steps`() {
        val guide = OemGuides.forDevice("Acme", "Acme")
        assertEquals("Android", guide.family)
        assertTrue(guide.steps.isNotEmpty())
    }
}
