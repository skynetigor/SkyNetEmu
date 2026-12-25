package com.skynetemu.games.beamng.earth

import com.skynetemu.app.games.CompanionIntegration
import com.skynetemu.app.games.CompanionOutcome
import com.skynetemu.app.games.GameEditorBase
import com.skynetemu.app.games.GameEditorLive
import com.skynetemu.app.games.GameFeatureCard
import com.skynetemu.app.games.GameFeatureValues
import com.skynetemu.app.games.GameLaunchFacts
import com.skynetemu.app.games.RetireOutcome
import com.skynetemu.app.launch.sidecar.SidecarLabels
import com.skynetemu.core.api.Extension
import com.skynetemu.core.api.PluginId
import com.skynetemu.core.api.PluginKind
import com.skynetemu.core.api.SchemaVersion
import com.skynetemu.core.api.SettingKey
import com.skynetemu.core.api.SettingScope
import com.skynetemu.core.api.SettingsSchema
import com.skynetemu.core.api.features.Support
import com.skynetemu.core.api.games.GameFeature
import com.skynetemu.games.beamng.BeamNgRetire

/**
 * BeamNG.Earth for BeamNG.drive: a streamed, 1:1 real-world map. The game gets a level (a mod installed into its user folder) and a world
 * server that builds the ground, roads and buildings from open map data while the player drives. One switch per shortcut starts that server
 * beside the game (through FEX, on the Linux and the Windows version alike): the additive shortcut extra [EXTRA], "1" for on and absent for off,
 * written only when the user changes it in the shortcut editor and never rewritten on load. The server is a downloaded component (see
 * [EarthServerStore]) and a sidecar of the session (see [EarthLaunch]); the game adapter declares this feature for both platforms.
 *
 * BeamNG.Earth is an open-source project by TecnaGamer (MIT licence, https://github.com/TecnaGamer/BeamNG.Earth); the server is its own build,
 * unchanged. See NOTICE.md.
 */
object EarthFeature : GameFeature {
    /** The shortcut extra: "1" starts the world server with the game; absent means off. */
    const val EXTRA = "beamngearth"

    /** The shortcut extra with the size of the map cache in GB (written only when the user picks one; see [EarthRules.cacheGb]). */
    const val EXTRA_CACHE_GB = "beamngearthCacheGb"

    /** The world server's local port, where the game's mod connects (the server also uses the next port for its read-only companion feed). */
    const val PORT = 47613

    override val id = PluginId("beamng-earth")
    override val kind get() = PluginKind.FEATURE
    override val name = "BeamNG.Earth"
    override val title = "BeamNG.Earth (streamed real-world map)"
    override val description = "Starts the BeamNG.Earth world server together with the game: drive on the real Earth."

    override val settings = SettingsSchema(
        id, SchemaVersion.V1, listOf(
            SettingKey.bool(
                id, "enabled", false,
                "Start the BeamNG.Earth world server together with the game (BeamNG ${com.skynetemu.games.beamng.EarthGameVersion.LABEL}, the Linux or the Windows version; the server runs through FEX); absent means off",
                setOf(SettingScope.SHORTCUT),
            ),
            SettingKey.int(
                id, "cache-gb", EarthRules.DEFAULT_CACHE_GB, 1..50,
                "The size limit of the map cache in GB (the server removes the least recently used files above it)",
                setOf(SettingScope.SHORTCUT),
            ),
        )
    )

    /** Setting name to the shortcut extra it is persisted under. */
    override val legacyExtras = mapOf("enabled" to EXTRA, "cache-gb" to EXTRA_CACHE_GB)

    /** BeamMP and BeamNG.Earth cannot run together yet. */
    override val exclusiveWith = setOf(PluginId("beammp"))

    override fun extensions(): List<Extension> = emptyList()
}

/** BeamNG.Earth on Linux: the world server runs through FEX in the session's own container. */
object EarthLinux : CompanionIntegration {
    override val labels: SidecarLabels = EarthLaunch.LABELS
    override val footnote = ""
    override val card: GameFeatureCard = EarthCard

    override fun prepare(facts: GameLaunchFacts): CompanionOutcome = EarthLaunch.prepareLinux(facts)
    override fun retire(facts: GameLaunchFacts): RetireOutcome = BeamNgRetire.linux(facts, EarthRules.FOOTPRINT)
    override fun read(base: GameEditorBase): Any? = EarthRules.linuxRead(base)
    override fun support(read: Any, live: GameEditorLive, values: GameFeatureValues): Support = EarthRules.linuxSupport(read as EarthRead, live, values)
}

/** BeamNG.Earth on Windows: the world server runs through FEX in a Linux container the app keeps for it, beside the Wine session. */
object EarthWindows : CompanionIntegration {
    override val labels: SidecarLabels = EarthLaunch.LABELS
    override val footnote = ""
    override val card: GameFeatureCard = EarthCard

    override fun prepare(facts: GameLaunchFacts): CompanionOutcome = EarthLaunch.prepareWindows(facts)
    override fun retire(facts: GameLaunchFacts): RetireOutcome = BeamNgRetire.windows(facts, EarthRules.FOOTPRINT)
    override fun read(base: GameEditorBase): Any? = EarthRules.windowsRead(base)
    override fun support(read: Any, live: GameEditorLive, values: GameFeatureValues): Support = EarthRules.windowsSupport(read as EarthRead, values)
}
