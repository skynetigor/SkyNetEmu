package com.skynetemu.core.emulators

import com.skynetemu.core.api.EmulatorKind
import com.skynetemu.core.api.Extension
import com.skynetemu.core.api.PlatformId
import com.skynetemu.core.api.PluginId
import com.skynetemu.core.api.SchemaVersion
import com.skynetemu.core.api.SettingsSchema
import com.skynetemu.core.api.emulators.EmulatorDeclaration
import com.skynetemu.core.api.emulators.EmulatorIntegration
import com.skynetemu.core.api.emulators.EmulatorPlugin
import com.skynetemu.core.api.emulators.GuestIsa
import com.skynetemu.core.api.routing.EmulatorId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class EmulatorRegistryTest {
    private val path = PlatformId("fake-a")

    private class Fake(
        name: String,
        override val emulatorId: EmulatorId = EmulatorId(name),
        override val dependsOn: Set<PluginId> = emptySet(),
        override val conflictsWith: Set<PluginId> = emptySet(),
        override val guestIsas: Set<GuestIsa> = setOf(GuestIsa.X86_64),
    ) : EmulatorPlugin {
        override val id = PluginId(name)
        override val emulatorKind = EmulatorKind.OTHER
        override val settings = SettingsSchema(id, SchemaVersion.V1, emptyList())
        override fun extensions(): List<Extension> = emptyList()
    }

    private object Integration : EmulatorIntegration<EmulatorPlugin>

    private fun decl(e: EmulatorPlugin, supported: Boolean = true) =
        EmulatorDeclaration(e, if (supported) Integration else null, if (supported) "" else "not here")

    @Test
    fun listsSupportedEmulatorsInOrder() {
        val registry = EmulatorRegistry(mapOf(path to listOf(decl(Fake("one")), decl(Fake("two"), false), decl(Fake("three")))))
        assertEquals(listOf("one", "three"), registry.emulators(path).map { it.id.value })
        assertEquals(3, registry.declarations(path).size)
        assertEquals("not here", registry.find(path, EmulatorId("two"))!!.unsupportedReason)
        assertNull(registry.emulator(path, EmulatorId("two")))
        assertNotNull(registry.emulator(path, EmulatorId("one")))
        assertEquals(emptyList<EmulatorPlugin>(), registry.emulators(PlatformId("other")))
    }

    @Test
    fun duplicateIdsAreRejected() {
        assertThrows(IllegalStateException::class.java) { EmulatorRegistry(mapOf(path to listOf(decl(Fake("one")), decl(Fake("one"))))) }
        assertThrows(IllegalStateException::class.java) {
            EmulatorRegistry(mapOf(path to listOf(decl(Fake("one")), decl(Fake("two", emulatorId = EmulatorId("one"))))))
        }
    }

    @Test
    fun missingDependencyAndConflictAreRejected() {
        assertThrows(IllegalStateException::class.java) {
            EmulatorRegistry(mapOf(path to listOf(decl(Fake("one", dependsOn = setOf(PluginId("absent")))))))
        }
        assertThrows(IllegalStateException::class.java) {
            EmulatorRegistry(mapOf(path to listOf(decl(Fake("one", conflictsWith = setOf(PluginId("two")))), decl(Fake("two")))))
        }
    }

    @Test
    fun anEmulatorMustRunSomething() {
        assertThrows(IllegalStateException::class.java) {
            EmulatorRegistry(mapOf(path to listOf(decl(Fake("one", guestIsas = emptySet())))))
        }
    }
}
