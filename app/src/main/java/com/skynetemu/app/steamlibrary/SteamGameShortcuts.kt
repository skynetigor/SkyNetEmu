package com.skynetemu.app.steamlibrary

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.skynetemu.app.platform.SteamWindowsGames
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.contentdialog.ContentDialog
import com.winlator.cmod.linux.LinuxSession
import com.winlator.cmod.linux.SteamPaths
import java.io.File

/** What a shortcut of the library knows about Steam: which game it is, and whether the app installed it (then the app can delete it). */
object SteamGameShortcuts {
    /** The Steam app id of a Steam game's shortcut (a Linux one that starts through Steam, or a Windows one made for an installed game), or 0. */
    @JvmStatic
    fun appId(shortcut: Shortcut): Long {
        val text = if (shortcut.container.isLinux) {
            if (LinuxSession.isSteamGame(shortcut.path)) LinuxSession.steamAppId(shortcut.path) else null
        } else shortcut.getExtra(SteamWindowsGames.EXTRA_APP_ID).takeIf { it.isNotEmpty() }
        return text?.trim()?.toLongOrNull() ?: 0
    }

    /** The game behind the shortcut when the app installed it (in its own library), else null: such a game has a "Delete game files" button. */
    @JvmStatic
    fun installedByApp(shortcut: Shortcut): InstalledSteamGame? {
        val id = appId(shortcut)
        return if (id == 0L) null else SteamUninstaller.find(SteamPaths.APP_LIBRARY, id)
    }

    /**
     * Asks whether to delete the game, then deletes its files and its shortcut (off the main thread: a game is gigabytes) and calls [done] on the main thread
     * with whether it was deleted. Saves are not touched.
     */
    @JvmStatic
    fun confirmAndDelete(context: Context, shortcut: Shortcut, game: InstalledSteamGame, done: Runnable) {
        val size = game.folder.takeIf { it.exists() }?.let { folder -> folder.walkTopDown().filter { it.isFile }.sumOf { it.length() } } ?: 0
        val megabytes = size / (1024 * 1024)
        val amount = if (megabytes >= 1024) "%.1f GB".format(megabytes / 1024.0) else "$megabytes MB"
        ContentDialog.confirm(
            context,
            "Delete ${game.name}? Its game files ($amount) are removed from this device. Your saves and the shortcut's settings stay with the game's container, " +
                "and you can install the game again from the Steam tab.",
        ) {
            val app = context.applicationContext
            Thread({
                val result = SteamUninstaller.uninstall(SteamPaths.APP_LIBRARY, game.appId, SteamDownloads.activeAppId == game.appId && SteamDownloads.isRunning())
                if (result is UninstallResult.Done) {
                    val base = shortcut.file.path.substringBeforeLast('.')
                    shortcut.remove(app)
                    File("$base.lnk").delete()
                    File("$base.bat").delete()
                }
                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(app, if (result is UninstallResult.Done) "${game.name} deleted." else (result as UninstallResult.Refused).reason, Toast.LENGTH_LONG).show()
                    if (result is UninstallResult.Done) done.run()
                }
            }, "steam-delete").start()
        }
    }

    /** What [deleteAll] did: games deleted, bytes freed, and the games that could not be deleted (with the reason). */
    class DeleteAllResult(val deleted: Int, val freedBytes: Long, val failed: List<String>)

    /**
     * Deletes every game the app installed (see [SteamUninstaller.uninstall]) and the Windows shortcuts made for them (a Linux game's shortcut follows its manifest at the
     * next library sync). Blocking: call it off the main thread. Refuses while a download runs. Games of the Steam client are not touched.
     */
    @JvmStatic
    fun deleteAll(context: Context): DeleteAllResult {
        if (SteamDownloads.isRunning()) return DeleteAllResult(0, 0, listOf("A download is running. Cancel it first."))
        val app = context.applicationContext
        val manager = com.winlator.cmod.container.ContainerManager(app)
        var deleted = 0
        var freed = 0L
        val failed = ArrayList<String>()
        for (game in SteamUninstaller.all(SteamPaths.APP_LIBRARY)) {
            when (val result = SteamUninstaller.uninstall(SteamPaths.APP_LIBRARY, game.appId, false)) {
                is UninstallResult.Done -> {
                    deleted++
                    freed += result.freedBytes
                    SteamWindowsGames.shortcutOf(manager, game.appId.toString())?.let { file ->
                        val base = file.path.substringBeforeLast('.')
                        file.delete(); File("$base.lnk").delete(); File("$base.bat").delete()
                    }
                }
                is UninstallResult.Refused -> failed.add("${game.name}: ${result.reason}")
            }
        }
        return DeleteAllResult(deleted, freed, failed)
    }
}
