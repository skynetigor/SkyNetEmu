package com.skynetemu.app.features

import android.content.Context
import com.skynetemu.app.games.GameAdapters
import com.skynetemu.app.games.MultiplayerSupport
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
import com.skynetemu.core.api.features.Support
import com.skynetemu.games.beamng.BeamMpGameVersion
import com.skynetemu.games.beamng.BeamNgAdapter
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.core.GameFolder
import com.winlator.cmod.core.WindowsLaunchPlan
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.linux.LinuxEmulator
import com.winlator.cmod.linux.LinuxSession
import com.winlator.cmod.xenvironment.ImageFs
import java.io.File

/**
 * BeamMP multiplayer for BeamNG.drive: one switch per shortcut starts the BeamMP launcher (an AArch64 build for Android's C library, shipped
 * in the app) beside the game. The switch is the additive shortcut extra [EXTRA]: "1" is on, absent is off; it is written only when the user
 * changes it in the shortcut editor and never rewritten on load. The launcher itself is started and kept alive by
 * `com.skynetemu.app.launch.linux.BeamMpSidecar`; which games and versions qualify is the game adapter's answer
 * (`LinuxGameAdapter.multiplayerSupport`).
 */
object BeamMpFeature : Feature {
    /** The shortcut extra: "1" starts the launcher with the game; absent means off. */
    const val EXTRA = "beammp"

    /** The launcher's local port (the BeamMP mod's default). The mod also uses the next port for game traffic. */
    const val PORT = 4444

    override val id = PluginId("beammp")
    override val kind get() = PluginKind.FEATURE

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
    val legacyExtras = mapOf("enabled" to EXTRA)

    override fun extensions(): List<Extension> = emptyList()
}

/** The Linux path starts the launcher as a sidecar of the session (`BeamMpSidecarComponent`); nothing is added to the game's plan. */
object LinuxBeamMpIntegration : FeatureIntegration<BeamMpFeature>

/** The Windows path starts the same sidecar beside the Wine session (`WindowsBeamMp`); nothing is added to the game's command. */
object WindowsBeamMpIntegration : FeatureIntegration<BeamMpFeature>

/** BeamMP's declarations and the helpers the editor and the launch ask instead of knowing the feature's rules. */
object BeamMpFeatures {
    /** The Linux path's BeamMP declaration (a share of [AppFeatures.registry]). */
    val linuxDeclarations: List<FeatureDeclaration> = listOf(FeatureDeclaration(BeamMpFeature, LinuxBeamMpIntegration))

    /** The Windows path's BeamMP declaration: the launcher is an Android program beside the Wine session, so it serves every Windows route. */
    val windowsDeclarations: List<FeatureDeclaration> = listOf(FeatureDeclaration(BeamMpFeature, WindowsBeamMpIntegration))

    /** Whether a Windows shortcut's program is BeamNG.drive (the editor shows the switch for it, enabled or not). */
    @JvmStatic
    fun isBeamNgWindowsProgram(path: String?): Boolean {
        // A Windows shortcut's path is what follows "wine" in its command: it may keep a leading space and the quotes.
        val name = path?.trim()?.trim('"', '\'')?.replace('\\', '/')?.substringAfterLast('/')?.lowercase() ?: return false
        return name == "beamng.drive.exe" || name == "beamng.drive.x64.exe" || name == "beamng.drive.arm64.exe"
    }

    /** The switch of a shortcut: "1" in its extra. Reading changes nothing. */
    @JvmStatic
    fun enabled(shortcut: Shortcut?): Boolean = shortcut?.getExtra(BeamMpFeature.EXTRA) == "1"

    /**
     * The program a Linux shortcut starts, as a host file: its own path, or for a Steam game started without Steam the profile's
     * executable. Null when it cannot be told (a Steam game that goes through the client, or no profile).
     */
    @JvmStatic
    fun programOf(context: Context, container: Container, shortcut: Shortcut, profile: GameProfiles.Effective?): File? {
        val guest = if (shortcut.isSteamGame) profile?.executableGuest else shortcut.path
        if (guest.isNullOrEmpty() || !guest.startsWith("/")) return null
        return LinuxSession.hostFile(context, container, guest)
    }

    /**
     * What the game's adapter says about BeamMP for this shortcut, read from the game's files (call off the UI thread). A Steam game that
     * is started through the Steam client is not started as a program the launcher could be paired with.
     */
    @JvmStatic
    fun gameSupport(context: Context, container: Container, shortcut: Shortcut, profile: GameProfiles.Effective?): MultiplayerSupport {
        val program = programOf(context, container, shortcut, profile) ?: return MultiplayerSupport.NotOffered
        val adapter = GameAdapters.forLinuxProgram(program.path) ?: return MultiplayerSupport.NotOffered
        val support = adapter.multiplayerSupport(context, program)
        if (support is MultiplayerSupport.Available && shortcut.isSteamGame && profile?.runsWithoutSteam() != true)
            return MultiplayerSupport.Unavailable("BeamMP needs \"Launch without Steam\" to be on in the game profile.")
        return support
    }

    /**
     * Whether the switch can be used: the game's answer, and an x86 emulator (FEX or Box64) to run the game with (the launcher itself is
     * an Android program and needs neither). [emulatorChoice] is the effective one of the shortcut ([LinuxEmulator.choice]).
     */
    @JvmStatic
    fun support(game: MultiplayerSupport, emulatorChoice: String): Support = when (game) {
        MultiplayerSupport.NotOffered -> Support.Unsupported("This game has no multiplayer companion.")
        is MultiplayerSupport.Unavailable -> Support.Unsupported(game.reason)
        is MultiplayerSupport.Available ->
            if (emulatorChoice == LinuxEmulator.FEX || emulatorChoice == LinuxEmulator.BOX64) Support.Supported
            else Support.Unsupported("BeamMP needs the game to run with FEX or Box64 (this shortcut has no x86 emulator).")
    }

    /** The game argument that names the user folder (BeamNG's `-userpath`). */
    const val USER_PATH_ARGUMENT = "-userpath"

    /**
     * What the game's adapter says about BeamMP for a Windows program, read from the game's files (call off the UI thread): the same version
     * rule as on Linux, for the root program and the x64 and ARM64 builds.
     */
    @JvmStatic
    fun windowsGameSupport(context: Context, program: File?): MultiplayerSupport =
        if (program == null) MultiplayerSupport.NotOffered else BeamNgAdapter.windowsMultiplayerSupport(context, program)

    /**
     * Whether the switch can be used on a Windows shortcut (call off the UI thread): the game must be of the version BeamMP's mod accepts ([BeamMpGameVersion]), and the launcher needs the
     * game's user folder, which the game profile sets with `-userpath` (or the shortcut's own launch options do).
     */
    @JvmStatic
    fun windowsSupport(context: Context, container: Container, shortcut: Shortcut): Support {
        val unix = GameFolder.unixExePath(ImageFs.find(context), container, shortcut.path)
            ?: return Support.Unsupported("The game's program could not be found.")
        return when (val game = windowsGameSupport(context, File(unix))) {
            MultiplayerSupport.NotOffered -> Support.Unsupported("This game has no multiplayer companion.")
            is MultiplayerSupport.Unavailable -> Support.Unsupported(game.reason)
            is MultiplayerSupport.Available ->
                if (USER_PATH_ARGUMENT in WindowsLaunchPlan.parseArguments(shortcut.getExtra("execArgs"))
                    || GameProfiles.resolve(context, container, shortcut)?.userData != null
                ) Support.Supported
                else Support.Unsupported("BeamMP needs the game's user folder: use the BeamNG.drive game profile, which sets it, or add -userpath to the launch options.")
        }
    }
}
