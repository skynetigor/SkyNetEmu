package com.skynetemu.app.steamlibrary

import com.winlator.cmod.linux.SteamAcf
import java.io.File

/** A game the app installed (one copy of it), as its manifest says. [manifests] is depot id to manifest id: what the files are. */
class InstalledSteamGame(
    val appId: Long, val name: String, val installDir: String, val sizeOnDisk: Long, val platform: String, val folder: File, val manifest: File,
    val copyId: String = "", val branch: String = "public", val buildId: Long = 0, val versionLabel: String = "", val manifests: Map<Long, String> = emptyMap(),
    /** What the copy is called: the game's name, or for a further copy the name with what makes it different. */
    val title: String = name,
    val installedAtMillis: Long = 0,
) {
    val key: String get() = SteamCopies.key(appId, copyId)
}

sealed interface UninstallResult {
    class Done(val freedBytes: Long) : UninstallResult
    class Refused(val reason: String) : UninstallResult
}

/**
 * Deletes a game the app installed: its folder under steamapps/common and its appmanifest. Only the app's own library and only games whose manifest says the app
 * installed them (a game of the Steam client is that client's business). The manifest goes first, so a delete that is cut short leaves no game that looks installed.
 * One copy of a game is deleted at a time; the others stay. Saves outside the install folder (the prefix, the home folder, Steam Cloud) are not touched.
 */
object SteamUninstaller {
    /** The app-installed game with this app id in [library] (that copy of it), or null. */
    @JvmStatic
    @JvmOverloads
    fun find(library: File, appId: Long, copyId: String = ""): InstalledSteamGame? {
        if (copyId.isNotEmpty() && !SteamCopies.valid(copyId)) return null
        val root = SteamCopies.root(library, copyId)
        val manifest = File(root, "steamapps/appmanifest_$appId.acf")
        if (!manifest.isFile) return null
        val text = try { manifest.readText() } catch (e: java.io.IOException) { return null }
        val acf = SteamAcf.parse(text)
        val platform = acf.value("SkyNetPlatform")
        val dir = acf.value("installdir").trim()
        if (platform.isEmpty() || dir.isEmpty() || dir.contains('/') || dir.contains("..")) return null
        val name = acf.value("name")
        return InstalledSteamGame(
            appId, name, dir, acf.value("SizeOnDisk").toLongOrNull() ?: 0, platform, File(root, "steamapps/common/$dir"), manifest,
            copyId, acf.value("BetaKey").ifEmpty { "public" }, acf.value("buildid").toLongOrNull() ?: 0, acf.value("SkyNetVersion"), acf.depots(),
            acf.value("SkyNetTitle").ifEmpty { name }, (acf.value("LastUpdated").toLongOrNull() ?: 0) * 1000,
        )
    }

    /** Every installed copy of a game, the main one first. */
    @JvmStatic
    fun copies(library: File, appId: Long): List<InstalledSteamGame> =
        (listOf("") + SteamCopies.ids(library).filter { it.startsWith("$appId-") }).mapNotNull { find(library, appId, it) }

    @JvmStatic
    @JvmOverloads
    fun uninstall(library: File, appId: Long, downloading: Boolean, copyId: String = ""): UninstallResult {
        if (downloading) return UninstallResult.Refused("This game or an update of it is being downloaded. Cancel the download first.")
        val game = find(library, appId, copyId) ?: return UninstallResult.Refused("This game was not installed by SkyNetEmu's Steam library, so it is not deleted here.")
        // Some games share one folder (Half-Life and its relatives): it stays while another of them needs it.
        val shared = copyId.isEmpty() && folderUsedByOther(library, appId, game.installDir)
        val bytes = if (shared) 0 else sizeOf(game.folder)
        if (!game.manifest.delete() && game.manifest.exists()) return UninstallResult.Refused("The game's record could not be deleted.")
        // What an update left beside the game.
        SteamUnfinished.read(library, copyId, appId)?.plan?.takeIf { it.update != null }?.let { SteamUpdateStage(it).folder.deleteRecursively(); SteamUnfinished.remove(it) }
        val folder = if (copyId.isEmpty()) game.folder else SteamCopies.root(library, copyId)
        if (!shared && folder.exists() && !folder.deleteRecursively()) {
            return UninstallResult.Refused("Some of the game's files could not be deleted. Close the game and try again.")
        }
        return UninstallResult.Done(bytes)
    }

    /** Whether the main place's folder [installDir] belongs to an installed game other than [appId]. */
    fun folderUsedByOther(library: File, appId: Long, installDir: String): Boolean = manifestFiles(library).any { file ->
        if (file.name == "appmanifest_$appId.acf") return@any false
        val text = try { file.readText() } catch (e: java.io.IOException) { return@any false }
        SteamAcf.parse(text).value("installdir").trim().equals(installDir, ignoreCase = true)
    }

    internal fun manifestFiles(root: File): List<File> =
        File(root, "steamapps").listFiles { f -> f.name.startsWith("appmanifest_") && f.name.endsWith(".acf") }?.toList().orEmpty()

    private fun sizeOf(folder: File): Long = folder.walkTopDown().filter { it.isFile }.sumOf { it.length() }
}

/** Every copy of every game the app installed in [library] (its manifests that carry the app's platform record), by name. */
fun SteamUninstaller.all(library: File): List<InstalledSteamGame> = (listOf("") + SteamCopies.ids(library)).flatMap { copy ->
    manifestFiles(SteamCopies.root(library, copy)).mapNotNull { it.name.removePrefix("appmanifest_").removeSuffix(".acf").toLongOrNull() }
        .mapNotNull { find(library, it, copy) }
}.sortedBy { it.title.lowercase() }
