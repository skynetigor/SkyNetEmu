package com.winlator.cmod.lsfg

import com.skynetemu.app.features.FrameGenerationFeature
import com.skynetemu.app.launch.linux.LsfgHostFacts
import com.skynetemu.app.launch.linux.LsfgHostRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The "off" frame generation engine: a shortcut's alone, and nothing of frame generation is armed with it. */
class FrameGenerationOffEngineTest {
    @Test
    fun aContainerAndTheSidebarNeverGetOff() {
        // A container (or an old caller) that stores "off" falls back to the default engine.
        assertEquals(FrameGenerationFeature.ENGINE_LSFG, LsfgSettings.normalizeEngine(FrameGenerationFeature.ENGINE_OFF))
        assertEquals(FrameGenerationFeature.ENGINE_LSFG, LsfgSettings.normalizeEngine(null))
        assertEquals(FrameGenerationFeature.ENGINE_ZEROFG, LsfgSettings.normalizeEngine(FrameGenerationFeature.ENGINE_ZEROFG))
    }

    @Test
    fun aShortcutSessionKeepsOff() {
        assertEquals(FrameGenerationFeature.ENGINE_OFF, LsfgSettings.normalizeSessionEngine(FrameGenerationFeature.ENGINE_OFF))
        assertEquals(FrameGenerationFeature.ENGINE_ZEROFG, LsfgSettings.normalizeSessionEngine(FrameGenerationFeature.ENGINE_ZEROFG))
        assertEquals(FrameGenerationFeature.ENGINE_LSFG, LsfgSettings.normalizeSessionEngine("garbage"))
    }

    @Test
    fun theHostPlanForOffArmsNothingAndWritesNoConfig() {
        val facts = LsfgHostFacts(false, false, 0, "", 0f, false, 0, "", "game", "/data/conf.toml", FrameGenerationFeature.ENGINE_OFF)
        val plan = LsfgHostRenderer.plan(facts)
        assertFalse(plan.armed)
        assertEquals("", plan.configToml)
        assertEquals(0, plan.multiplier)
        assertEquals("off", plan.engine)
        assertTrue(plan.logLine!!.contains("off"))
    }

    @Test
    fun offIsNotLeftToTheEngineChoicesOfLsfgOrZerofg() {
        // The plan of the other engines is unchanged by the new value.
        val zero = LsfgHostRenderer.plan(LsfgHostFacts(true, true, 2, "", 0f, false, 0, "mailbox", "game", "/c", "zerofg"))
        assertTrue(zero.armed)
        assertEquals("zerofg", zero.engine)
    }
}
