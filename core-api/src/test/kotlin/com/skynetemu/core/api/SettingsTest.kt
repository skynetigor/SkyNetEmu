package com.skynetemu.core.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

enum class Mode { OFF, FAST, QUALITY }

class SettingsTest {
    private val plugin = PluginId("demo")

    @Test
    fun boolRoundTrip() {
        val t = SettingType.BoolType
        assertEquals(true, t.decode(t.encode(true)))
        assertEquals(false, t.decode(t.encode(false)))
        assertNull(t.decode("yes"))
    }

    @Test
    fun intRangeIsChecked() {
        val key = SettingKey.int(plugin, "level", default = 2, range = 1..5, help = "Level")
        assertEquals("level", key.name)
        assertEquals("demo.level", key.id)
        assertNull(key.type.validate(5))
        assertTrue(key.type.validate(6)!!.contains("outside"))
        assertNull(key.type.decode("x"))
        assertEquals(3, key.type.decode("3"))
    }

    @Test
    fun decimalRejectsNonFinite() {
        val key = SettingKey.decimal(plugin, "scale", default = 1.0, range = 0.5..2.0)
        assertNull(key.type.decode("NaN"))
        assertNull(key.type.decode("Infinity"))
        assertNull(key.type.validate(1.5))
        assertTrue(key.type.validate(3.0) != null)
    }

    @Test
    fun enumStoredByName() {
        val key = SettingKey.enum(plugin, "mode", Mode.FAST)
        assertEquals("QUALITY", key.type.encode(Mode.QUALITY))
        assertEquals(Mode.QUALITY, key.type.decode("QUALITY"))
        assertNull(key.type.decode("quality"))
        assertEquals(Mode.FAST, key.default)
    }

    @Test
    fun textLengthIsChecked() {
        val t = SettingType.TextType(maxLength = 3)
        assertNull(t.validate("abc"))
        assertTrue(t.validate("abcd") != null)
    }

    @Test
    fun keyRejectsBadDefaultNameAndEmptyScopes() {
        assertThrows(IllegalArgumentException::class.java) { SettingKey.int(plugin, "x", default = 9, range = 1..5) }
        assertThrows(IllegalArgumentException::class.java) { SettingKey.bool(plugin, "Bad Name", true) }
        assertThrows(IllegalArgumentException::class.java) { SettingKey.bool(plugin, "x", true, scopes = emptySet()) }
    }

    @Test
    fun keysAreEqualById() {
        assertEquals(SettingKey.bool(plugin, "x", true), SettingKey.bool(plugin, "x", false))
    }

    @Test
    fun appliesAndHelpAreCarriedPerKey() {
        val k = SettingKey.bool(plugin, "live", true, help = "Changes at once", applies = Applies.LIVE)
        assertEquals(Applies.LIVE, k.applies)
        assertEquals("Changes at once", k.help)
        assertEquals(Applies.NEXT_LAUNCH, SettingKey.bool(plugin, "later", true).applies)
    }

    @Test
    fun schemaValidatesOwnershipUniquenessAndVersion() {
        val a = SettingKey.bool(plugin, "a", true)
        val b = SettingKey.bool(plugin, "b", false)
        val schema = SettingsSchema(plugin, SchemaVersion.V1, listOf(a, b))
        assertEquals(listOf(a, b), schema.keys)
        assertEquals(b, schema.find("demo.b"))
        assertNull(schema.find("demo.c"))
        assertThrows(IllegalArgumentException::class.java) { SettingsSchema(plugin, SchemaVersion.V1, listOf(a, a)) }
        assertThrows(IllegalArgumentException::class.java) {
            SettingsSchema(plugin, SchemaVersion.V1, listOf(SettingKey.bool(PluginId("other"), "a", true)))
        }
        assertThrows(IllegalArgumentException::class.java) { SettingsSchema(plugin, 0, listOf(a)) }
    }

    @Test
    fun schemaKeepsACopyOfItsKeys() {
        val list = mutableListOf<SettingKey<*>>(SettingKey.bool(plugin, "a", true))
        val schema = SettingsSchema(plugin, SchemaVersion.V1, list)
        list.clear()
        assertEquals(1, schema.keys.size)
    }
}
