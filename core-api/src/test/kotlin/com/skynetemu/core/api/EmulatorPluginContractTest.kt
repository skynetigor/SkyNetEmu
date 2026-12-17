package com.skynetemu.core.api

import com.skynetemu.core.api.emulators.EmulatorDeclaration
import com.skynetemu.core.api.emulators.EmulatorIntegration
import com.skynetemu.core.api.emulators.EmulatorPlugin
import com.skynetemu.core.api.emulators.GuestIsa
import com.skynetemu.core.api.features.Support
import com.skynetemu.core.api.routing.EmulatorId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmulatorPluginContractTest {
    private object Demo : EmulatorPlugin {
        override val id = PluginId("demo-emulator")
        override val emulatorId = EmulatorId("demo-emulator")
        override val emulatorKind = EmulatorKind.OTHER
        override val guestIsas = setOf(GuestIsa.X86_64)
        override val settings = SettingsSchema(id, SchemaVersion.V1, emptyList())
        override fun extensions(): List<Extension> = emptyList()
    }

    @Test
    fun anEmulatorIsAnEmulatorKindPluginWithEmptyDefaults() {
        assertEquals(PluginKind.EMULATOR, Demo.kind)
        assertTrue(Demo.legacyExtras.isEmpty())
        assertTrue(Demo.dependsOn.isEmpty())
    }

    @Test
    fun anIntegrationSupportsByDefaultAndADeclarationWithoutOneIsUnsupported() {
        val integration = object : EmulatorIntegration<Demo> {}
        val context = object : LaunchContext {
            override val settings: SettingsView = SettingsResolver(emptyList())
        }
        assertEquals(Support.Supported, integration.support(context))
        assertTrue(EmulatorDeclaration(Demo, integration).supported)
        assertFalse(EmulatorDeclaration(Demo, null, "no").supported)
    }

    @Test
    fun theCross86CategoryExists() {
        assertTrue(EmulatorKind.values().contains(EmulatorKind.CROSS86))
    }
}
