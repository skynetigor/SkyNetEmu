package com.winlator.cmod.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class RenderingModeTest {
    @Test
    fun theModeIsReadFromTheTurnipVariables() {
        assertEquals("None", renderingModeOf(""))
        assertEquals("None", renderingModeOf("FEX_TSOENABLED=1"))
        assertEquals("Sysmem", renderingModeOf("TU_DEBUG=sysmem"))
        assertEquals("Gmem", renderingModeOf("A=b TU_DEBUG=noconform,gmem"))
        assertEquals("Autotuner Profiled", renderingModeOf("TU_AUTOTUNE_ALGO=profiled TU_DEBUG=sysmem"))
    }

    @Test
    fun aModeIsWrittenAndTheOtherFlagsStay() {
        assertEquals("A=b TU_DEBUG=sysmem", withRenderingMode("A=b", "Sysmem"))
        assertEquals("TU_DEBUG=noconform,gmem", withRenderingMode("TU_DEBUG=noconform,sysmem", "Gmem"))
        assertEquals("TU_DEBUG=noconform", withRenderingMode("TU_DEBUG=noconform,sysmem", "None"))
        assertEquals("A=b", withRenderingMode("A=b TU_DEBUG=sysmem", "None"))
        assertEquals("TU_AUTOTUNE_ALGO=profiled", withRenderingMode("TU_DEBUG=gmem", "Autotuner Profiled"))
        assertEquals("None", renderingModeOf(withRenderingMode("TU_AUTOTUNE_ALGO=profiled", "None")))
        for (mode in RENDERING_MODES) assertEquals(mode, renderingModeOf(withRenderingMode("X=1 TU_DEBUG=noconform", mode)))
    }
}
