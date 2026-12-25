package com.skynetemu.app.session

import org.junit.Assert.assertEquals
import org.junit.Test

class RendererChoiceTest {
    @Test
    fun aBionicLinuxSessionUsesTheShortcutsOwnRendererDriverElseAuto() {
        assertEquals("auto", RendererChoice.bionicChoice(null))
        assertEquals("auto", RendererChoice.bionicChoice(""))
        assertEquals("auto", RendererChoice.bionicChoice("  "))
        assertEquals("auto", RendererChoice.bionicChoice("auto"))
        assertEquals("system", RendererChoice.bionicChoice("system"))
        assertEquals("turnip26.2.0", RendererChoice.bionicChoice("turnip26.2.0"))
    }
}
