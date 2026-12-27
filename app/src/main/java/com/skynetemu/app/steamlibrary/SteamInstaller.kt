package com.skynetemu.app.steamlibrary

import com.winlator.cmod.linux.DepotSelection
import com.winlator.cmod.linux.SteamAppInfo
import java.io.File

sealed interface SteamPlanResult

/** What an install of one game will do, decided before anything is downloaded. */
class SteamInstallPlan(
    val info: SteamAppInfo,
    val platform: String,
    val branch: String,
    val language: String,
    val picks: List<DepotSelection.Pick>,
    val library: File,
) : SteamPlanResult {
    val buildId: Long get() = info.branches[branch]?.buildId ?: 0
    val installDir: String get() = info.installDir.ifEmpty { "app-" + info.appId }
    val folder: File get() = File(library, "steamapps/common/$installDir")
    val manifestFile: File get() = File(library, "steamapps/appmanifest_${info.appId}.acf")
    /** Bytes the game takes when installed, 0 when Steam did not say. */
    val installBytes: Long get() = picks.sumOf { it.size }
    val downloadBytes: Long get() = picks.sumOf { it.download }
}

/** The ways the plan can fail, in words for the person (never Steam's own text). */
class SteamInstallRefusal(val reason: String) : SteamPlanResult

object SteamInstallPlanner {
    /**
     * Platforms the app has files for: the ones its platform-specific depots name; when every depot is platform-neutral, the platforms the store lists for the
     * app (or both when it lists none).
     */
    @JvmStatic
    fun platforms(info: SteamAppInfo): List<String> = candidatePlatforms(info).filter { info.hasLaunchFor(it) }.ifEmpty { candidatePlatforms(info) }

    /**
     * What the depots and the store listing allow. [platforms] narrows it with Steam's launch entries (Steam's own rule for whether an app can start on a platform): an
     * app whose only depot is platform-neutral and whose store listing says "linux" is still offered only for the platforms that have a launch entry. Never narrowed to nothing.
     */
    private fun candidatePlatforms(info: SteamAppInfo): List<String> {
        val specific = info.osList()
        if (specific.isNotEmpty()) return specific
        if (!hasNeutralDepots(info)) return emptyList()
        val listed = listOf("windows", "linux").filter { info.appOsList.split(',').map { it.trim() }.contains(it) }
        return listed.ifEmpty { listOf("windows", "linux") }
    }

    private fun hasNeutralDepots(info: SteamAppInfo) = info.depots.any { it.fromApp == 0L && it.dlcAppId == 0L && it.osList.isEmpty() && it.language.isEmpty() }

    @JvmStatic
    fun plan(info: SteamAppInfo, platform: String, branch: String, language: String, owned: Set<Long>?, library: File): SteamPlanResult {
        val picks = DepotSelection.select(info, platform, language, branch, null, owned)
        if (picks.isEmpty()) return SteamInstallRefusal("This game has no files for $platform on the $branch branch.")
        val plan = SteamInstallPlan(info, platform, branch, language, picks, library)
        if (plan.manifestFile.exists()) return SteamInstallRefusal("This game is already installed in this library.")
        return plan
    }

    /** The message for "not enough room", or null: the files plus a fifth more (the chunks are spooled before they are put together). */
    @JvmStatic
    fun spaceProblem(plan: SteamInstallPlan): String? {
        var check: File? = plan.library
        while (check != null && !check.exists()) check = check.parentFile
        val need = (plan.installBytes * 1.2).toLong()
        if (check == null || need <= 0) return null
        val free = check.usableSpace
        return if (free >= need) null else "There is not enough room: ${need / (1024 * 1024)} MB are needed and ${free / (1024 * 1024)} MB are free."
    }
}

/** Runs one planned install on an engine: the depots into the game's folder, then the appmanifest. */
class SteamInstaller(private val engine: DepotEngine, private val ownerSteamId: Long, private val clock: () -> Long = { System.currentTimeMillis() / 1000 }) {
    interface Listener {
        fun onMessage(message: String)
        fun onBytes(done: Long, total: Long)
        fun onFinished(ok: Boolean, error: String?)

        /** A sentence for the user about the result (what the app did differently from what was asked), sent before [onFinished]. */
        fun onNote(note: String) {}
    }

    fun install(plan: SteamInstallPlan, listener: Listener): DepotEngine.Handle {
        plan.folder.mkdirs()
        val request = DepotEngine.DepotRequest(
            plan.info.appId.toInt(), plan.platform, plan.branch, plan.language,
            plan.picks.map { it.depot.toInt() }, plan.picks.map { it.manifest.toLong() }, plan.folder, plan.installBytes,
        )
        return engine.download(request, object : DepotEngine.DepotProgress {
            override fun onMessage(message: String) = listener.onMessage(message)
            override fun onBytes(done: Long, total: Long) = listener.onBytes(done, total)
            override fun onFinished(ok: Boolean, error: String?) {
                if (!ok) {
                    listener.onFinished(false, error ?: "The download did not finish.")
                    return
                }
                try {
                    File(plan.folder, ".DepotDownloader/staging").deleteRecursively()
                    // The record says what the files are: the game's shortcut follows it (a "Linux" install of Windows files is a Windows game).
                    val checked = InstalledProgramCheck.check(plan.platform, plan.folder)
                    checked.note?.let { listener.onNote(it) }
                    val text = SteamAppManifest.text(
                        plan.info.appId, plan.info.name, plan.installDir, plan.buildId, plan.branch, plan.language,
                        plan.picks.map { InstalledDepot(it.depot, it.manifest, it.size) }, plan.installBytes, ownerSteamId, clock(), checked.platform,
                    )
                    plan.manifestFile.parentFile?.mkdirs()
                    val tmp = File(plan.manifestFile.parentFile, plan.manifestFile.name + ".tmp")
                    tmp.writeText(text)
                    if (!tmp.renameTo(plan.manifestFile)) throw java.io.IOException("Cannot write ${plan.manifestFile.name}")
                    listener.onFinished(true, null)
                } catch (e: java.io.IOException) {
                    listener.onFinished(false, "The files are there but the game's record could not be written: ${e.message}")
                }
            }
        })
    }
}
