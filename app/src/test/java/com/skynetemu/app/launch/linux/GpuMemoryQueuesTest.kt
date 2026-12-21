package com.skynetemu.app.launch.linux

import com.winlator.cmod.linux.LinuxGpuMemory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The graphics queue count of the GPU layer: what makes the layer wanted, what it adds to the environment and which values count. */
class GpuMemoryQueuesTest {
    private val files = "/data/user/0/app/files"

    private fun facts(budget: String = "0", queues: String = "0") = GpuMemoryLayerFacts(
        megabytes = budget, layerRoot = "$files/linux-gpu-memory", script = null, variant = "bionic", bionic = true, activate = true,
        libraries = if (budget == "0" && queues == "0") emptyMap() else mapOf("bionic" to "$files/linux-shim/libVkLayer_skynet_gpu_memory_bionic.so"),
        queues = queues,
    )

    @Test fun aQueueCountAloneMakesTheLayerWantedAndWritesItsManifest() {
        assertFalse(facts().wanted)
        assertTrue(facts(queues = "3").wanted)
        assertTrue(GpuMemoryLayer.effects(facts()).isEmpty())
        assertEquals(2, GpuMemoryLayer.effects(facts(queues = "3")).size)
    }

    @Test fun theEnvironmentGetsTheCountTheDriverOptionAndTheLayer() {
        val env = linkedMapOf("A" to "1")
        GpuMemoryLayer.applyEnvironment(facts(queues = "3"), env)
        assertEquals("3", env["SKY_VK_GRAPHICS_QUEUES"])
        assertEquals("true", env["tu_emulate_second_queue"])
        assertEquals("0", env["SKY_GPU_MEMORY_MB"])
        assertEquals("$files/linux-gpu-memory/bionic", env["VK_LAYER_PATH"])
        assertEquals("VK_LAYER_SKYNET_gpu_memory", env["VK_INSTANCE_LAYERS"])
    }

    @Test fun withoutACountNothingIsAddedAndAStaleOneIsDropped() {
        val env = linkedMapOf("SKY_VK_GRAPHICS_QUEUES" to "3")
        GpuMemoryLayer.applyEnvironment(facts(), env)
        assertFalse(env.containsKey("SKY_VK_GRAPHICS_QUEUES"))
        assertFalse(env.containsKey("tu_emulate_second_queue"))
        assertFalse(env.containsKey("VK_INSTANCE_LAYERS"))
    }

    @Test fun onlyCountsFromTwoToEightAreAccepted() {
        for ((value, expected) in listOf("3" to "3", "2" to "2", "8" to "8", " 4 " to "4", "1" to "0", "0" to "0", "9" to "0", "x" to "0", "" to "0", null to "0"))
            assertEquals(value, expected, LinuxGpuMemory.normalizeQueues(value))
    }
}
