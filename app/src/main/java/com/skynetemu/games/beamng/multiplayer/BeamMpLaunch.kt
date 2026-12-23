package com.skynetemu.games.beamng.multiplayer

import android.content.Context
import android.util.Log
import com.skynetemu.app.games.CompanionOutcome
import com.skynetemu.app.games.GameLaunchFacts
import com.skynetemu.app.launch.linux.GameLaunchCommand
import com.skynetemu.app.launch.sidecar.SidecarComponent
import com.skynetemu.core.api.features.Support
import com.skynetemu.games.beamng.BeamNgAdapter
import com.skynetemu.games.beamng.BeamNgSupport
import com.winlator.cmod.container.Container
import com.winlator.cmod.core.FileUtils
import com.winlator.cmod.core.GameFolder
import com.winlator.cmod.linux.LinuxEmulator
import com.winlator.cmod.xenvironment.ImageFs
import java.io.File
import java.io.IOException

/**
 * The edge of a BeamMP launch: reads the facts the pure planner needs (the program, the game's folder and user folder, the staged launcher and
 * the CA file) and hands back the component that runs it. The game-feature host calls it only for a shortcut whose switch is on.
 */
object BeamMpLaunch {
    private const val TAG = "BeamMp"
    private const val ASSET = "linux/beammp/" + BeamMpSidecarPlanner.BINARY_NAME
    private const val FOLDER = "linux-beammp"

    /** A Linux session: the program and its arguments are the game's own; the user folder is the game's `-userpath`, or its default in the container's home. */
    @JvmStatic
    fun prepareLinux(facts: GameLaunchFacts): CompanionOutcome {
        val game = BeamNgAdapter.linuxMultiplayerSupport(facts.context, facts.program)
        val support = BeamMpRules.linuxSupport(game, LinuxEmulator.choice(facts.container))
        if (support is Support.Unsupported) return CompanionOutcome.Skipped(support.reason)
        val available = game as? BeamNgSupport.Available ?: return CompanionOutcome.Skipped("BeamMP is not available for this game.")
        val home = facts.container.linuxHomeDir
        val userPath = GameLaunchCommand.userPath(facts.program, facts.arguments, home, File(home, ".local/share/BeamNG/BeamNG.drive"))
        return start(facts.context, facts.imageFs, available.gameRoot, userPath)
    }

    /**
     * The Windows counterpart, for a session that runs BeamNG in Wine. The launcher is the same Android program; only the game and its user folder
     * are found differently. The facts' arguments are the game's final arguments (the profile's `-userpath` included).
     */
    @JvmStatic
    fun prepareWindows(facts: GameLaunchFacts): CompanionOutcome {
        val available = when (val game = BeamNgAdapter.windowsMultiplayerSupport(facts.context, facts.program)) {
            is BeamNgSupport.Available -> game
            is BeamNgSupport.Unavailable -> return CompanionOutcome.Skipped(game.reason)
            BeamNgSupport.NotOffered -> return CompanionOutcome.Skipped("This program is not a game BeamMP supports.")
        }
        val userPath = windowsUserPath(facts.imageFs, facts.container, facts.arguments)
            ?: return CompanionOutcome.Skipped("The game's user folder is not known (the game profile sets it with -userpath).")
        return start(facts.context, facts.imageFs, available.gameRoot, userPath)
    }

    /** The host folder of the `-userpath` a Windows game is started with (a Windows path of the container's drives), or null when it has none. */
    private fun windowsUserPath(imageFs: ImageFs, container: Container, arguments: List<String>): File? {
        val at = arguments.indexOf(BeamMpRules.USER_PATH_ARGUMENT)
        if (at < 0 || at + 1 >= arguments.size) return null
        val host = GameFolder.unixExePath(imageFs, container, "\"" + arguments[at + 1] + "\"") ?: return null
        return File(host)
    }

    /** Stages the launcher and builds its plan for the game folder [gameRoot] and the game's user folder [userPath]. */
    private fun start(context: Context, imageFs: ImageFs, gameRoot: File, userPath: File): CompanionOutcome {
        val files = File(context.filesDir, FOLDER)
        val binary = try {
            stage(context, files)
        } catch (e: IOException) {
            return CompanionOutcome.Failed("The BeamMP launcher is not part of this build of the app: " + e.message)
        }
        val caFile = File(imageFs.rootDir, "usr/etc/tls/cert.pem")
        if (!caFile.isFile) return CompanionOutcome.Failed("The BeamMP launcher needs the app's certificate file, which is missing: " + caFile.path)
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
        return CompanionOutcome.Run(SidecarComponent(plan, File(files, "Launcher.log")))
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
