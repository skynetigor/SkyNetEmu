package com.skynetemu.app.steamlibrary

import `in`.dragonbra.javasteam.enums.EDepotFileFlag
import `in`.dragonbra.javasteam.types.DepotManifest
import com.skynetemu.app.steam.SteamErrors
import com.winlator.cmod.linux.SteamPaths
import java.io.File
import java.io.IOException

/**
 * Valve's own tool apps a Linux game needs next to it. The old 32-bit Linux games were built against the Steam Linux Runtime "scout" and load libraries only it has
 * (SDL2_image, for one); the Steam client downloaded it by itself, the app does the same into its library, once, after the first Linux game.
 */
object SteamLinuxTools {
    const val SCOUT_APP = 1070560L

    /**
     * The library scout goes into: the Steam container's own one on internal storage (<home>/.local/share/Steam), because scout is full of symbolic links, which shared
     * storage cannot hold. Null when there is no Linux container.
     */
    @JvmStatic
    fun library(context: android.content.Context): File? {
        val container = com.skynetemu.app.platform.AppPlatforms.steam().containers().find(com.winlator.cmod.container.ContainerManager(context.applicationContext)) ?: return null
        return com.winlator.cmod.linux.LinuxSteamGames.steamRoot(container)
    }

    @JvmStatic
    fun scoutFolder(library: File): File = File(library, "steamapps/common/SteamLinuxRuntime")

    @JvmStatic
    fun scoutInstalled(library: File): Boolean =
        File(scoutFolder(library), "steam-runtime").isDirectory && File(library, "steamapps/appmanifest_$SCOUT_APP.acf").isFile

    /** The plan for scout (a free tool: no ownership list is used). */
    @Throws(IOException::class)
    fun planScout(session: SteamLibrarySession, library: File): SteamPlanResult {
        val info = session.appInfo(SCOUT_APP) ?: throw IOException("Steam has no data for the runtime.")
        return SteamInstallPlanner.plan(info, "linux", "public", "english", null, library)
    }

    /**
     * A depot's symbolic links: the downloader makes each one an empty file. The depot's manifest (which it keeps in the install folder's .DepotDownloader) names every
     * link and its target, so each empty file becomes the link again. Returns how many were made.
     */
    @JvmStatic
    fun restoreLinks(folder: File): Int {
        var made = 0
        runCatching { File(folder, ".links-restored").writeText("1") }
        val manifests = File(folder, ".DepotDownloader").listFiles { f -> f.name.endsWith(".manifest") } ?: return 0
        for (manifestFile in manifests) {
            val manifest = try { DepotManifest.loadFromFile(manifestFile.path) } catch (e: Exception) {
                android.util.Log.w("SteamLinuxTools", "Cannot read ${manifestFile.name}: $e")
                continue
            } ?: continue
            for (entry in manifest.files) {
                if (!entry.flags.contains(EDepotFileFlag.Symlink)) continue
                val target = entry.linkTarget?.takeIf { it.isNotEmpty() } ?: continue
                val link = File(folder, entry.fileName.replace('\\', '/'))
                try {
                    val path = link.toPath()
                    java.nio.file.Files.deleteIfExists(path)
                    link.parentFile?.mkdirs()
                    java.nio.file.Files.createSymbolicLink(path, java.nio.file.Paths.get(target))
                    made++
                } catch (e: Exception) {
                    android.util.Log.w("SteamLinuxTools", "Cannot link ${link.path} -> $target: $e")
                }
            }
        }
        return made
    }

    /**
     * Games the app installed for Linux before the runtime was a step of the install (or whose runtime download failed) get it now: called after the library was read.
     * Does nothing when the runtime is there, no Linux game is installed, or a download is running.
     */
    @JvmStatic
    fun ensureForInstalledGames(context: android.content.Context) {
        val library = library(context) ?: return
        if (scoutInstalled(library)) {
            // An install made before the links were restored: do it once.
            val marker = File(scoutFolder(library), ".links-restored")
            if (!marker.exists()) { restoreLinks(scoutFolder(library)); marker.writeText("1") }
            return
        }
        if (SteamDownloads.anyActive()) return
        if (SteamUninstaller.all(SteamPaths.APP_LIBRARY).none { it.platform == "linux" }) return
        try {
            val session = SteamLibraryHub.acquire(context)
            val plan = try { planScout(session, library) } finally { SteamLibraryHub.release() }
            if (plan is SteamInstallPlan) SteamDownloads.start(context, plan)
        } catch (e: IOException) {
            android.util.Log.w("SteamLinuxTools", "The Linux runtime could not be planned: " + e.message)
            SteamErrors.report(SteamErrors.RUNTIME, e)
        }
    }
}
