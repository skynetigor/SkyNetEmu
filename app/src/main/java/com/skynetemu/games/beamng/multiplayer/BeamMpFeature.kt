package com.skynetemu.games.beamng.multiplayer

import android.content.Context
import com.skynetemu.app.games.CompanionIntegration
import com.skynetemu.app.games.CompanionOutcome
import com.skynetemu.app.games.GameEditorBase
import com.skynetemu.app.games.GameEditorLive
import com.skynetemu.app.games.GameFeatureHost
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
import com.skynetemu.games.beamng.BeamMpGameVersion
import com.skynetemu.games.beamng.BeamNgAdapter
import com.skynetemu.games.beamng.BeamNgRetire
import com.skynetemu.games.beamng.BeamNgSupport
import com.skynetemu.games.beamng.BeamNgUserFolder
import com.skynetemu.games.beamng.ModFootprint
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.core.GameFolder
import com.winlator.cmod.core.WindowsLaunchPlan
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.linux.LinuxEmulator
import com.winlator.cmod.xenvironment.ImageFs
import java.io.File

/**
 * BeamMP multiplayer for BeamNG.drive: one switch per shortcut starts the BeamMP launcher (an AArch64 build for Android's C library, shipped
 * in the app) beside the game. The switch is the additive shortcut extra [EXTRA]: "1" is on, absent is off; it is written only when the user
 * changes it in the shortcut editor and never rewritten on load. The launcher itself is started and kept alive by
 * `com.skynetemu.app.launch.sidecar.Sidecar`; the game adapter ([BeamNgAdapter]) declares this feature for both platforms.
 */
object BeamMpFeature : GameFeature {
    /** The shortcut extra: "1" starts the launcher with the game; absent means off. */
    const val EXTRA = "beammp"

    /** The launcher's local port (the BeamMP mod's default). The mod also uses the next port for game traffic. */
    const val PORT = 4444

    override val id = PluginId("beammp")
    override val kind get() = PluginKind.FEATURE
    override val name = "BeamMP"
    override val title = "Multiplayer (BeamMP)"
    override val description = "Starts the BeamMP launcher together with the game, so you can join BeamMP servers as a guest."

    override val settings = SettingsSchema(
        id, SchemaVersion.V1, listOf(
            SettingKey.bool(
                id, "enabled", false,
                "Start the BeamMP launcher together with the game (BeamNG ${BeamMpGameVersion.LABEL} on Linux with FEX or Box64, or the Windows version); absent means off",
                setOf(SettingScope.SHORTCUT),
            ),
        )
    )

    /** Setting name to the shortcut extra it is persisted under ("1" or absent). */
    override val legacyExtras = mapOf("enabled" to EXTRA)

    /** BeamMP and BeamNG.Earth cannot run together yet. */
    override val exclusiveWith = setOf(PluginId("beamng-earth"))

    override fun extensions(): List<Extension> = emptyList()
}

/** BeamMP's rules: what the game's version, the emulator and the game's user folder allow. */
object BeamMpRules {
    /** The game argument that names the user folder (BeamNG's `-userpath`). */
    const val USER_PATH_ARGUMENT = BeamNgUserFolder.ARGUMENT

    /**
     * What the BeamMP launcher leaves in the game's user folder: its mod `mods/multiplayer/beammp.zip` and the server mods it downloads into
     * `mods/multiplayer`, and the registry entries that activate them. The mod's own settings (`settings/BeamMP`: the user's data) stay.
     */
    val FOOTPRINT = ModFootprint(
        files = listOf("mods/multiplayer/beammp.zip"),
        looseFilesIn = listOf("mods/multiplayer"),
        registryPaths = listOf("/mods/multiplayer/"),
    )

    /**
     * Whether the switch can be used on Linux: the game's answer, and an x86 emulator (FEX or Box64) to run the game with (the launcher itself is
     * an Android program and needs neither). [emulatorChoice] is the effective one of the shortcut ([LinuxEmulator.choice]).
     */
    @JvmStatic
    fun linuxSupport(game: BeamNgSupport, emulatorChoice: String): Support = when (game) {
        BeamNgSupport.NotOffered -> Support.Unsupported("This game has no multiplayer companion.")
        is BeamNgSupport.Unavailable -> Support.Unsupported(game.reason)
        is BeamNgSupport.Available ->
            if (emulatorChoice == LinuxEmulator.FEX || emulatorChoice == LinuxEmulator.BOX64) Support.Supported
            else Support.Unsupported("BeamMP needs the game to run with FEX or Box64 (this shortcut has no x86 emulator).")
    }

    /**
     * Whether the switch can be used on a Windows shortcut (call off the UI thread): the game must be of the version BeamMP's mod accepts ([BeamMpGameVersion]), and the launcher needs the
     * game's user folder, which the game profile sets with `-userpath` (or the shortcut's own launch options do).
     */
    @JvmStatic
    fun windowsSupport(context: Context, container: Container, shortcut: Shortcut): Support {
        val unix = GameFolder.unixExePath(ImageFs.find(context), container, shortcut.path)
            ?: return Support.Unsupported("The game's program could not be found.")
        return when (val game = BeamNgAdapter.windowsMultiplayerSupport(context, File(unix))) {
            BeamNgSupport.NotOffered -> Support.Unsupported("This game has no multiplayer companion.")
            is BeamNgSupport.Unavailable -> Support.Unsupported(game.reason)
            is BeamNgSupport.Available ->
                if (USER_PATH_ARGUMENT in WindowsLaunchPlan.parseArguments(shortcut.getExtra("execArgs"))
                    || GameProfiles.resolve(context, container, shortcut)?.userData != null
                ) Support.Supported
                else Support.Unsupported("BeamMP needs the game's user folder: use the BeamNG.drive game profile, which sets it, or add -userpath to the launch options.")
        }
    }
}

/** BeamMP on Linux: the launcher is an Android program beside the session; the game runs under FEX or Box64. */
object BeamMpLinux : CompanionIntegration {
    override val labels: SidecarLabels = BeamMpSidecarPlanner.LABELS

    override val footnote = "Slow on busy servers: the game is CPU-bound with many players. On a RedMagic tablet about 15 FPS with 7 to 9 other cars, " +
        "and the first level load can take several minutes. Guest login only; BeamNG ${BeamMpGameVersion.LABEL} on Linux (FEX or Box64) only. " +
        "The launcher downloads BeamMP's mod into the game's mods folder and activates it there. Turning it off removes the mod from the " +
        "game's mods folder at the next start; turning it on installs it again."

    override fun prepare(facts: GameLaunchFacts): CompanionOutcome = BeamMpLaunch.prepareLinux(facts)

    override fun retire(facts: GameLaunchFacts): RetireOutcome = BeamNgRetire.linux(facts, BeamMpRules.FOOTPRINT)

    override fun read(base: GameEditorBase): Any? {
        val program = GameFeatureHost.linuxProgramOf(base.context, base.container, base.shortcut, base.profile) ?: return null
        return BeamNgAdapter.linuxMultiplayerSupport(base.context, program).takeUnless { it == BeamNgSupport.NotOffered }
    }

    override fun support(read: Any, live: GameEditorLive, values: GameFeatureValues): Support =
        BeamMpRules.linuxSupport(read as BeamNgSupport, live.emulatorChoice)
}

/** BeamMP on Windows: the same launcher beside the Wine session; the game's version and its user folder decide. */
object BeamMpWindows : CompanionIntegration {
    override val labels: SidecarLabels = BeamMpSidecarPlanner.LABELS

    override val footnote = "Slow on busy servers: the game is CPU-bound with many players (about 15 FPS with 7 to 9 other cars on a RedMagic tablet with the " +
        "Linux version; not measured yet for Windows). Guest login only; BeamNG ${BeamMpGameVersion.LABEL} only. The launcher downloads BeamMP's mod into " +
        "the game's mods folder and activates it there. Turning it off removes the mod from the game's mods folder at the next start; turning it on " +
        "installs it again."

    override fun prepare(facts: GameLaunchFacts): CompanionOutcome = BeamMpLaunch.prepareWindows(facts)

    override fun retire(facts: GameLaunchFacts): RetireOutcome = BeamNgRetire.windows(facts, BeamMpRules.FOOTPRINT)

    /** The whole answer is read here (it needs the game's files): the editor shows it as it is. */
    override fun read(base: GameEditorBase): Any? = BeamMpRules.windowsSupport(base.context, base.container, base.shortcut)

    override fun support(read: Any, live: GameEditorLive, values: GameFeatureValues): Support = read as Support
}
