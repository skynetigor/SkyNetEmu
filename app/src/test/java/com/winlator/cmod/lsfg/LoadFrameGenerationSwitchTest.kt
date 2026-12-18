package com.winlator.cmod.lsfg

import com.skynetemu.app.launch.linux.LsfgHostFacts
import com.skynetemu.app.launch.linux.LsfgHostRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Load frame generation" off leaves frame generation out of the pipeline for every engine; the engine only says which one runs when it is on. */
class LoadFrameGenerationSwitchTest {
    private fun facts(engine: String, armed: Boolean, layerEnabled: Boolean, multiplier: Int) =
        LsfgHostFacts(armed, layerEnabled, multiplier, if (armed && engine == "lsfg") "/Lossless.dll" else "", 0.8f, true, 0, "mailbox", "game", "/c/conf.toml", engine)

    @Test
    fun switchedOffPlansNothingForLsfg() {
        val plan = LsfgHostRenderer.plan(facts("lsfg", armed = false, layerEnabled = false, multiplier = 0))
        assertFalse(plan.armed)
        assertEquals("", plan.configToml)
        assertEquals(0, plan.multiplier)
        assertTrue(plan.logLine!!.contains("switched off"))
    }

    @Test
    fun switchedOffPlansNothingForZerofgToo() {
        val plan = LsfgHostRenderer.plan(facts("zerofg", armed = false, layerEnabled = false, multiplier = 0))
        assertFalse(plan.armed)
        assertEquals("", plan.configToml)
        assertEquals(0, plan.multiplier)
        assertEquals("zerofg", plan.engine)
        assertTrue(plan.logLine!!.contains("switched off"))
    }

    @Test
    fun switchedOnZerofgArmsWithItsMultiplierAndNoConfigFile() {
        val plan = LsfgHostRenderer.plan(facts("zerofg", armed = true, layerEnabled = true, multiplier = 3))
        assertTrue(plan.armed)
        assertEquals(3, plan.multiplier)
        assertEquals("", plan.configToml)
    }
}
