package com.skynetemu.app.launch.linux

import java.io.File

/**
 * What a game's direct program command says, read for the companions that run beside the game (BeamMP's launcher, BeamNG.Earth's server):
 * which program it starts and which user folder the game is given. Pure.
 */
object GameLaunchCommand {
    /** The argument BeamNG takes its user folder from. */
    private const val USER_PATH_ARGUMENT = "-userpath"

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
