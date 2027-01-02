package com.winlator.cmod.linux

import android.content.Context
import android.os.Environment
import android.util.Log
import com.skynetemu.app.games.GameAdapters
import com.skynetemu.app.launch.PlanExecutor
import com.skynetemu.app.launch.linux.SteamBridgeFinishPlanner
import com.skynetemu.app.launch.linux.SteamBridgeGames
import com.skynetemu.app.launch.linux.SteamBridgeInputs
import com.skynetemu.app.launch.linux.SteamBridgeLaunchFacts
import com.skynetemu.app.launch.linux.SteamBridgePlanner
import com.skynetemu.app.launch.linux.SteamBridgeVariant
import com.winlator.cmod.container.Container
import com.winlator.cmod.core.ExecutableKind
import com.winlator.cmod.core.FileUtils
import com.winlator.cmod.inputcontrols.NativeInputTransport
import com.winlator.cmod.xenvironment.ImageFs
import java.io.File
import java.io.IOException
import org.json.JSONException

/**
 * An x86 Linux game from a folder of the person's own (not installed by Steam). It gets what the same game gets when Steam installed it: the libraries, fixes, start
 * folder and variables of its adapter, or for a game no adapter knows what its files say it needs. Nothing of Steam runs, and no account is used.
 */
object LinuxOwnGame {
    private const val TAG = "LinuxOwnGame"

    /** In a direct command's variables: the start script the person chose, whose program runs. Taken out before the game starts. */
    const val ENTRY = "SKY_OWN_GAME_ENTRY"

    /** The path, as the container names it, of the x86 program that the start script [path] ([file] on the device) starts; null for anything else. */
    @JvmStatic
    fun programOf(path: String, file: File?): String? {
        if (file == null || ExecutableKind.of(file) != ExecutableKind.LINUX_SCRIPT) return null
        val known = GameAdapters.gameAt(file)
        val program = (if (known != null) File(known.second, known.first.executable) else SteamBridgeGames.program(file)) ?: return null
        if (GameAdapters.forLinuxProgram(program.path) != null) return null
        val root = file.absoluteFile.parentFile!!.path + "/"
        return if (program.absolutePath.startsWith(root)) path.substringBeforeLast('/') + "/" + program.absolutePath.removePrefix(root) else null
    }

    /** A direct command taken apart; null when it is none. */
    private class Direct(context: Context, container: Container, command: Array<String>) {
        private val at = LinuxFexBionicSession.validateDirectCommand(command)
        private val first = at + 5
        private val count = command[at + 3].toInt()
        private val variables = command.toList().subList(first, first + count).associate { it.substringBefore('=') to it.substringAfter('=') }
        val program: File? = LinuxSession.hostFile(context, container, command[at + 1])
        val entry: File? = variables[ENTRY]?.let { LinuxSession.hostFile(context, container, it) } ?: program
        val environment = variables - ENTRY
        val arguments = command.toList().subList(first + count, command.size)
    }

    private fun direct(context: Context, container: Container, command: Array<String>): Direct? {
        if (LinuxSession.STEAM_MARKER in command || "bannerlator-run" !in command) return null
        // (a refusal has the marker word and nothing of a program; a command with a wrapper has its own way)
        val direct = try { Direct(context, container, command) } catch (e: IOException) { return null }
        val program = direct.program ?: return null
        val machine = LinuxSession.elfMachine(program)
        if (machine != 62 && machine != 3 || GameAdapters.forLinuxProgram(program.path) != null) return null
        return direct
    }

    /** Fetches Valve's old libraries when the game needs them and the device has none. Blocking. A game that can do without them starts without. */
    @JvmStatic
    fun prepare(context: Context, container: Container, command: Array<String>, status: (String) -> Unit) {
        val direct = direct(context, container, command) ?: return
        if (LinuxScout.find(context, container) != null) return
        val rootfs = LinuxRootfs.resolve(context, container) ?: LinuxRootfs.list(context).firstOrNull() ?: return
        if (!SteamBridgeGames.needsScout(direct.entry!!, rootfs.dir)) return
        try {
            LinuxScout.install(context, status)
        } catch (e: IOException) {
            Log.w(TAG, "The old Linux libraries could not be installed", e)
            com.winlator.cmod.telemetry.ErrorReporter.report("linux_scout", e)
        }
        status(context.getString(com.winlator.cmod.R.string.starting_up))
    }

    /** The launch of such a game; null for every other program (a game with an adapter of its own for Linux programs among them). */
    @JvmStatic
    @Throws(IOException::class, JSONException::class)
    fun build(
        context: Context, imageFs: ImageFs, container: Container, command: Array<String>, guestEnv: List<String>, home: File,
    ): LinuxSession.Launch? {
        val direct = direct(context, container, command) ?: return null
        val rootfs = LinuxRootfs.resolve(context, container) ?: LinuxRootfs.list(context).firstOrNull() ?: return null
        val scout = LinuxScout.find(context, container) ?: File(context.filesDir, "linux-scout/none")
        val own = SteamBridgeGames.own(direct.entry!!, rootfs.dir, scout) ?: return null
        val game = own.game
        Log.i(TAG, "${own.root}: $game")
        val present = game.legacyLibraries.map { File(scout, it) }.filter { it.isFile }.map { it.path }.toSet()
        if (present.size < game.legacyLibraries.size)
            throw IOException("This game needs old Linux libraries that could not be downloaded. Connect to the internet and start it again.")

        val variant = LinuxDirectFexBridge.variant(container)
        fun asset(name: String) = LinuxSession.stageAsset(context, "linux-shim", name)?.path ?: throw IOException("Cannot stage the library $name")
        val assets = (game.hostPreloads + SteamBridgePlanner.requiredAssets(variant, game, true)).associateWith(::asset)
        val directory = File(context.filesDir, "linux-session/own-game")
        // What the game before left: the links to its old libraries, and its scratch files.
        for (name in listOf("legacy", "tmp")) FileUtils.delete(File(directory, name))
        directory.mkdirs()
        val steam = File(home, ".local/share/Steam")
        val developer = File(Environment.getExternalStorageDirectory(), "Winlator/game-${game.appId}.env")
        val executable = File(own.root, game.executable).canonicalFile
        val prepared = SteamBridgePlanner.plan(
            SteamBridgeInputs(
                variant = variant, game = game, command = listOf(executable.path) + direct.arguments, overrides = direct.environment,
                sessionEnv = guestEnv.filter { it.indexOf('=') > 0 }.associate { it.substringBefore('=') to it.substringAfter('=') },
                extraEnvText = if (developer.isFile) developer.readText() else null, assets = assets, home = home.path, gameRoot = own.root.path,
                executable = executable.path, steam = steam.path, directory = directory.path, rt = "", filesDir = context.filesDir.path,
                imageFsRoot = imageFs.rootDir.path, sessionShmDir = null, rootfsDir = rootfs.dir.path, scoutPresent = present, realFilesInTheWay = emptySet(),
                sniper = LinuxDirectFexBridge.sniperFacts(game, steam, File(directory, "sniper-${game.appId}")), inputDir = LinuxSession.inputDir(context).path,
                inputProtocolV2 = NativeInputTransport.isEnabled(), ownFolder = true, scout = scout.path,
            ),
        )
        PlanExecutor.apply(prepared)
        for (name in SteamBridgePlanner.sniperFontsToStage(prepared))
            LinuxSession.stageAsset(context, "linux-session/own-game/sniper-${game.appId}", name, "linux/sniper-fontlibs/$name")
                ?: throw IOException("Cannot prepare the font library $name")

        val pairs = SteamBridgePlanner.environmentPairs(prepared)
        val arguments = prepared.arguments.toTypedArray()
        val launch = when (variant) {
            SteamBridgeVariant.BOX64_BIONIC -> LinuxBox64BionicDirect.build(context, imageFs, container, arguments, pairs, home, game.box64Binary) ?: return null
            SteamBridgeVariant.CROSS86_BIONIC -> LinuxCross86BionicDirect.build(context, imageFs, container, arguments, pairs, home, game.preloads.map(::asset))
            SteamBridgeVariant.FEX_BIONIC -> LinuxFexBionicDirect.buildSteam(
                context, imageFs, container, LinuxEmulator.resolve(context, container), rootfs, home, home, executable, prepared.arguments,
                prepared.childEnvironment, SteamBridgePlanner.libraryPath(prepared), prepared.childPreload,
                File(home, ".config/fex-emu/Config.json").readText(), null,
            )
        }
        val finished = SteamBridgeFinishPlanner.plan(
            SteamBridgeLaunchFacts(variant, game, own.root.path, launch.argv.toList(), launch.hostEnv.toList(), launch.workingDir?.path, launch.executionMode, container.cpuList),
        )
        return LinuxSession.Launch(
            finished.arguments.toTypedArray(), finished.environment.map { it.key + "=" + it.value }.toTypedArray(), finished.workingDirectory?.let { File(it) },
            finished.mode!!, launch.box64Build, LinuxDirectFexBridge.withHostPreloads(launch.venusHostEnv, game, assets),
        )
    }
}
