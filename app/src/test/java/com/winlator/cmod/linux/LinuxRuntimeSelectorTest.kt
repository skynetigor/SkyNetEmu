package com.winlator.cmod.linux

import com.winlator.cmod.linux.LinuxRuntimeSelector.Route
import org.junit.Assert.assertEquals
import org.junit.Test

class LinuxRuntimeSelectorTest {
    private fun route(machine: Int, emulator: String = "box64", interpreter: String? = null, program: Boolean = true) =
        LinuxRuntimeSelector.select(program, machine, interpreter, emulator)

    @Test fun x86ProgramsNeverUseTheRuntime() {
        assertEquals(Route.BOX64, route(62, "box64"))
        assertEquals(Route.BOX64, route(62, ""))
        assertEquals(Route.FEX, route(62, "fex"))
        assertEquals(Route.CROSS86, route(62, "cross86"))
        for (emulator in listOf("box64", "fex", "cross86", "")) assertEquals(Route.FEX, route(3, emulator))
    }

    @Test fun nativeProgramsGoByTheirLoader() {
        assertEquals(Route.LIFTED, route(183, interpreter = "/system/bin/linker64"))
        assertEquals(Route.RUNTIME_LOADER, route(183, interpreter = "/lib/ld-linux-aarch64.so.1"))
        assertEquals(Route.RUNTIME_LOADER, route(-1))
        assertEquals("the desktop and the Steam host", Route.RUNTIME_LOADER, route(-1, "fex", program = false))
    }
}
