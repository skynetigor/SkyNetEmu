package com.skynetemu.app.platform

import android.content.Context
import android.util.Log
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.ContainerManager
import com.winlator.cmod.container.Shortcut
import com.skynetemu.app.steamlibrary.InstalledSteamGame
import com.skynetemu.app.steamlibrary.SteamCopies
import com.skynetemu.app.steamlibrary.SteamGameLibrary
import com.skynetemu.app.steamlibrary.SteamPlatforms
import com.skynetemu.app.steamlibrary.SteamUninstaller
import com.skynetemu.app.steamlibrary.SteamVersions
import com.winlator.cmod.linux.SteamPaths
import com.winlator.cmod.linux.LinuxSteamGames
import com.winlator.cmod.ui.addgame.WindowsGameInstaller
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The Steam games that Steam installed for Windows only (no Linux build) belong in a Windows container, not in the Linux one that runs
 * the Steam client: a Linux shortcut started through the client cannot run them. For each such game this makes a Windows shortcut for its
 * program (a shortcut of a Windows container, marked with [EXTRA_APP_ID] so it is made once), with the environment "Add game" would pick.
 * What the shortcut then does about Steam (the game may ask for a running Steam) is the shortcut's own business.
 */
object SteamWindowsGames {
    private const val TAG = "SteamWindowsGames"

    /** The Steam app id a Windows shortcut was made for; the shortcut of an installed Windows-only game carries it. */
    const val EXTRA_APP_ID = "steamAppId"

    private val running = AtomicBoolean(false)

    /** Copies (by [SteamCopies.key]) that are installed but could not get their shortcut, with the reason: their tile says so instead of the game being nowhere. */
    val problems = MutableStateFlow<Map<String, ShortcutProblem>>(emptyMap())

    /** Compared by content: the same problem found again is no news, and news reloads the Library, which looks for problems again. */
    data class ShortcutProblem(val appId: Long, val copyId: String, val title: String, val reason: String)

    /** Called (on the worker thread) after shortcuts were made or could not be, so an open Library can show them; null when nobody listens. */
    @Volatile
    @JvmStatic
    var onShortcutsMade: Runnable? = null

    /**
     * Starts, off the caller's thread, the setup of a Windows shortcut for each Windows-only game installed in [steam] that has none.
     * Each installed copy of a game has its own. Does nothing while an earlier call is still working, or when every such game already has its shortcut. Without a Linux
     * container ([steam] null) the games of the app's own library are looked at: a Windows game does not need one.
     */
    @JvmStatic
    fun sync(context: Context, steam: Container?) {
        if (steam != null && !steam.isLinux) return
        val app = context.applicationContext
        val candidates = LinuxSteamGames.copies(steam).filter { it.windowsOnly && it.appInstalled }
        if (candidates.isEmpty()) return
        val manager = ContainerManager(app)
        val missing = candidates.filter { shortcutOf(manager, it.appId, it.copyId) == null }
        if (missing.isEmpty() || !running.compareAndSet(false, true)) return
        Thread({
            try {
                var made = false
                val before = problems.value
                for (game in missing) {
                    val key = SteamCopies.key(game.appId.toLong(), game.copyId)
                    try {
                        val files = SteamUninstaller.find(SteamPaths.APP_LIBRARY, game.appId.toLong(), game.copyId) ?: continue
                        val desktop = make(app, files, "", SteamPlatforms.WINDOWS, shortcutName(game.title)) { Log.i(TAG, it) }
                        made = true
                        problems.value = problems.value - key
                        Log.i(TAG, "Made the Windows shortcut ${desktop.name} for the Steam game ${game.name} (${game.appId})")
                    } catch (e: IOException) {
                        Log.w(TAG, "Cannot make the Windows shortcut of ${game.name}: ${e.message}")
                        problems.value = problems.value + (key to ShortcutProblem(game.appId.toLong(), game.copyId, game.title, e.message.orEmpty()))
                    }
                }
                // Also a new reason why a game cannot be played is something to show.
                if (made || problems.value != before) onShortcutsMade?.run()
            } catch (e: RuntimeException) {
                Log.w(TAG, "Setting up Windows shortcuts failed", e)
            } finally {
                running.set(false)
            }
        }, "steam-windows-games").start()
    }

    /**
     * Makes the environment (when there is none yet) and the shortcut that runs an installed Steam game's Windows files on [platform] (Windows, or its native ARM64 program).
     * [program] is the program in the game's folder, "" to search for it. Blocks, and downloads what is missing.
     */
    @Throws(IOException::class)
    fun make(context: Context, game: InstalledSteamGame, program: String, platform: String, name: String, progress: (String) -> Unit): File {
        val exe = File(game.folder, program).takeIf { program.isNotEmpty() && it.isFile } ?: (if (platform == SteamPlatforms.WINDOWS) WindowsGameExe.find(game.folder) else null)
            ?: throw IOException("The game's program was not found in its files.")
        // Some games start without Steam by their registry profile: they do not need the sign-in then.
        val noSteam = SteamGameLibrary.settings(SteamVersions.profile(context, game.appId), game, platform)?.noSteam?.takeIf { it.enabled }
        val extras = LinkedHashMap<String, String>()
        extras[EXTRA_APP_ID] = game.appId.toString()
        extras["steamAppClient"] = if (noSteam == null) "1" else "0"
        if (game.copyId.isNotEmpty()) extras[SteamCopies.EXTRA] = game.copyId
        val result = WindowsGameInstaller.add(context, exe, name, extras, listOfNotNull(noSteam?.arg?.takeIf { it.isNotEmpty() }), progress)
        return result.desktop ?: throw IOException(result.failure ?: "The game's shortcut could not be made.")
    }

    /** The shortcut a Windows container has for this copy of a Steam game, or null. */
    @JvmStatic
    fun shortcutOf(manager: ContainerManager, appId: String, copyId: String = ""): File? {
        for (container in manager.wineContainers) {
            val files = container.desktopDir.listFiles { _, name -> name.endsWith(".desktop") } ?: continue
            for (file in files) {
                runCatching { Shortcut(container, file).let { if (it.getExtra(EXTRA_APP_ID) == appId && SteamCopies.of(it) == copyId) return file } }
            }
        }
        return null
    }

    /** A game's name as the name of a shortcut file: no character a file name cannot have, one space between words. */
    @JvmStatic
    fun shortcutName(gameName: String): String =
        gameName.replace(Regex("[\\\\/:*?\"<>|]"), " ").replace(Regex("\\s+"), " ").trim().ifEmpty { "Steam game" }
}

/** Picks a Steam game's program among the files of its folder. */
object WindowsGameExe {
    /** Helpers and installers that sit next to a game's program. */
    private val NOT_THE_GAME = Regex(
        "(?i)^(unins.*|uninstall.*|.*crash.*|breakpad.*|vc_?redist.*|vcredist.*|dxsetup.*|dotnet.*|oalinst.*|physx.*|.*setup.*|.*installer.*|" +
            "ue4prereq.*|.*prereq.*|cefprocess.*|.*webhelper.*|.*updater.*|.*benchmark.*|eac.*|easyanticheat.*)\\.exe$"
    )

    /** Folders that hold a game's installers and redistributables, not the game ("__Installer" of The Sims 4 has Touchup.exe, the biggest program near the top). */
    private val NOT_THE_GAME_FOLDER = Regex(
        "(?i)^(__installer|_?commonredist|_?redist.*|redistributables?|vcredist.*|dotnet.*|directx|dxsetup|prereq.*|installer|installers|support|__overlay)$"
    )

    /** The program to run: the biggest .exe in the folder (then one level down, then two) that is not a helper or an installer, in a folder that is not an installer's. Null when there is none. */
    @JvmStatic
    fun find(folder: File): File? {
        if (!folder.isDirectory) return null
        var level = listOf(folder)
        for (depth in 0..2) {
            val exes = level.flatMap { dir -> dir.listFiles()?.toList().orEmpty() }
                .filter { it.isFile && it.name.endsWith(".exe", ignoreCase = true) && !NOT_THE_GAME.matches(it.name) }
            exes.maxByOrNull { it.length() }?.let { return it }
            level = level.flatMap { dir -> dir.listFiles { f -> f.isDirectory && !NOT_THE_GAME_FOLDER.matches(f.name) }?.toList().orEmpty() }
            if (level.isEmpty()) break
        }
        return null
    }
}
