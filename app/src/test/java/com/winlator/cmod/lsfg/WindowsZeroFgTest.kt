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

    @Test
    fun aNativeArm64ProgramHasOnlyZerofg() {
        assertEquals("zerofg", LsfgSettings.resolveEngine(nativeArm64 = true, session = null, stored = null))
        assertEquals("zerofg", LsfgSettings.resolveEngine(nativeArm64 = true, session = "lsfg", stored = "lsfg"))
    }

    @Test
    fun otherContainersFollowTheSessionThenTheStoredEngineAndDefaultToLsfg() {
        assertEquals("lsfg", LsfgSettings.resolveEngine(nativeArm64 = false, session = null, stored = null))
        assertEquals("lsfg", LsfgSettings.resolveEngine(nativeArm64 = false, session = null, stored = "nonsense"))
        assertEquals("zerofg", LsfgSettings.resolveEngine(nativeArm64 = false, session = null, stored = "zerofg"))
        assertEquals("zerofg", LsfgSettings.resolveEngine(nativeArm64 = false, session = "zerofg", stored = "lsfg"))
        assertEquals("lsfg", LsfgSettings.resolveEngine(nativeArm64 = false, session = "lsfg", stored = "zerofg"))
    }
}
