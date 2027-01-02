package com.skynetemu.app.launch.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which driver a Linux game on an Adreno is given. */
class GameDriverTest {
    private fun driver(chosen: String?, renderer: String?) = NativeEnvironment.gameDriver(chosen, renderer)

    @Test fun aGameWithoutADriverOfItsOwnGetsTheScreenRenderers() {
        for (chosen in listOf(null, "", "auto", "Auto")) assertEquals("Turnip Gen8 V37 patched", driver(chosen, "Turnip Gen8 V37 patched"))
        assertTrue(NativeEnvironment.usesDriver(driver("auto", "Turnip Gen8 V37 patched")))
    }

    @Test fun aChosenDriverStays() {
        assertEquals("Turnip v26", driver("Turnip v26", "Turnip Gen8 V37 patched"))
        assertFalse(NativeEnvironment.usesDriver(driver("System", "Turnip Gen8 V37 patched")))
    }

    @Test fun withoutARendererDriverNoneIsNamed() = assertFalse(NativeEnvironment.usesDriver(driver("auto", null)))
}
