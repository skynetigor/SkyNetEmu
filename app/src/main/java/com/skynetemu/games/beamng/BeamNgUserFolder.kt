package com.skynetemu.games.beamng

import com.skynetemu.app.games.GameLaunchFacts
import com.skynetemu.app.launch.linux.GameLaunchCommand
import com.winlator.cmod.container.Container
import com.winlator.cmod.core.GameFolder
import com.winlator.cmod.xenvironment.ImageFs
import java.io.File

/**
 * Where BeamNG.drive keeps its user data in a launch: the folder the game is given with `-userpath`. Linux and Windows launches find it in
 * different ways but it is the same folder either way, and everything a BeamNG feature installs or removes goes through here, so a feature
 * that starts a companion and a feature that retires one can never disagree about the folder.
 */
object BeamNgUserFolder {
    /** The game argument that names the user folder. */
    const val ARGUMENT = "-userpath"

    /** The game's own default on Linux when the launch gives no `-userpath`. */
    private const val LINUX_DEFAULT = ".local/share/BeamNG/BeamNG.drive"

    /** The Linux launch's user folder: the value after `-userpath` of the game's command, or the game's default in the container's home. */
    @JvmStatic
    fun linux(facts: GameLaunchFacts): File {
        val home = facts.container.linuxHomeDir
        return GameLaunchCommand.userPath(facts.program, facts.arguments, home, File(home, LINUX_DEFAULT))
    }

    /** The Windows launch's user folder (the host folder of the Windows path after `-userpath`), or null when the game is started without one. */
    @JvmStatic
    fun windows(facts: GameLaunchFacts): File? = windows(facts.imageFs, facts.container, facts.arguments)

    /** The host folder of the `-userpath` a Windows game is started with (a Windows path of the container's drives), or null when it has none. */
    @JvmStatic
    fun windows(imageFs: ImageFs, container: Container, arguments: List<String>): File? {
        val at = arguments.indexOf(ARGUMENT)
        if (at < 0 || at + 1 >= arguments.size) return null
        return GameFolder.unixExePath(imageFs, container, "\"" + arguments[at + 1] + "\"")?.let { File(it) }
    }

    /** The folder the game reads its mods and settings from. */
    @JvmStatic
    fun current(userPath: File): File = File(userPath, "current")
}
