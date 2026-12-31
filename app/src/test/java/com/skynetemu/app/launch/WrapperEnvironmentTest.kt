package com.skynetemu.app.launch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The shared wrapper mapping against a copy of the code it replaced in `WindowsEnvironmentSetup`, over every combination of the keys, so the
 * move cannot have changed a Windows session; plus the new rules (defaults for a missing key, `sw,forcesync`, no memory limit on Linux).
 */
class WrapperEnvironmentTest {
    /** The Windows code as it was before the move (the `!!` and `put` lines), over literal inputs. */
    private fun oldWindows(c: Map<String, String>, patch: String, sarek: Boolean, dri3Disabled: Boolean, qualcomm: Boolean): Map<String, String> {
        val e = LinkedHashMap<String, String>()
        if (dri3Disabled) e["MESA_VK_WSI_DEBUG"] = "sw"
        e["WRAPPER_VK_VERSION"] = c["vulkanVersion"] + "." + patch
        e["WRAPPER_EXTENSION_BLACKLIST"] = c["blacklistedExtensions"]!!
        val gpuName = c["gpuName"]!!
        if (gpuName != "Device" && !sarek) {
            e["WRAPPER_DEVICE_NAME"] = gpuName
            e["WRAPPER_DEVICE_ID"] = "id:$gpuName"
            e["WRAPPER_VENDOR_ID"] = "vendor:$gpuName"
        }
        val max = c["maxDeviceMemory"]
        if (max != null && Integer.parseInt(max) > 0) e["WRAPPER_VMEM_MAX_SIZE"] = max
        val presentMode = c["presentMode"]!!
        if (presentMode.contains("immediate")) e["WRAPPER_MAX_IMAGE_COUNT"] = "1"
        e["MESA_VK_WSI_PRESENT_MODE"] = presentMode
        e["WRAPPER_RESOURCE_TYPE"] = c["resourceType"]!!
        if (c["syncFrame"]!! == "1") e["MESA_VK_WSI_DEBUG"] = "forcesync"
        e["WRAPPER_DISABLE_PRESENT_WAIT"] = c["disablePresentWait"]!!
        val type = c["bcnEmulationType"]!!
        when (c["bcnEmulation"]) {
            "auto" -> {
                if (type == "compute" && !qualcomm) { e["ENABLE_BCN_COMPUTE"] = "1"; e["BCN_COMPUTE_AUTO"] = "1" }
                e["WRAPPER_EMULATE_BCN"] = "3"
            }
            "full" -> {
                if (type == "compute" && !qualcomm) { e["ENABLE_BCN_COMPUTE"] = "1"; e["BCN_COMPUTE_AUTO"] = "0" }
                e["WRAPPER_EMULATE_BCN"] = "2"
            }
            "none" -> e["WRAPPER_EMULATE_BCN"] = "0"
            else -> e["WRAPPER_EMULATE_BCN"] = "1"
        }
        e["WRAPPER_USE_BCN_CACHE"] = c["bcnEmulationCache"]!!
        return e
    }

    private fun facts(config: Map<String, String>, patch: String = "335", sarek: Boolean = false, limit: Boolean = true, dri3Disabled: Boolean = false, qualcomm: Boolean = false) =
        WrapperEnvironmentFacts(
            config = config, vulkanPatch = patch, spoofGpuName = !sarek, limitMemory = limit, dri3Disabled = dri3Disabled,
            qualcomm = { qualcomm }, gpuIdentity = { "id:$it" to "vendor:$it" },
        )

    @Test
    fun theWindowsLaunchGetsTheSameVariablesAsBefore() {
        var combinations = 0
        for (vk in listOf("1.1", "1.2", "1.3"))
        for (ext in listOf("", "VK_EXT_a,VK_KHR_b"))
        for (gpu in listOf("Device", "NVIDIA GeForce RTX 3060"))
        for (mem in listOf("0", "4096"))
        for (present in listOf("mailbox", "fifo", "immediate", "relaxed"))
        for (res in listOf("auto", "ahb"))
        for (sync in listOf("0", "1"))
        for (wait in listOf("0", "1"))
        for (bcn in listOf("none", "partial", "full", "auto"))
        for (type in listOf("software", "compute"))
        for (cache in listOf("0", "1"))
        for (sarek in listOf(false, true))
        for (dri3Off in listOf(false, true))
        for (qc in listOf(false, true)) {
            val config = mapOf(
                "vulkanVersion" to vk, "blacklistedExtensions" to ext, "gpuName" to gpu, "maxDeviceMemory" to mem, "presentMode" to present,
                "resourceType" to res, "syncFrame" to sync, "disablePresentWait" to wait, "bcnEmulation" to bcn, "bcnEmulationType" to type,
                "bcnEmulationCache" to cache,
            )
            combinations++
            val now = WrapperEnvironment.entries(facts(config, sarek = sarek, dri3Disabled = dri3Off, qualcomm = qc))
            if (dri3Off && sync == "1") {
                // The one deliberate change: both flags now, where the old code let the second replace the first.
                assertEquals("sw,forcesync", now["MESA_VK_WSI_DEBUG"])
                now.remove("MESA_VK_WSI_DEBUG")
                val old = oldWindows(config, "335", sarek, dri3Off, qc).toMutableMap().also { it.remove("MESA_VK_WSI_DEBUG") }
                assertEquals(config.toString(), old, now)
            } else {
                assertEquals(config.toString(), oldWindows(config, "335", sarek, dri3Off, qc), now)
            }
        }
        assertEquals(3 * 2 * 2 * 2 * 4 * 2 * 2 * 2 * 4 * 2 * 2 * 2 * 2 * 2, combinations)
    }

    @Test
    fun aMissingOrEmptyKeyHasTheWindowsDefault() {
        val bare = WrapperEnvironment.entries(facts(emptyMap(), patch = "289", limit = false))
        assertEquals("1.3.289", bare["WRAPPER_VK_VERSION"])
        assertEquals("", bare["WRAPPER_EXTENSION_BLACKLIST"])
        assertEquals("mailbox", bare["MESA_VK_WSI_PRESENT_MODE"])
        assertEquals("auto", bare["WRAPPER_RESOURCE_TYPE"])
        assertEquals("0", bare["WRAPPER_DISABLE_PRESENT_WAIT"])
        assertEquals("3", bare["WRAPPER_EMULATE_BCN"])
        assertEquals("0", bare["WRAPPER_USE_BCN_CACHE"])
        assertNull(bare["WRAPPER_DEVICE_NAME"])
        assertNull(bare["WRAPPER_MAX_IMAGE_COUNT"])
        assertNull(bare["MESA_VK_WSI_DEBUG"])
        // An empty value is "not chosen" too (a config written as `resourceType=;`).
        assertEquals(bare, WrapperEnvironment.entries(facts(mapOf("resourceType" to "", "presentMode" to "", "bcnEmulation" to ""), patch = "289", limit = false)))
    }

    @Test
    fun linuxHasItsOwnMemoryBudgetSoTheWrapperIsNotToldTheLimit() {
        val config = mapOf("maxDeviceMemory" to "8192")
        assertEquals("8192", WrapperEnvironment.entries(facts(config, limit = true))["WRAPPER_VMEM_MAX_SIZE"])
        assertFalse(WrapperEnvironment.entries(facts(config, limit = false)).containsKey("WRAPPER_VMEM_MAX_SIZE"))
    }

    @Test
    fun theGpuNameIsLookedUpOnlyWhenItIsUsed() {
        var lookups = 0
        val spy = facts(mapOf("gpuName" to "Device")).copy(gpuIdentity = { lookups++; "" to "" })
        WrapperEnvironment.entries(spy)
        assertEquals(0, lookups)
        WrapperEnvironment.entries(facts(mapOf("gpuName" to "X")).copy(gpuIdentity = { lookups++; "1" to "2" }))
        assertEquals(1, lookups)
    }

    @Test
    fun theQualcommQuestionIsAskedOnlyForTheComputePath() {
        var asked = 0
        val f = { cfg: Map<String, String> -> facts(cfg).copy(qualcomm = { asked++; false }) }
        WrapperEnvironment.entries(f(mapOf("bcnEmulation" to "none")))
        WrapperEnvironment.entries(f(mapOf("bcnEmulation" to "full", "bcnEmulationType" to "software")))
        assertEquals(0, asked)
        WrapperEnvironment.entries(f(mapOf("bcnEmulation" to "full", "bcnEmulationType" to "compute")))
        assertEquals(1, asked)
    }

    @Test
    fun theVulkanVersionRowChangesTheVersionTheWrapperReports() {
        assertEquals("1.1.289", WrapperEnvironment.entries(facts(mapOf("vulkanVersion" to "1.1"), patch = "289"))["WRAPPER_VK_VERSION"])
    }

    @Test
    fun immediateAlsoLimitsTheImageCountAsOnWindows() {
        val e = WrapperEnvironment.entries(facts(mapOf("presentMode" to "immediate")))
        assertEquals("1", e["WRAPPER_MAX_IMAGE_COUNT"])
        assertEquals("immediate", e["MESA_VK_WSI_PRESENT_MODE"])
    }

    /** A Linux game on a GPU that reads no BC textures: the wrapper converts them into ASTC, without the compute layer. An Adreno and a choice of the user's stay. */
    @Test
    fun aLinuxGameGetsCompactTexturesWhereTheyAreConverted() {
        fun env(bcn: String, qualcomm: Boolean = false, native: Boolean = false) = WrapperEnvironment.entries(WrapperEnvironmentFacts(
            mapOf("bcnEmulation" to bcn), "0", qualcomm = { qualcomm }, nativeBcn = native, compactTextures = true))
        assertEquals("4", env("auto")["WRAPPER_BCN_ASTC"])
        assertEquals("3", env("auto")["WRAPPER_EMULATE_BCN"])
        assertNull(env("auto")["ENABLE_BCN_COMPUTE"])
        for (other in listOf(env("auto", qualcomm = true), env("auto", native = true), env("full"))) assertNull(other["WRAPPER_BCN_ASTC"])
        assertEquals("1", env("full")["ENABLE_BCN_COMPUTE"])
    }
}
