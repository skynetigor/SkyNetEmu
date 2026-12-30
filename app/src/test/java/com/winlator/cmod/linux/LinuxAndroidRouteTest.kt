package com.winlator.cmod.linux

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class LinuxAndroidRouteTest {
    private val preset = mapOf(
        "linuxNoProot" to "1", "linuxBionic" to "1", "linuxDirectFex" to "1", "linuxEmulator" to "fex", "linuxEmulatorId" to "fex-2610", "linuxFexPreset" to "PERFORMANCE",
        "linuxTuSysmem" to "1", "envVars" to "FEX_TSOENABLED=1 FEX_X87REDUCEDPRECISION=0", "screenSize" to "1280x720",
    )

    private fun moved(vararg extras: Pair<String, String>, preset: Map<String, String> = this.preset) =
        LinuxAndroidRoute.withPreset({ mapOf(*extras)[it].orEmpty() }, "game-linux-fex-bionic", preset)

    @Test
    fun theRouteChangesAndThePersonsOwnSettingsStay() {
        val changes = moved("linuxEmulator" to "fex", "linuxFexPreset" to "COMPATIBILITY", "screenSize" to "native", "envVars" to "FEX_TSOENABLED=0 MINE=1")
        assertEquals(listOf("1", "1", "1", "1"), listOf("linuxNoProot", "linuxBionic", "linuxDirectFex", "linuxTuSysmem").map { changes[it] })
        assertFalse("linuxFexPreset" in changes)
        assertFalse("screenSize" in changes)
        assertEquals(setOf("FEX_TSOENABLED=0", "FEX_X87REDUCEDPRECISION=0", "MINE=1"), changes["envVars"]!!.split(" ").toSet())
        assertEquals("game-linux-fex-bionic", changes["containerConfig"])
    }

    @Test
    fun anotherEmulatorIsReplacedByThePresetsWithItsSettings() {
        val changes = moved("linuxEmulator" to "box64", "linuxEmulatorId" to "box64-0.4.4-r4")
        assertEquals(listOf("fex", "fex-2610", "PERFORMANCE"), listOf("linuxEmulator", "linuxEmulatorId", "linuxFexPreset").map { changes[it] })
    }

    @Test
    fun aGameWhosePresetIsNotForThisRouteIsLeftAlone() = assertTrue(moved("linuxEmulator" to "fex", preset = preset + ("linuxBionic" to "0")).isEmpty())

    @Test
    fun aGameWithoutAPresetGetsFexAndKeepsItsOwnFexSettings() {
        fun moved(vararg extras: Pair<String, String>) = LinuxAndroidRoute.withoutPreset({ mapOf(*extras)[it].orEmpty() }, "fex-2610", "rootfs-1")
        val fresh = moved("linuxEmulator" to "box64", "linuxEmulatorId" to "box64-0.4.4-r3")
        assertEquals(listOf("1", "1", "1", "fex", "fex-2610", "rootfs-1", "FEX_TSOENABLED=1"),
            listOf("linuxNoProot", "linuxBionic", "linuxDirectFex", "linuxEmulator", "linuxEmulatorId", "linuxRootfsId", "envVars").map { fresh[it] })
        val own = moved("linuxEmulator" to "fex", "linuxEmulatorId" to "fex-2611", "linuxRootfsId" to "mine", "envVars" to "FEX_TSOENABLED=0")
        assertFalse("linuxEmulatorId" in own || "linuxRootfsId" in own)
        assertEquals("FEX_TSOENABLED=0", own["envVars"])
    }

    /** Only the 32-bit Tomb Raider cannot run this way yet. */
    @Test
    fun everyLinuxPresetOfTheRegistryIsForThisRoute() {
        val folder = listOf(File("src/main/assets/registry/containers"), File("app/src/main/assets/registry/containers")).first { it.isDirectory }
        val old = folder.listFiles { f -> f.name.endsWith(".wcfg") }!!.map { it.name to JSONObject(it.readText()).getJSONObject("container") }
            .filter { it.second.optString("type") == "linux" }
            .filterNot { (_, c) -> c.getJSONObject("extraData").let { LinuxAndroidRoute.usesAndroid(it.optString("linuxNoProot"), it.optString("linuxBionic")) } }
        assertEquals(listOf("tomb-raider-2013-linux-fex-performance.wcfg"), old.map { it.first })
    }
}
