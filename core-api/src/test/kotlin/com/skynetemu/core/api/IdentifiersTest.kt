package com.skynetemu.core.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class IdentifiersTest {
    @Test
    fun idsAcceptLowerCaseDashAndDigits() {
        assertEquals("sgsr2-ingame", PluginId("sgsr2-ingame").value)
        assertEquals("alpha", PlatformId("alpha").value)
        assertEquals("default", PlatformFlavor.DEFAULT.value)
        assertEquals("motion-vectors", Requirement.MOTION_VECTORS.name)
    }

    @Test
    fun idsRejectBadSyntax() {
        for (bad in listOf("", "Upper", "1abc", "a b", "a.b", "a_b", "a:b")) {
            assertThrows(bad, IllegalArgumentException::class.java) { PluginId(bad) }
            assertThrows(bad, IllegalArgumentException::class.java) { PlatformId(bad) }
            assertThrows(bad, IllegalArgumentException::class.java) { PlatformFlavor(bad) }
            assertThrows(bad, IllegalArgumentException::class.java) { Requirement(bad) }
        }
    }

    @Test
    fun bindingKeyIsIdForDefaultFlavorAndIdColonFlavorOtherwise() {
        assertEquals("alpha", PlatformKey(PlatformId("alpha")).bindingKey)
        assertEquals("alpha:managed", PlatformKey(PlatformId("alpha"), PlatformFlavor("managed")).bindingKey)
    }

    @Test
    fun keysAreValueEqual() {
        assertEquals(PlatformKey(PlatformId("a")), PlatformKey(PlatformId("a"), PlatformFlavor.DEFAULT))
    }

    @Test
    fun gamePlatformDefaults() {
        val p = object : GamePlatform {
            override val id = PlatformId("alpha")
        }
        assertEquals(PlatformKey(PlatformId("alpha")), p.key)
        assertTrue(p.emulatorKinds.isEmpty())
        assertTrue(p.displayProtocols.isEmpty())
    }

    @Test
    fun pluginIdsOrderByValue() {
        assertEquals(listOf("a", "b", "c"), listOf(PluginId("c"), PluginId("a"), PluginId("b")).sorted().map { it.value })
    }
}
