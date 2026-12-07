package com.skynetemu.core.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginContractTest {
    private val id = PluginId("demo")
    private val flag = SettingKey.bool(id, "flag", false)
    private val schema = SettingsSchema(id, SchemaVersion.V1, listOf(flag))

    private fun context(
        platform: PlatformKey? = null,
        caps: Set<String> = emptySet(),
        layers: List<SettingsLayer> = emptyList(),
    ) = object : ConditionContext {
        override val platform = platform
        override val capabilities = caps
        override val settings: SettingsView = SettingsResolver(layers)
    }

    private class DemoPlugin(override val id: PluginId, private val list: List<Extension>) : Plugin {
        override val kind = PluginKind.FEATURE
        override fun extensions() = list
    }

    @Test
    fun pluginDefaultsAreEmpty() {
        val p = DemoPlugin(id, emptyList())
        assertTrue(p.dependsOn.isEmpty())
        assertTrue(p.conflictsWith.isEmpty())
        assertTrue(p.requires.isEmpty())
    }

    @Test
    fun everyExtensionKindCanBeDeclared() {
        val all: List<Extension> = listOf(
            Extension.SettingsSection(setOf(Placement.SHORTCUT, Placement.SIDEBAR), schema, SectionGroup.GRAPHICS, 1),
            Extension.LaunchContribution(LaunchPhase.ENVIRONMENT, 0, LaunchStep { _, _ -> }, critical = false),
            Extension.SessionHook(SessionEvent.STARTED, SessionHandler { }),
            Extension.Validation(PreflightCheck { PreflightResult.Pass }),
            Extension.Diagnostics(DiagnosticsProbe { mapOf("k" to "v") }),
            Extension.NativeAssets(NativeAssetSet(setOf("libdemo.so"))),
            Extension.Action("act", "Do it", setOf(ActionPlacement.SIDEBAR_MENU), 0, null, ActionHandler { }),
            Extension.Location("mods", LocationRef("mods"), "Mods folder"),
            Extension.SetupStep(SetupPhase.FIRST_RUN, SetupAction { }),
        )
        // exhaustive when over the sealed interface: adding a kind without handling it here fails to compile
        val names = all.map {
            when (it) {
                is Extension.SettingsSection -> "settings"
                is Extension.LaunchContribution -> "launch"
                is Extension.SessionHook -> "hook"
                is Extension.Validation -> "validation"
                is Extension.Diagnostics -> "diagnostics"
                is Extension.NativeAssets -> "assets"
                is Extension.Action -> "action"
                is Extension.Location -> "location"
                is Extension.SetupStep -> "setup"
            }
        }
        assertEquals(9, names.toSet().size)
        assertEquals(all, DemoPlugin(id, all).extensions())
    }

    @Test
    fun settingsSectionNeedsAPlacement() {
        assertThrows(IllegalArgumentException::class.java) {
            Extension.SettingsSection(emptySet(), schema, SectionGroup.GENERAL, 0)
        }
    }

    @Test
    fun conditionCombinators() {
        val a = PlatformKey(PlatformId("a"))
        val onA = Condition.onPlatform(a)
        val cap = Condition.hasCapability("hdr")
        val ctx = context(platform = a, caps = setOf("hdr"))
        assertTrue(onA.test(ctx))
        assertTrue((onA and cap).test(ctx))
        assertFalse((!onA).test(ctx))
        assertTrue((!onA or cap).test(ctx))
        assertFalse((onA and Condition.hasCapability("x")).test(ctx))
        assertTrue(Condition.ALWAYS.test(context()))
        assertFalse(onA.test(context()))
    }

    @Test
    fun conditionOnAnotherSetting() {
        val on = Condition.settingIs(flag, true)
        assertFalse(on.test(context()))
        assertTrue(on.test(context(layers = listOf(SettingsLayer(SettingScope.SHORTCUT, mapOf(flag.id to "true"))))))
    }
}
