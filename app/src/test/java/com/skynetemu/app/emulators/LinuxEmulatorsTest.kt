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
    fun linuxOffersFexAndBox64InTheEditorOrder() {
        assertEquals(listOf("fex", "box64"), AppEmulators.registry.emulators(path).map { it.emulatorId.value })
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
        for (e in listOf(Box64Emulator, FexEmulator)) {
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
        assertEquals(setOf(EmulatorKind.BOX64, EmulatorKind.FEX), kinds)
        assertEquals(EmulatorId("fex"), AppEmulators.registry.emulator(path, EmulatorId("fex"))!!.emulatorId)
    }
}
