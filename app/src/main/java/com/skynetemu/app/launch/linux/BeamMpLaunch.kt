package com.skynetemu.app.launch.linux

import android.content.Context
import android.util.Log
import com.skynetemu.app.features.BeamMpFeature
import com.skynetemu.app.features.BeamMpFeatures
import com.skynetemu.app.games.GameAdapters
import com.skynetemu.app.games.MultiplayerSupport
import com.skynetemu.core.api.features.Support
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.core.FileUtils
import com.winlator.cmod.core.GameFolder
import com.winlator.cmod.linux.LinuxEmulator
import com.winlator.cmod.linux.LinuxSession
import com.winlator.cmod.xenvironment.ImageFs
import java.io.File
import java.io.IOException

/**
 * The edge of a BeamMP launch: decides whether a session starts the launcher, reads the facts the pure planner needs (the program, the game's
 * folder and user folder, the staged launcher and the CA file) and hands back the component that runs it. Nothing here touches a shortcut
 * that has the switch off: [prepare] returns [Outcome.Off] before it reads anything else.
 */
object BeamMpLaunch {
    private const val TAG = "BeamMp"
    private const val ASSET = "linux/beammp/" + BeamMpSidecarPlanner.BINARY_NAME
    private const val FOLDER = "linux-beammp"

    sealed interface Outcome {
        /** The shortcut has the switch off (or this is no program session): the launch is unchanged. */
        object Off : Outcome

        /** The switch is on but cannot apply now ([reason]): the game starts without the launcher. */
        data class Skipped(val reason: String) : Outcome

        /** Add [component] to the session before the game's own component. */
        class Run(val component: BeamMpSidecarComponent) : Outcome

        /** The launcher cannot be prepared: the game must not start. */
        data class Failed(val message: String) : Outcome
    }

    /**
     * @param container the container the session is built for (the shortcut's settings over the container's)
     * @param command the program command of the session ([LinuxSession.programCommand])
     */
    @JvmStatic
    fun prepare(context: Context, imageFs: ImageFs, container: Container, shortcut: Shortcut?, command: Array<String>): Outcome {
        if (!BeamMpFeatures.enabled(shortcut)) return Outcome.Off
        val direct = BeamMpSidecarPlanner.directProgram(command)
            ?: return Outcome.Skipped("This shortcut does not start the game as a program (a Steam game must be started without Steam).")
        val program = LinuxSession.hostFile(context, container, direct.first)
            ?: return Outcome.Skipped("The game's program could not be found.")
        val adapter = GameAdapters.forLinuxProgram(program.path) ?: return Outcome.Skipped("This program is not a game BeamMP supports.")
        val game = adapter.multiplayerSupport(context, program)
        val support = BeamMpFeatures.support(game, LinuxEmulator.choice(container))
        if (support is Support.Unsupported) return Outcome.Skipped(support.reason)
        val available = game as? MultiplayerSupport.Available ?: return Outcome.Skipped("BeamMP is not available for this game.")

        val userPath = BeamMpSidecarPlanner.userPath(
            program, direct.second, container.linuxHomeDir, File(container.linuxHomeDir, ".local/share/BeamNG/BeamNG.drive"),
        )
        return start(context, imageFs, available.gameRoot, userPath)
    }

    /**
     * The Windows counterpart of [prepare], for a session that runs BeamNG in Wine. The launcher is the same Android program; only the game
     * and its user folder are found differently. [program] is the shortcut's executable, [arguments] the game's final arguments (the
     * profile's `-userpath` included, as the session starts the game with them).
     */
    @JvmStatic
    fun prepareWindows(
        context: Context, imageFs: ImageFs, container: Container, shortcut: Shortcut?, program: File?, arguments: List<String>,
    ): Outcome {
        if (!BeamMpFeatures.enabled(shortcut)) return Outcome.Off
        if (program == null) return Outcome.Skipped("The game's program could not be found.")
        val available = when (val game = BeamMpFeatures.windowsGameSupport(context, program)) {
            is MultiplayerSupport.Available -> game
            is MultiplayerSupport.Unavailable -> return Outcome.Skipped(game.reason)
            MultiplayerSupport.NotOffered -> return Outcome.Skipped("This program is not a game BeamMP supports.")
        }
        val userPath = windowsUserPath(imageFs, container, arguments)
            ?: return Outcome.Skipped("The game's user folder is not known (the game profile sets it with -userpath).")
        return start(context, imageFs, available.gameRoot, userPath)
    }

    /** The host folder of the `-userpath` a Windows game is started with (a Windows path of the container's drives), or null when it has none. */
    private fun windowsUserPath(imageFs: ImageFs, container: Container, arguments: List<String>): File? {
        val at = arguments.indexOf(BeamMpFeatures.USER_PATH_ARGUMENT)
        if (at < 0 || at + 1 >= arguments.size) return null
        val host = GameFolder.unixExePath(imageFs, container, "\"" + arguments[at + 1] + "\"") ?: return null
        return File(host)
    }

    /** Stages the launcher and builds its plan for the game folder [gameRoot] and the game's user folder [userPath]. */
    private fun start(context: Context, imageFs: ImageFs, gameRoot: File, userPath: File): Outcome {
        val files = File(context.filesDir, FOLDER)
        val binary = try {
            stage(context, files)
        } catch (e: IOException) {
            return Outcome.Failed("The BeamMP launcher is not part of this build of the app: " + e.message)
        }
        val caFile = File(imageFs.rootDir, "usr/etc/tls/cert.pem")
        if (!caFile.isFile) return Outcome.Failed("The BeamMP launcher needs the app's certificate file, which is missing: " + caFile.path)
        val plan = BeamMpSidecarPlanner.plan(
            BeamMpInputs(
                launcherBinary = binary.path,
                workDir = File(files, "work").path,
                homeDir = File(files, "home").path,
                gameRoot = gameRoot.path,
                userPath = userPath.path,
                caFile = caFile.path,
                port = BeamMpFeature.PORT,
            )
        )
        Log.i(TAG, "BeamMP on: " + plan.command.joinToString(" ") + " game=" + gameRoot)
        return Outcome.Run(BeamMpSidecarComponent(plan, File(files, "Launcher.log")))
    }

    /** Copies the launcher out of the APK into the app's files (named exactly as the launcher expects) unless the same bytes are there. */
    @Throws(IOException::class)
    private fun stage(context: Context, folder: File): File {
        val file = File(folder, BeamMpSidecarPlanner.BINARY_NAME)
        val data = try {
            context.assets.open(ASSET).use { it.readBytes() }
        } catch (e: IOException) {
            throw IOException("asset $ASSET is missing", e)
        }
        if (!file.isFile || file.length() != data.size.toLong() || !file.readBytes().contentEquals(data)) {
            folder.mkdirs()
            val temp = File(folder, BeamMpSidecarPlanner.BINARY_NAME + ".tmp")
            temp.writeBytes(data)
            FileUtils.chmod(temp, 493)   // 0755
            if (!temp.renameTo(file)) throw IOException("cannot write " + file.path)
        }
        return file
    }
}
