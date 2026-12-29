package com.skynetemu.app.steamlibrary

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.skynetemu.app.platform.SteamWindowsGames
import com.winlator.cmod.container.Shortcut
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
        return if (id == 0L) null else SteamUninstaller.find(SteamPaths.APP_LIBRARY, id, SteamCopies.of(shortcut))
    }

    /** The shortcut of one copy of a game, or null while it has none. Reads every shortcut: off the main thread when there are many. */
    fun find(context: Context, appId: Long, copyId: String): Shortcut? =
        com.winlator.cmod.container.ContainerManager(context).loadShortcuts().filterNotNull().firstOrNull { it.file != null && appId(it) == appId && SteamCopies.of(it) == copyId }

    /** Starts the game of a shortcut, as its tile in the Library does. */
    fun launch(activity: android.app.Activity, shortcut: Shortcut) {
        shortcut.putExtra("lastRunAt", System.currentTimeMillis().toString())
        shortcut.saveData()
        activity.startActivity(
            android.content.Intent(activity, com.winlator.cmod.XServerDisplayActivity::class.java)
                .putExtra("container_id", shortcut.container.id).putExtra("shortcut_path", shortcut.file.path).putExtra("shortcut_name", shortcut.name)
                .putExtra("disableXinput", shortcut.getExtra("disableXinput", "0")).putExtra("native_rendering", shortcut.rendererNative))
    }

    /** Files in the game's folder that did not come from Steam (saves, settings, mods): deleting the folder deletes them too. Empty when that cannot be told. */
    fun ownFiles(game: InstalledSteamGame): List<File> {
        val fromSteam = HashSet<String>()
        val folder = File(game.folder, ".DepotDownloader")
        for ((depot, manifest) in game.manifests) {
            val file = File(folder, "${depot}_$manifest.manifest")
            if (!file.isFile) continue
            val read = try { `in`.dragonbra.javasteam.types.DepotManifest.loadFromFile(file.path) } catch (e: Exception) { null } ?: return emptyList()
            for (entry in read.files) fromSteam.add(entry.fileName.replace('\\', '/').lowercase())
        }
        if (fromSteam.isEmpty()) return emptyList()
        return game.folder.walkTopDown().onEnter { it.name != ".DepotDownloader" }
            .filter { it.isFile && it.length() > 0 && it.relativeTo(game.folder).path.lowercase() !in fromSteam }.toList()
    }

    /**
     * Asks whether to delete this copy of the game, then deletes its files and its shortcut (off the main thread: a game is gigabytes) and calls [done] on the main thread.
     * [shortcut] is null for a copy that has none. Files of the game's own in its folder (some games save there) are named in the question and can be kept.
     */
    @JvmStatic
    fun confirmAndDelete(context: Context, shortcut: Shortcut?, game: InstalledSteamGame, done: Runnable) {
        val main = Handler(Looper.getMainLooper())
        Toast.makeText(context, "Looking at the game's files…", Toast.LENGTH_SHORT).show()
        Thread({
            val size = game.folder.takeIf { it.exists() }?.let { folder -> folder.walkTopDown().filter { it.isFile }.sumOf { it.length() } } ?: 0
            val own = ownFiles(game)
            main.post { ask(context, shortcut, game, size, own, done) }
        }, "steam-delete-size").start()
    }

    private fun ask(context: Context, shortcut: Shortcut?, game: InstalledSteamGame, size: Long, own: List<File>, done: Runnable) {
        if ((context as? android.app.Activity)?.isFinishing == true) return
        val amount = com.skynetemu.app.downloads.DownloadFormat.size(size)
        val others = SteamUninstaller.copies(SteamPaths.APP_LIBRARY, game.appId).size > 1
        val builder = android.app.AlertDialog.Builder(context)
            .setTitle("Delete ${game.title}?")
            .setMessage(
                "Its game files ($amount) are removed from this device." + (if (others) " The other installed versions of the game stay." else "") +
                    " Saves outside the game's folder stay, and you can install it again from the Steam tab." +
                    if (own.isEmpty()) "" else "\n\nThis game has files of its own in its folder, which can be saves, settings or mods (${own.size} " +
                        (if (own.size == 1) "file" else "files") + ", ${com.skynetemu.app.downloads.DownloadFormat.size(own.sumOf { it.length() })}).",
            )
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(if (own.isEmpty()) "Delete" else "Delete everything") { _, _ -> delete(context, shortcut, game, emptyList(), done) }
        if (own.isNotEmpty()) builder.setNeutralButton("Keep those files") { _, _ -> delete(context, shortcut, game, own, done) }
        builder.show()
    }

    /** Where files a person kept go when their game is deleted. */
    private fun keptFolder(game: InstalledSteamGame) =
        File(SteamPaths.APP_LIBRARY.parentFile, "KeptFiles/" + SteamWindowsGames.shortcutName(game.title))

    private fun delete(context: Context, shortcut: Shortcut?, game: InstalledSteamGame, keep: List<File>, done: Runnable) {
        val app = context.applicationContext
        Thread({
            val target = keptFolder(game)
            val problem = try {
                for (file in keep) file.copyTo(File(target, file.relativeTo(game.folder).path), overwrite = true)
                null
            } catch (e: java.io.IOException) { "The files could not be kept, so nothing was deleted: ${e.message}" }
            val result = if (problem != null) UninstallResult.Refused(problem)
                else SteamUninstaller.uninstall(SteamPaths.APP_LIBRARY, game.appId, SteamDownloads.exists(game.appId, game.copyId), game.copyId)
            if (result is UninstallResult.Done) {
                shortcut?.let { removeShortcut(app, it) }
                com.skynetemu.app.downloads.DownloadCenter.remove(SteamDownloads.id(game.appId, game.copyId))
            }
            Handler(Looper.getMainLooper()).post {
                val text = if (result is UninstallResult.Done) "${game.title} deleted." + (if (keep.isEmpty()) "" else " Your files are in ${target.path}.") else (result as UninstallResult.Refused).reason
                Toast.makeText(app, text, Toast.LENGTH_LONG).show()
                if (result is UninstallResult.Done) done.run()
            }
        }, "steam-delete").start()
    }

    private fun removeShortcut(context: Context, shortcut: Shortcut) {
        val base = shortcut.file.path.substringBeforeLast('.')
        shortcut.remove(context)
        File("$base.lnk").delete()
        File("$base.bat").delete()
    }

    /** What [deleteAll] did: games deleted, bytes freed, and the games that could not be deleted (with the reason). */
    class DeleteAllResult(val deleted: Int, val freedBytes: Long, val failed: List<String>)

    /**
     * Deletes every game the app installed (see [SteamUninstaller.uninstall]) and the Windows shortcuts made for them (a Linux game's shortcut follows its manifest at the
     * next library sync). Blocking: call it off the main thread. Refuses while a download runs. Games of the Steam client are not touched.
     */
    @JvmStatic
    fun deleteAll(context: Context): DeleteAllResult {
        if (SteamDownloads.anyActive()) return DeleteAllResult(0, 0, listOf("A download is running or waiting. Cancel it first."))
        val app = context.applicationContext
        val manager = com.winlator.cmod.container.ContainerManager(app)
        var deleted = 0
        var freed = 0L
        val failed = ArrayList<String>()
        for (game in SteamUninstaller.all(SteamPaths.APP_LIBRARY)) {
            when (val result = SteamUninstaller.uninstall(SteamPaths.APP_LIBRARY, game.appId, false, game.copyId)) {
                is UninstallResult.Done -> {
                    deleted++
                    freed += result.freedBytes
                    com.skynetemu.app.downloads.DownloadCenter.remove(SteamDownloads.id(game.appId, game.copyId))
                    SteamWindowsGames.shortcutOf(manager, game.appId.toString(), game.copyId)?.let { file ->
                        val base = file.path.substringBeforeLast('.')
                        file.delete(); File("$base.lnk").delete(); File("$base.bat").delete()
                    }
                }
                is UninstallResult.Refused -> failed.add("${game.title}: ${result.reason}")
            }
        }
        return DeleteAllResult(deleted, freed, failed)
    }
}
