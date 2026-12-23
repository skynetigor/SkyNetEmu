package com.skynetemu.games.beamng

import com.skynetemu.app.games.CompanionIntegration
import com.skynetemu.app.routing.ProgramRoutes
import com.skynetemu.core.api.PluginId
import com.skynetemu.core.api.games.GameFeature
import com.skynetemu.core.api.games.GameRef
import com.skynetemu.core.features.FeatureRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What BeamNG's adapter declares: BeamMP, then BeamNG.Earth, on both platforms, with the shortcut extras earlier builds wrote. */
class BeamNgFeaturesTest {
    private fun features(platform: com.skynetemu.core.api.PlatformId) =
        BeamNgAdapter.featureDeclarations(platform).map { it.feature as GameFeature }

    @Test
    fun bothPlatformsDeclareBeamMpThenEarth() {
        for (platform in listOf(ProgramRoutes.LINUX, ProgramRoutes.WINDOWS))
            assertEquals(listOf(PluginId("beammp"), PluginId("beamng-earth")), features(platform).map { it.id })
        assertTrue(BeamNgAdapter.featureDeclarations(ProgramRoutes.LINUX).all { it.integration is CompanionIntegration })
    }

    @Test
    fun theShortcutExtrasKeepTheirNames() {
        val (beamMp, earth) = features(ProgramRoutes.LINUX)
        assertEquals("beammp", beamMp.legacyExtras["enabled"])
        assertEquals("beamngearth", earth.legacyExtras["enabled"])
        assertEquals("beamngearthCacheGb", earth.legacyExtras["cache-gb"])
    }

    @Test
    fun theTwoFeaturesExcludeEachOtherButMayBothBeDeclared() {
        val (beamMp, earth) = features(ProgramRoutes.LINUX)
        assertEquals(setOf(earth.id), beamMp.exclusiveWith)
        assertEquals(setOf(beamMp.id), earth.exclusiveWith)
        // the feature registry rejects declared `conflictsWith` pairs: the exclusion must not use that field
        FeatureRegistry(mapOf(ProgramRoutes.LINUX to BeamNgAdapter.featureDeclarations(ProgramRoutes.LINUX),
            ProgramRoutes.WINDOWS to BeamNgAdapter.featureDeclarations(ProgramRoutes.WINDOWS)))
    }

    @Test
    fun theWindowsExecutablesMatchTheAdapterOnWindowsOnly() {
        for (path in listOf("/g/BeamNG.drive.exe", "\\g\\BinArm64\\BeamNG.drive.arm64.exe", "/g/Bin64/BeamNG.drive.x64.exe"))
            assertTrue(path, BeamNgAdapter.matches(GameRef(ProgramRoutes.WINDOWS, program = path)))
        assertFalse(BeamNgAdapter.matches(GameRef(ProgramRoutes.WINDOWS, program = "/g/other.exe")))
        assertFalse(BeamNgAdapter.matches(GameRef(ProgramRoutes.LINUX, program = "/g/BeamNG.drive.exe")))
        assertTrue(BeamNgAdapter.matches(GameRef(ProgramRoutes.LINUX, program = "/g/BinLinux/BeamNG.drive.x64")))
    }
}
