package com.skynetemu.app.games

import android.content.Context
import com.skynetemu.app.launch.linux.SteamBridgeGame
import com.skynetemu.app.routing.ProgramRoutes
import com.skynetemu.core.api.PlatformId
import com.skynetemu.core.api.games.GameAdapter
import com.skynetemu.core.api.games.GameAdapterRegistry
import com.skynetemu.core.api.games.GameRef
import com.skynetemu.core.api.routing.GameId
import com.skynetemu.games.beamng.BeamNgAdapter
import com.skynetemu.games.alienisolation.AlienIsolationAdapter
import com.skynetemu.games.ets2.EuroTruckSimulator2Adapter
import com.skynetemu.games.cs2.Cs2Adapter
import com.skynetemu.games.css.CounterStrikeSourceAdapter
import com.skynetemu.games.tombraider2013.TombRaider2013Adapter
import com.skynetemu.games.detroit.DetroitAdapter
import com.skynetemu.games.dide.DideAdapter
import com.skynetemu.games.metroexodus.MetroExodusAdapter
import com.skynetemu.games.riseofthetombraider.RiseOfTheTombRaiderAdapter
import com.skynetemu.games.shadowofthetombraider.ShadowOfTheTombRaiderAdapter
import com.winlator.cmod.container.Container
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.linux.LinuxLaunchOptions
import com.winlator.cmod.linux.LinuxSession
import java.io.File

/**
 * The games the app knows and the one place shared code asks about them. Nothing outside the adapters checks for a game by name.
 * Java callers use the static functions.
 */
object GameAdapters {
    @JvmField
    val registry = GameAdapterRegistry(
        listOf(
            BeamNgAdapter, Cs2Adapter, RiseOfTheTombRaiderAdapter, ShadowOfTheTombRaiderAdapter, AlienIsolationAdapter, DideAdapter,
            MetroExodusAdapter, EuroTruckSimulator2Adapter, CounterStrikeSourceAdapter, TombRaider2013Adapter, DetroitAdapter,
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

    /** The Linux adapter for a program, or null when the program is no known game. */
    @JvmStatic
    fun forLinuxProgram(program: String?): LinuxGameAdapter? = registry.find(linuxProgram(program)) as? LinuxGameAdapter

    /** The Windows adapter for the game whose executable is [program], or null when it is no known game. */
    @JvmStatic
    fun forWindowsProgram(program: File?): WindowsGameAdapter? =
        if (program == null) null else registry.find(GameRef(ProgramRoutes.WINDOWS, program = program.path)) as? WindowsGameAdapter

    /** The folder a native ARM64 Windows [program] starts in: its own, unless its game says another. */
    @JvmStatic
    fun windowsWorkingFolder(program: File): File? = forWindowsProgram(program)?.windowsWorkingFolder(program) ?: program.parentFile

    /** The arguments to start a Windows game with, given the shortcut's own; those for a program that is no known game. */
    @JvmStatic
    fun windowsArguments(launch: WindowsGameLaunch, arguments: String): String =
        forWindowsProgram(launch.program)?.windowsArguments(launch, arguments) ?: arguments

    /** Puts in place what a Windows game needs to start with [arguments]; returns the arguments to start with. Off the main thread. */
    @JvmStatic
    fun prepareWindowsStart(launch: WindowsGameLaunch, arguments: String, screen: WindowsGameLaunch.Screen): String =
        forWindowsProgram(launch.program)?.prepareWindowsStart(launch, arguments, screen) ?: arguments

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

    /**
     * The game a Steam game's adapter describes, in whatever folder it lies: [entry] is its program or its start script. With the game's folder; null when no adapter
     * knows it.
     */
    fun gameAt(entry: File): Pair<SteamBridgeGame, File>? {
        val path = entry.absolutePath
        for (adapter in registry.all().filterIsInstance<SteamGameAdapter>()) {
            val game = adapter.steamBridgeGame()
            for (relative in listOfNotNull(game.executable, game.script)) {
                if (!path.endsWith("/$relative")) continue
                val root = File(path.removeSuffix("/$relative"))
                if (File(root, game.executable).isFile) return game to root
            }
        }
        return null
    }

    private fun linuxAdapters(): List<LinuxGameAdapter> = registry.all().filterIsInstance<LinuxGameAdapter>()

    /**
     * The program a shortcut starts: its absolute [path], or else the default program of a game found in [gameRoot]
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

    /** Every setting the games add to the shortcut editor. */
    @JvmStatic
    fun shortcutSettings(): List<ShortcutSetting> = linuxAdapters().flatMap { it.shortcutSettings() }

    /** Whether the device can use [setting] (the adapter that declared it decides). */
    @JvmStatic
    fun deviceSupports(setting: ShortcutSetting, context: Context): Boolean =
        linuxAdapters().firstOrNull { setting in it.shortcutSettings() }?.deviceSupports(setting, context) ?: false

    /** Whether the editor shows [setting] for the profile's game now. */
    @JvmStatic
    fun offers(setting: ShortcutSetting, profile: GameProfiles.Effective?, arguments: List<String>): Boolean {
        val adapter = findForProfile(profile) as? LinuxGameAdapter ?: return false
        return setting in adapter.shortcutSettings() && adapter.offers(setting, profile, arguments)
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
