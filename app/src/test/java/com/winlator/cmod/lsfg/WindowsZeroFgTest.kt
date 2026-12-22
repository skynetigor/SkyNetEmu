package com.winlator.cmod.lsfg

import com.skynetemu.app.launch.linux.LsfgHostFacts
import com.skynetemu.app.launch.linux.LsfgHostRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ZeroFG runs in the app's Vulkan renderer, so a Windows session can use it; only the GLES output (DisplayX, "native" EGL) cannot. */
class WindowsZeroFgTest {
    @Test
    fun zerofgOnTheVulkanRendererRunsInTheRenderer() {
        assertTrue(LsfgSettings.runsInRenderer("zerofg", glesOutput = false))
    }

    @Test
    fun zerofgOnTheGlesOutputIsNotArmed() {
        assertFalse(LsfgSettings.runsInRenderer("zerofg", glesOutput = true))
    }

    @Test
    fun lsfgKeepsTheGuestLayerOnWindows() {
        assertFalse(LsfgSettings.runsInRenderer("lsfg", glesOutput = false))
        assertFalse(LsfgSettings.runsInRenderer("lsfg", glesOutput = true))
    }

    @Test
    fun theRendererPlanOfAWindowsZerofgGameIsTheLinuxOne() {
        // The plan is platform-free: no Lossless.dll, no conf.toml, the multiplier and the engine for the compositor.
        val plan = LsfgHostRenderer.plan(LsfgHostFacts(true, true, 2, "", 0f, false, 0, "mailbox", "game", "/c/conf.toml", "zerofg"))
        assertTrue(plan.armed)
        assertEquals(2, plan.multiplier)
        assertEquals("", plan.configToml)
        assertEquals("zerofg", plan.engine)
    }
}
