package com.skynetemu.app.games

import com.skynetemu.core.api.Extension
import com.skynetemu.core.api.PluginId
import com.skynetemu.core.api.PluginKind
import com.skynetemu.core.api.SchemaVersion
import com.skynetemu.core.api.SettingsSchema
import com.skynetemu.core.api.games.GameFeature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Features of one game that exclude each other: which one a launch starts, and what turning one on turns off. */
class GameFeatureRulesTest {
    private class Fake(key: String, override val name: String, override val exclusiveWith: Set<PluginId> = emptySet()) : GameFeature {
        override val id = PluginId(key)
        override val kind get() = PluginKind.FEATURE
        override val title = name
        override val description = ""
        override val settings = SettingsSchema(id, SchemaVersion.V1, emptyList())
        override val legacyExtras = mapOf("enabled" to key)
        override fun extensions(): List<Extension> = emptyList()
    }

    private val a = Fake("alpha", "Alpha", setOf(PluginId("beta")))
    private val b = Fake("beta", "Beta", setOf(PluginId("alpha")))
    private val c = Fake("gamma", "Gamma")
    private val all = listOf(a, b, c)

    @Test
    fun theFirstOfAnExclusivePairStartsAndTheLaterOneIsBlocked() {
        val on = setOf(a.id, b.id, c.id)
        assertNull(GameFeatureRules.blockerOf(all, 0) { it.id in on })
        assertEquals(a, GameFeatureRules.blockerOf(all, 1) { it.id in on })
        assertNull(GameFeatureRules.blockerOf(all, 2) { it.id in on })       // gamma excludes nothing
    }

    @Test
    fun aBlockerThatIsOffBlocksNothing() {
        val on = setOf(b.id)
        assertNull(GameFeatureRules.blockerOf(all, 1) { it.id in on })
    }

    @Test
    fun turningOneOnTurnsOffOnlyTheOnesItExcludesThatAreOn() {
        val on = setOf(b.id, c.id)
        assertEquals(listOf(b), GameFeatureRules.toTurnOff(a, all) { it.id in on })
        assertEquals(emptyList<GameFeature>(), GameFeatureRules.toTurnOff(c, all) { it.id in on })
        assertEquals(emptyList<GameFeature>(), GameFeatureRules.toTurnOff(a, all) { false })
    }

    @Test
    fun theTextsNameBothFeatures() {
        assertEquals(
            "Alpha is on for this shortcut. Beta and Alpha cannot run together yet: turn Alpha off first.",
            GameFeatureRules.exclusionReason(b, a),
        )
        assertEquals("Beta and Alpha cannot run together yet: turning this on turns Alpha off.", GameFeatureRules.turnOffNote(b, a))
    }

    @Test
    fun everyFeatureThatDoesNotRunIsRetired() {
        assertEquals(listOf(b, c), GameFeatureRules.toRetire(all, setOf(a.id)))
        assertEquals(all, GameFeatureRules.toRetire(all, emptySet()))
        assertEquals(emptyList<GameFeature>(), GameFeatureRules.toRetire(all, setOf(a.id, b.id, c.id)))
    }
}
