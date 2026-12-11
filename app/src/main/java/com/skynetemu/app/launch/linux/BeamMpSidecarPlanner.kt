package com.skynetemu.app.launch.linux

import java.io.File

/**
 * What the edge read for one BeamMP launcher start: where the staged launcher binary and its private folders are, the game folder,
 * the game's user folder and the CA file. Planning never looks at the device.
 */
data class BeamMpInputs(
    /** The staged launcher; its file name must be exactly [BeamMpSidecarPlanner.BINARY_NAME] (the launcher renames or relaunches itself otherwise). */
    val launcherBinary: String,
    /** The launcher's working folder (its `Launcher.cfg`, `Resources/` and, for an account, `key` go here). Private to the app. */
    val workDir: String,
    /** `HOME` of the launcher: a private folder (the app's user has no passwd entry or home). */
    val homeDir: String,
    /** The game's folder, the one that holds `integrity.json` (`BEAMMP_GAME_DIR`: no Steam library detection). */
    val gameRoot: String,
    /** The game's user folder, the value of the game's `-userpath` (the mod is installed into `current/mods` below it). */
    val userPath: String,
    /** The CA bundle the launcher's HTTPS clients use (`SSL_CERT_FILE`). */
    val caFile: String,
    val port: Int,
)

/**
 * The BeamMP launcher run as a sidecar of a BeamNG session: `--no-launch` (the app starts the game itself), the port the mod connects to
 * and the game's user folder, with the environment the patched launcher reads. Pure: see `BeamMpLaunch` for the edge and `Sidecar`
 * for the process.
 */
object BeamMpSidecarPlanner {
    const val BINARY_NAME = "BeamMP-Launcher"

    /** What the sidecar's messages say about the BeamMP launcher (the wording is the user-visible text of a launcher that fails). */
    val LABELS = SidecarLabels(
        name = "BeamMP launcher",
        tag = "BeamMp",
        startTimeoutMs = 60_000L,
        noListenHint = "It needs the network (it checks BeamMP's servers first).",
        portBusyHint = "Another BeamMP launcher may still be running (close it, or the game that started it) or another app listens on that port.",
        missingFileMessage = "The BeamMP launcher is running, but the BeamMP mod is not in the game's mods folder (%s).",
        stuckSignature = "Connection still alive terminating",
    )

    /** The argument BeamNG takes its user folder from. */
    private const val USER_PATH_ARGUMENT = "-userpath"

    @JvmStatic
    fun plan(i: BeamMpInputs): SidecarPlan {
        require(File(i.launcherBinary).name == BINARY_NAME) { "the launcher binary must be named $BINARY_NAME: ${i.launcherBinary}" }
        val command = listOf(
            i.launcherBinary, "--no-launch", "--port", i.port.toString(), "--user-path", i.userPath,
        )
        val environment = linkedMapOf(
            "BEAMMP_GAME_DIR" to i.gameRoot,
            "HOME" to i.homeDir,
            "SSL_CERT_FILE" to i.caFile,
        )
        val mod = File(i.userPath, "current/mods/multiplayer/beammp.zip").path
        return SidecarPlan(command, environment, i.workDir, listOf(i.workDir, i.homeDir), listOf(i.port, i.port + 1), listOf(mod), LABELS)
    }

    /**
     * The game's user folder named by a direct program command's arguments: the value after `-userpath`. A relative one is taken from the
     * program's folder (where the session starts it), and a container path ("/root/...") is in the container's home.
     * [defaultUserPath] is the game's own default when the arguments give none.
     */
    @JvmStatic
    fun userPath(program: File, arguments: List<String>, containerHome: File, defaultUserPath: File): File {
        for (i in 0 until arguments.size - 1) {
            if (arguments[i] != USER_PATH_ARGUMENT) continue
            val dir = File(arguments[i + 1])
            if (dir.path.startsWith("/root/")) return File(containerHome, dir.path.substring("/root/".length))
            return if (dir.isAbsolute) dir else File(program.parentFile, dir.path)
        }
        return defaultUserPath
    }

    /**
     * The words of a direct program command that are the program's own arguments, and the program (as the guest names it), or null when
     * [command] is not a direct launch (a Steam client or desktop session has no `bannerlator-run` entry). The layout is
     * `... bannerlator-run <program> <emulator> <variable count> <wrapper count> <variables> <wrapper words> <arguments>`.
     */
    @JvmStatic
    fun directProgram(command: Array<String>): Pair<String, List<String>>? {
        val at = command.indexOf("bannerlator-run")
        if (at < 0 || at + 4 >= command.size) return null
        val variables = command[at + 3].toIntOrNull() ?: return null
        val wrapper = command[at + 4].toIntOrNull() ?: return null
        val first = at + 5 + variables + wrapper
        if (variables < 0 || wrapper < 0 || first > command.size) return null
        return command[at + 1] to command.asList().subList(first, command.size)
    }
}
