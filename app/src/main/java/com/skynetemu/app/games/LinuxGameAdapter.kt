package com.skynetemu.app.games

import android.content.Context
import com.skynetemu.core.api.games.GameAdapter
import com.skynetemu.core.api.games.GameRef
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.linux.LinuxLaunchOptions
import java.io.File

/**
 * What the edge of a lifted launch found out about the files around the program, as plain facts for the pure planner: the game's x86-64
 * twin of a translated build (its `BinLinux` folder, and the same executable in it) exists.
 */
data class LiftedFacts(val twinFolderExists: Boolean, val twinExecutableExists: Boolean) {
    companion object {
        val NONE = LiftedFacts(false, false)
    }
}

/**
 * A choice the shortcut editor offers for a game (a drop-down of the game's own settings). [stored] are the values written to the shortcut;
 * any other value is removed from it, so the default leaves no extra behind.
 */
class ShortcutSetting(
    val extra: String,
    val title: String,
    val default: String,
    val choices: Map<String, String>,
    val stored: Set<String>,
    val note: String,
)

/**
 * What a game's adapter says about starting the game's multiplayer companion (BeamNG: the BeamMP launcher) for one program, from the program
 * and the game's files as they are.
 */
sealed interface MultiplayerSupport {
    /** The game has no multiplayer companion: the editor shows nothing for it. */
    object NotOffered : MultiplayerSupport

    /** The companion cannot run for this program or version; [reason] is the one line the editor shows beside the disabled switch. */
    data class Unavailable(val reason: String) : MultiplayerSupport

    /** The companion can run; [gameRoot] is the game's folder (what the companion is pointed at). */
    data class Available(val gameRoot: File) : MultiplayerSupport
}

/**
 * A game adapter for the Linux platform: the hooks that need the Linux session's own types (container, launch options, shortcut), which the
 * platform-neutral [GameAdapter] cannot name. Every hook has a default that changes nothing. A few hooks are asked for the game's other
 * platforms too (by [GameRef]); they say so.
 */
interface LinuxGameAdapter : GameAdapter {
    /**
     * The arguments to start [program] with, given the launch options; [runsOnFex] says the session runs it through FEX. May write files
     * the game reads (an extension). The default is the options' own arguments.
     */
    fun emulatedArguments(container: Container, program: File?, runsOnFex: Boolean, options: LinuxLaunchOptions): List<String> = options.args

    // ---- lifted (statically translated) program on Android's C library -----------------------------------------------------

    /** The files around a lifted [program] the planner needs to know about (read at the edge, once). */
    fun liftedFacts(program: File): LiftedFacts = LiftedFacts.NONE

    /**
     * IMPURE: puts the game's own UI extension in place before a lifted launch of [program] with [arguments]. Returns whether it is in place,
     * or null when nothing was attempted.
     */
    fun prepareLifted(context: Context, program: File, arguments: List<String>): Boolean? = null

    /** The arguments to add to a lifted launch whose arguments so far are [current]; [extensionInstalled] is what [prepareLifted] returned. */
    fun liftedArguments(current: List<String>, extensionInstalled: Boolean?): List<String> = emptyList()

    /** The folder a lifted [program] starts in, or null for the program's own folder. */
    fun liftedWorkingFolder(program: String, facts: LiftedFacts): String? = null

    /** What the program answers for `/proc/self/exe` (`SKY_EXE_PATH`), or null for the program's own path. */
    fun liftedExecutablePath(program: String, facts: LiftedFacts): String? = null

    // ---- working folder and shared storage ---------------------------------------------------------------------------------

    /** The program starts in the game's root (the container's `gameRoot`, or the folder above its own) instead of its own folder. */
    fun runsFromGameRoot(program: File): Boolean = false

    /** The text of the failure when the game root of a program is not a folder. */
    fun gameRootUnavailable(gameRoot: String): String = "Game data root is unavailable: $gameRoot"

    /** The program of this game in a game folder [gameRoot] (as the shortcut names it), for a shortcut that gives no path; null when there is none. */
    fun defaultProgram(gameRoot: String): File? = null

    /** FEX with the bionic runtime may run this x86-64 [program] from shared storage as it is (no import, no PRoot). */
    fun runsOnFexFromSharedStorage(program: File): Boolean = false

    // ---- the game's own UI program -------------------------------------------------------------------------------------------

    /** The program to run instead of [path] (a guest path), possibly changing [options]; [path] when this launch needs no swap. */
    fun selectProgram(context: Context, container: Container, path: String, options: LinuxLaunchOptions): String = path

    /** The command runs the program [selectProgram] chose, which needs another runtime than the container's. */
    fun usesAlternateRuntime(command: Array<String>): Boolean = false

    /** The container with the runtime the swapped program needs. */
    fun alternateRuntime(container: Container): Container = container

    // ---- multiplayer companion --------------------------------------------------------------------------------------------------

    /** Whether the game's multiplayer companion can run beside [program] (reads the game's files: call off the UI thread). */
    fun multiplayerSupport(context: Context, program: File): MultiplayerSupport = MultiplayerSupport.NotOffered

    /**
     * Whether the game's streamed real-world map (BeamNG.Earth) can run beside [program]: the same answer type as [multiplayerSupport]
     * ([MultiplayerSupport.Available] carries the game's folder). Reads the game's files: call off the UI thread.
     */
    fun streamedWorldSupport(context: Context, program: File): MultiplayerSupport = MultiplayerSupport.NotOffered

    // ---- settings, shaders, editor ----------------------------------------------------------------------------------------------

    /** The settings this game adds to the shortcut editor, shown or not. */
    fun shortcutSettings(): List<ShortcutSetting> = emptyList()

    /** Whether the device can use [setting] (asked once per editor). */
    fun deviceSupports(setting: ShortcutSetting, context: Context): Boolean = true

    /** Whether the editor shows [setting] now: the game's [profile] (and version), whether PRoot is on, the launch [arguments]. */
    fun offers(setting: ShortcutSetting, profile: GameProfiles.Effective?, arguments: List<String>): Boolean = false

    /** Extras of a created container that the preset keeps over the game's generic defaults; asked for any platform of the game. */
    fun presetExtrasKept(ref: GameRef): List<String> = emptyList()
}
