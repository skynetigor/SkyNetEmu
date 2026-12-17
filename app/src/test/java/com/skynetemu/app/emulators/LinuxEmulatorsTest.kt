package com.skynetemu.app.emulators

import com.skynetemu.app.routing.ProgramRoutes
import com.skynetemu.core.api.EmulatorKind
import com.skynetemu.core.api.PluginKind
import com.skynetemu.core.api.routing.EmulatorId
import com.winlator.cmod.linux.LinuxEmulator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LinuxEmulatorsTest {
    private val path = ProgramRoutes.LINUX

    @Test
    fun linuxOffersFexBox64AndCross86InTheEditorOrder() {
        assertEquals(listOf("fex", "box64", "cross86"), AppEmulators.registry.emulators(path).map { it.emulatorId.value })
    }

    @Test
    fun idsMatchTheValuesContainersPersist() {
        assertEquals(LinuxEmulator.BOX64, Box64Emulator.emulatorId.value)
        assertEquals(LinuxEmulator.FEX, FexEmulator.emulatorId.value)
        assertEquals(ProgramRoutes.BOX64, Box64Emulator.emulatorId)
        assertEquals(ProgramRoutes.FEX, FexEmulator.emulatorId)
        assertEquals(EmulatorKind.BOX64, Box64Emulator.emulatorKind)
        assertEquals(EmulatorKind.FEX, FexEmulator.emulatorKind)
        assertEquals(PluginKind.EMULATOR, Box64Emulator.kind)
    }

    @Test
    fun legacyExtrasNameRealSettingsAndPersistedKeys() {
        for (e in listOf(Box64Emulator, FexEmulator, Cross86Emulator)) {
            val names = e.settings.keys.map { it.name }.toSet()
            assertEquals(names, e.legacyExtras.keys)
            assertTrue(e.legacyExtras.values.all { it.startsWith("linux") })
        }
        assertEquals(LinuxEmulator.EXTRA_FEX_THUNKS, FexEmulator.legacyExtras["thunks"])
        assertEquals(LinuxEmulator.EXTRA_ID, Box64Emulator.legacyExtras["build"])
    }

    @Test
    fun theLinuxPathStillAdvertisesTheSameKinds() {
        val kinds = AppEmulators.registry.emulators(path).map { it.emulatorKind }.toSet()
        assertEquals(setOf(EmulatorKind.BOX64, EmulatorKind.FEX, EmulatorKind.CROSS86), kinds)
        assertEquals(EmulatorId("fex"), AppEmulators.registry.emulator(path, EmulatorId("fex"))!!.emulatorId)
    }

    @Test
    fun cross86PersistsUnderTheSharedExtrasAndNeedsAVenusDriver() {
        assertEquals(LinuxEmulator.CROSS86, Cross86Emulator.emulatorId.value)
        assertEquals(LinuxEmulator.EXTRA_ID, Cross86Emulator.legacyExtras["build"])
        assertEquals(LinuxEmulator.EXTRA_ROOTFS, Cross86Emulator.legacyExtras["rootfs"])
        val provided = LinuxEmulators.graphicsDrivers.flatMap { it.provides }.toSet()
        for (e in AppEmulators.registry.emulators(path)) assertTrue("${e.id} needs ${e.requires - provided}", provided.containsAll(e.requires))
    }
}
