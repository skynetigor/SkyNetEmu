package com.skynetemu.core.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class SettingsResolverTest {
    private val plugin = PluginId("demo")
    private val level = SettingKey.int(plugin, "level", default = 0, range = 0..100)

    private fun layer(scope: SettingScope, value: String) = SettingsLayer(scope, mapOf(level.id to value))

    @Test
    fun precedenceListIsShortcutGameDefaultsContainerGlobal() {
        assertEquals(
            listOf(SettingScope.SHORTCUT, SettingScope.GAME_DEFAULTS, SettingScope.CONTAINER, SettingScope.GLOBAL),
            SettingsResolver.PRECEDENCE,
        )
    }

    @Test
    fun everyCombinationOfPresentLayersPicksTheStrongest() {
        val scopes = SettingScope.entries
        for (mask in 0 until (1 shl scopes.size)) {
            val present = scopes.filterIndexed { i, _ -> mask and (1 shl i) != 0 }
            // each scope gets its own value, so the winner is identifiable
            val layers = present.map { layer(it, (10 * (scopes.indexOf(it) + 1)).toString()) }
            val resolved = SettingsResolver(layers).resolve(level)
            val expectedScope = SettingsResolver.PRECEDENCE.firstOrNull { it in present }
            assertEquals("mask $mask", expectedScope, resolved.origin)
            val expectedValue = expectedScope?.let { 10 * (scopes.indexOf(it) + 1) } ?: level.default
            assertEquals("mask $mask", expectedValue, resolved.value)
            assertEquals("mask $mask", emptyList<SettingScope>(), resolved.rejected)
        }
    }

    @Test
    fun noLayersGivesTheDefaultWithNoOrigin() {
        val r = SettingsResolver(emptyList()).resolve(level)
        assertEquals(0, r.value)
        assertNull(r.origin)
    }

    @Test
    fun keyScopesRestrictWhichLayersAreConsulted() {
        val globalOnly = SettingKey.int(plugin, "g", default = 1, range = 0..9, scopes = setOf(SettingScope.GLOBAL))
        val r = SettingsResolver(
            listOf(
                SettingsLayer(SettingScope.SHORTCUT, mapOf(globalOnly.id to "5")),
                SettingsLayer(SettingScope.GLOBAL, mapOf(globalOnly.id to "7")),
            ),
        ).resolve(globalOnly)
        assertEquals(7, r.value)
        assertEquals(SettingScope.GLOBAL, r.origin)
    }

    @Test
    fun unreadableOrOutOfRangeValuesAreSkippedAndReported() {
        val r = SettingsResolver(
            listOf(
                layer(SettingScope.SHORTCUT, "abc"),
                layer(SettingScope.GAME_DEFAULTS, "101"),
                layer(SettingScope.CONTAINER, "42"),
                layer(SettingScope.GLOBAL, "7"),
            ),
        ).resolve(level)
        assertEquals(42, r.value)
        assertEquals(SettingScope.CONTAINER, r.origin)
        assertEquals(listOf(SettingScope.SHORTCUT, SettingScope.GAME_DEFAULTS), r.rejected)
    }

    @Test
    fun allInvalidFallsBackToDefault() {
        val r = SettingsResolver(listOf(layer(SettingScope.SHORTCUT, "nope"))).resolve(level)
        assertEquals(0, r.value)
        assertNull(r.origin)
        assertEquals(listOf(SettingScope.SHORTCUT), r.rejected)
    }

    @Test
    fun otherKeysInALayerAreIgnored() {
        val other = SettingKey.int(plugin, "other", default = 3, range = 0..9)
        val r = SettingsResolver(listOf(SettingsLayer(SettingScope.SHORTCUT, mapOf(other.id to "8"))))
        assertEquals(0, r[level])
        assertEquals(8, r[other])
    }

    @Test
    fun twoLayersForOneScopeAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            SettingsResolver(listOf(layer(SettingScope.GLOBAL, "1"), layer(SettingScope.GLOBAL, "2")))
        }
    }

    @Test
    fun enumAndBoolResolve() {
        val mode = SettingKey.enum(plugin, "mode", Mode.OFF)
        val flag = SettingKey.bool(plugin, "flag", false)
        val resolver = SettingsResolver(
            listOf(
                SettingsLayer(SettingScope.CONTAINER, mapOf(mode.id to "FAST", flag.id to "true")),
                SettingsLayer(SettingScope.SHORTCUT, mapOf(mode.id to "QUALITY")),
            ),
        )
        assertEquals(Mode.QUALITY, resolver[mode])
        assertEquals(true, resolver[flag])
    }
}
