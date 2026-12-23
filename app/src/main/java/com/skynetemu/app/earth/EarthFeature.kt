package com.skynetemu.app.earth

import com.skynetemu.core.api.Extension
import com.skynetemu.core.api.PluginId
import com.skynetemu.core.api.PluginKind
import com.skynetemu.core.api.SchemaVersion
import com.skynetemu.core.api.SettingKey
import com.skynetemu.core.api.SettingScope
import com.skynetemu.core.api.SettingsSchema
import com.skynetemu.core.api.features.Feature
import com.skynetemu.core.api.features.FeatureDeclaration
import com.skynetemu.core.api.features.FeatureIntegration

/**
 * BeamNG.Earth for BeamNG.drive: a streamed, 1:1 real-world map. The game gets a level (a mod installed into its user folder) and a world
 * server that builds the ground, roads and buildings from open map data while the player drives. One switch per shortcut starts that server
 * beside the game (the server always runs through FEX): the additive shortcut extra [EXTRA], "1" for on and absent for off, written only when the
 * user changes it in the shortcut editor and never rewritten on load. The server is a downloaded component (see [EarthServerStore]) and a
 * sidecar of the session (see [EarthLaunch]); which games and versions qualify is the game adapter's answer
 * (`LinuxGameAdapter.streamedWorldSupport`).
 *
 * BeamNG.Earth is an open-source project by TecnaGamer (MIT licence, https://github.com/TecnaGamer/BeamNG.Earth); the server is its own build,
 * unchanged. See NOTICE.md.
 */
object EarthFeature : Feature {
    /** The shortcut extra: "1" starts the world server with the game; absent means off. */
    const val EXTRA = "beamngearth"

    /** The shortcut extra with the size of the map cache in GB (written only when the user picks one; see [EarthFeatures.cacheGb]). */
    const val EXTRA_CACHE_GB = "beamngearthCacheGb"

    /** The world server's local port, where the game's mod connects (the server also uses the next port for its read-only companion feed). */
    const val PORT = 47613

    override val id = PluginId("beamng-earth")
    override val kind get() = PluginKind.FEATURE

    override val settings = SettingsSchema(
        id, SchemaVersion.V1, listOf(
            SettingKey.bool(
                id, "enabled", false,
                "Start the BeamNG.Earth world server together with the game (BeamNG ${com.skynetemu.games.beamng.EarthGameVersion.LABEL}, the Linux or the Windows version; the server runs through FEX); absent means off",
                setOf(SettingScope.SHORTCUT),
            ),
            SettingKey.int(
                id, "cache-gb", EarthFeatures.DEFAULT_CACHE_GB, 1..50,
                "The size limit of the map cache in GB (the server removes the least recently used files above it)",
                setOf(SettingScope.SHORTCUT),
            ),
        )
    )

    /** Setting name to the shortcut extra it is persisted under. */
    val legacyExtras = mapOf("enabled" to EXTRA, "cache-gb" to EXTRA_CACHE_GB)

    override fun extensions(): List<Extension> = emptyList()
}

/** The Linux path starts the world server as a sidecar of the session (`EarthLaunch`); nothing is added to the game's plan. */
object LinuxEarthIntegration : FeatureIntegration<EarthFeature>

/** The Windows path starts the same sidecar beside the Wine session (`WindowsEarth`); nothing is added to the game's command. */
object WindowsEarthIntegration : FeatureIntegration<EarthFeature>

/** BeamNG.Earth's declarations for the app's feature registry. */
val earthLinuxDeclarations: List<FeatureDeclaration> = listOf(FeatureDeclaration(EarthFeature, LinuxEarthIntegration))
val earthWindowsDeclarations: List<FeatureDeclaration> = listOf(FeatureDeclaration(EarthFeature, WindowsEarthIntegration))
