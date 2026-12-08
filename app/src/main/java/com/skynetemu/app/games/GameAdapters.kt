package com.skynetemu.app.games

import android.content.Context
import com.skynetemu.app.launch.linux.SteamBridgeGame
import com.skynetemu.app.routing.ProgramRoutes
import com.skynetemu.core.api.PlatformId
import com.skynetemu.core.api.games.GameAdapter
import com.skynetemu.core.api.games.GameAdapterRegistry
import com.skynetemu.core.api.games.GameCapability
import com.skynetemu.core.api.games.GameRef
import com.skynetemu.core.api.games.Payload
import com.skynetemu.core.api.routing.GameId
import com.skynetemu.games.beamng.BeamNgAdapter
import com.skynetemu.games.alienisolation.AlienIsolationAdapter
import com.skynetemu.games.cs2.Cs2Adapter
import com.skynetemu.games.dide.DideAdapter
import com.skynetemu.games.metroexodus.MetroExodusAdapter
import com.skynetemu.games.riseofthetombraider.RiseOfTheTombRaiderAdapter
import com.skynetemu.games.shadowofthetombraider.ShadowOfTheTombRaiderAdapter
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.core.FileUtils
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.linux.LinuxLaunchOptions
import com.winlator.cmod.linux.LinuxSession
import java.io.File
import java.io.IOException

/**
 * The games the app knows and the one place shared code asks about them. Nothing outside the adapters checks for a game by name.
 * Java callers use the static functions.
 */
object GameAdapters {
    @JvmField
    val registry = GameAdapterRegistry(
        listOf(
            BeamNgAdapter, Cs2Adapter, RiseOfTheTombRaiderAdapter, ShadowOfTheTombRaiderAdapter, AlienIsolationAdapter, DideAdapter,
            MetroExodusAdapter,
        ),
    )

    /** A launch of [program] on the Linux platform. */
    @JvmStatic
    fun linuxProgram(program: String?): GameRef = GameRef(ProgramRoutes.LINUX, program = program)

    /** The registry profile of a settings screen or a launch, on the Linux platform; a missing profile gives a reference that matches nothing. */
    @JvmStatic
    fun linuxProfile(profile: GameProfiles.Effective?): GameRef {
        val id = profile?.profile?.id
        val gameId = if (id == null) null else runCatching { GameId(id) }.getOrNull()
        return GameRef(ProgramRoutes.LINUX, gameId, profile?.version?.id)
    }

    /** The folder of the profile's game as an adapter may look into it. */
    @JvmStatic
    fun payload(profile: GameProfiles.Effective?): Payload {
        val root = profile?.rootHost ?: return Payload.EMPTY
        return Payload { relative, maxBytes ->
            val file = File(root, relative)
            if (!file.isFile || file.length() > maxBytes) null else FileUtils.readString(file)
        }
    }

    /** The Linux adapter for a program, or null when the program is no known game. */
    @JvmStatic
    fun forLinuxProgram(program: String?): LinuxGameAdapter? = registry.find(linuxProgram(program)) as? LinuxGameAdapter

    /** What the profile's game offers to features, as space separated words; empty when it offers nothing. */
    @JvmStatic
    fun capabilityWords(profile: GameProfiles.Effective?): String {
        val adapter = findForProfile(profile) ?: return ""
        return adapter.capabilities(linuxProfile(profile), payload(profile)).joinToString(" ") { it.value }
    }

    /** Why [capability] is not offered for the profile's game, when its adapter has a specific reason; otherwise null. */
    @JvmStatic
    fun unavailableReason(profile: GameProfiles.Effective?, capability: String): String? {
        val adapter = findForProfile(profile) ?: return null
        return adapter.unavailableReason(linuxProfile(profile), GameCapability(capability), payload(profile))
    }

    /** The game's settings file (through the profile's user-data links), or null when there is no adapter or it cannot be located. */
    @JvmStatic
    fun settingsFile(profile: GameProfiles.Effective?): File? {
        val root = profile?.rootHost ?: return null
        val links = profile.userData?.links ?: return null
        val adapter = findForProfile(profile) ?: return null
        val path = adapter.gameSettings()?.settingsFile(root.path, links) ?: return null
        return File(path)
    }

    /** The arguments to start the program with under an emulator; the options' own when the program is no known game. */
    @JvmStatic
    fun emulatedArguments(container: Container, program: File?, runsOnFex: Boolean, options: LinuxLaunchOptions): List<String> {
        val adapter = forLinuxProgram(program?.path) ?: return options.args
        return adapter.emulatedArguments(container, program, runsOnFex, options)
    }

    /** What the direct FEX bridge needs to start the Steam game [appId], when a game adapter knows it; null otherwise. */
    @JvmStatic
    fun steamBridgeGame(appId: String): SteamBridgeGame? =
        (registry.find(GameRef(ProgramRoutes.LINUX, steamAppId = appId)) as? SteamGameAdapter)?.steamBridgeGame()

    private fun linuxAdapters(): List<LinuxGameAdapter> = registry.all().filterIsInstance<LinuxGameAdapter>()

    /** FEX with the bionic runtime may run [program] from shared storage as it is: its game's adapter says so. */
    @JvmStatic
    fun runsOnFexFromSharedStorage(program: File?): Boolean {
        if (program == null) return false
        return forLinuxProgram(program.path)?.runsOnFexFromSharedStorage(program) == true
    }

    /**
     * The program a shortcut starts, for the question above: its absolute [path], or else the default program of a game found in [gameRoot]
     * (the first adapter that has one); null when there is none.
     */
    @JvmStatic
    fun sharedStorageProgram(path: String?, gameRoot: String): File? {
        if (path != null && path.startsWith("/")) return File(path)
        return linuxAdapters().firstNotNullOfOrNull { it.defaultProgram(gameRoot) }
    }

    /** The program to run instead of the guest [path] (the game's own UI program), possibly changing [options]; [path] itself for a game that has none. */
    @JvmStatic
    fun selectProgram(context: Context?, container: Container?, path: String, options: LinuxLaunchOptions): String {
        val host = LinuxSession.hostFile(context, container, path)
        val adapter = forLinuxProgram(host?.path) ?: return path
        return adapter.selectProgram(context!!, container!!, path, options)
    }

    /** The [command] runs a program a game's adapter swapped in, which needs another runtime than the container's. */
    @JvmStatic
    fun usesAlternateRuntime(command: Array<String>): Boolean = linuxAdapters().any { it.usesAlternateRuntime(command) }

    /** The container with the runtime the swapped-in program of [command] needs; [container] itself when no adapter swapped one in. */
    @JvmStatic
    fun alternateRuntime(command: Array<String>, container: Container): Container {
        val adapter = linuxAdapters().firstOrNull { it.usesAlternateRuntime(command) } ?: return container
        return adapter.alternateRuntime(container)
    }

    /** The shortcut chose the shader profile of the profile's game. */
    @JvmStatic
    fun wantsShaderProfile(profile: GameProfiles.Effective?, shortcut: Shortcut): Boolean {
        val adapter = findForProfile(profile) as? LinuxGameAdapter ?: return false
        return adapter.wantsShaderProfile(shortcut)
    }

    /** The staged user-data folder with the profile's game's shader profile, or null to keep the stock one. */
    @JvmStatic
    fun resolveShaderProfile(context: Context, profile: GameProfiles.Effective, executable: File?, driverId: String?, stockProfile: File): File? {
        val adapter = findForProfile(profile) as? LinuxGameAdapter ?: return null
        return adapter.resolveShaderProfile(context, profile, executable, driverId, stockProfile)
    }

    /** The game's lighting quality from its own settings file, or null when the settings cannot be read. */
    @JvmStatic
    fun lightingQuality(profile: GameProfiles.Effective?): String? {
        val file = settingsFile(profile) ?: return null
        if (!file.isFile || file.length() > (1 shl 20)) return null
        val text = FileUtils.readString(file) ?: return null
        return findForProfile(profile)?.gameSettings()?.lightingQuality(text)
    }

    /**
     * Writes the settings the temporal upscaler needs into the game's own settings file. Nothing happens when the game has no settings file
     * location or nothing to change.
     * @throws IOException when the game has not written its settings yet or the file cannot be replaced
     * @throws IllegalArgumentException when the settings cannot be read
     */
    @JvmStatic
    @Throws(IOException::class)
    fun writeUpscalerSettings(profile: GameProfiles.Effective?, width: Int, height: Int, antialias: String, shadows: String) {
        val file = settingsFile(profile) ?: return
        if (!file.isFile) throw IOException("the game has not written its settings yet")
        val text = FileUtils.readString(file) ?: throw IOException("cannot read $file")
        val changed = findForProfile(profile)?.gameSettings()?.withUpscalerSettings(text, width, height, antialias, shadows) ?: return
        val tmp = File(file.parentFile, file.name + ".skytmp")
        if (!FileUtils.writeString(tmp, changed)) throw IOException("cannot write $tmp")
        if (!tmp.renameTo(file)) throw IOException("cannot replace $file")
    }

    /** Every setting the games add to the shortcut editor. */
    @JvmStatic
    fun shortcutSettings(): List<ShortcutSetting> = linuxAdapters().flatMap { it.shortcutSettings() }

    /** Whether the device can use [setting] (the adapter that declared it decides). */
    @JvmStatic
    fun deviceSupports(setting: ShortcutSetting, context: Context): Boolean =
        linuxAdapters().firstOrNull { setting in it.shortcutSettings() }?.deviceSupports(setting, context) ?: false

    /** Whether the editor shows [setting] for the profile's game now. */
    @JvmStatic
    fun offers(setting: ShortcutSetting, profile: GameProfiles.Effective?, prootEnabled: Boolean, arguments: List<String>): Boolean {
        val adapter = findForProfile(profile) as? LinuxGameAdapter ?: return false
        return setting in adapter.shortcutSettings() && adapter.offers(setting, profile, prootEnabled, arguments)
    }

    /** The extras the preset of the registry game [gameId] on [platform] keeps over the game's generic defaults. */
    @JvmStatic
    fun presetExtrasKept(platform: PlatformId, gameId: String?): List<String> {
        val id = gameId?.let { runCatching { GameId(it) }.getOrNull() } ?: return emptyList()
        val adapter = registry.find(GameRef(platform, id)) as? LinuxGameAdapter ?: return emptyList()
        return adapter.presetExtrasKept(GameRef(platform, id))
    }

    private fun findForProfile(profile: GameProfiles.Effective?): GameAdapter? {
        if (profile?.profile == null) return null
        return registry.find(linuxProfile(profile))
    }
}
