package com.skynetemu.app.steamlibrary

import java.io.File

/** A game the app installed, as its manifest says. */
class InstalledSteamGame(val appId: Long, val name: String, val installDir: String, val sizeOnDisk: Long, val platform: String, val folder: File, val manifest: File)

sealed interface UninstallResult {
    class Done(val freedBytes: Long) : UninstallResult
    class Refused(val reason: String) : UninstallResult
}

/**
 * Deletes a game the app installed: its folder under steamapps/common and its appmanifest. Only the app's own library and only games whose manifest says the app
 * installed them (a game of the Steam client is that client's business). The manifest goes first, so a delete that is cut short leaves no game that looks installed.
 * Saves are not here: they are in the game's prefix or in Steam Cloud, not in the install folder.
 */
object SteamUninstaller {
    private val PAIR = Regex("\"([^\"]+)\"\\s+\"([^\"]*)\"")

    /** The app-installed game with this app id in [library], or null. */
    @JvmStatic
    fun find(library: File, appId: Long): InstalledSteamGame? {
        val manifest = File(library, "steamapps/appmanifest_$appId.acf")
        if (!manifest.isFile) return null
        val text = try { manifest.readText() } catch (e: java.io.IOException) { return null }
        val values = HashMap<String, String>()
        for (m in PAIR.findAll(text)) values.putIfAbsent(m.groupValues[1].lowercase(), m.groupValues[2])
        val platform = values["skynetplatform"].orEmpty()
        val dir = values["installdir"].orEmpty().trim()
        if (platform.isEmpty() || dir.isEmpty() || dir.contains('/') || dir.contains("..")) return null
        return InstalledSteamGame(
            appId, values["name"].orEmpty(), dir, values["sizeondisk"]?.toLongOrNull() ?: 0, platform,
            File(library, "steamapps/common/$dir"), manifest,
        )
    }

    @JvmStatic
    fun uninstall(library: File, appId: Long, downloading: Boolean): UninstallResult {
        if (downloading) return UninstallResult.Refused("This game is being downloaded. Cancel the download first.")
        val game = find(library, appId) ?: return UninstallResult.Refused("This game was not installed by SkyNetEmu's Steam library, so it is not deleted here.")
        val bytes = sizeOf(game.folder)
        if (!game.manifest.delete() && game.manifest.exists()) return UninstallResult.Refused("The game's record could not be deleted.")
        if (game.folder.exists() && !game.folder.deleteRecursively()) {
            return UninstallResult.Refused("Some of the game's files could not be deleted. Close the game and try again.")
        }
        return UninstallResult.Done(bytes)
    }

    private fun sizeOf(folder: File): Long = folder.walkTopDown().filter { it.isFile }.sumOf { it.length() }
}

/** Every game the app installed in [library] (its manifests that carry the app's platform record), by name. */
fun SteamUninstaller.all(library: File): List<InstalledSteamGame> {
    val manifests = File(library, "steamapps").listFiles { f -> f.name.startsWith("appmanifest_") && f.name.endsWith(".acf") } ?: return emptyList()
    return manifests.mapNotNull { it.name.removePrefix("appmanifest_").removeSuffix(".acf").toLongOrNull() }
        .mapNotNull { find(library, it) }.sortedBy { it.name.lowercase() }
}
