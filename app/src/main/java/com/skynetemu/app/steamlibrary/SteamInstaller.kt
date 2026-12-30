package com.skynetemu.app.steamlibrary

import com.winlator.cmod.linux.DepotSelection
import com.winlator.cmod.linux.SteamAppInfo
import java.io.File

sealed interface SteamPlanResult

/** What an install of one game will do, decided before anything is downloaded. It holds all a download needs, so one can go on later without asking Steam again. */
class SteamInstallPlan(
    val appId: Long, val name: String, val installDir: String, val buildId: Long,
    val platform: String, val branch: String, val language: String,
    val picks: List<DepotSelection.Pick>, val library: File,
    /** Which copy of the game this is: "" for the main one (see [SteamCopies]). */
    val copyId: String = "",
    /** The name of the copy's shortcut: the game's, or for a further copy with what makes it different. */
    val title: String = name,
    /** An older version from the registry: its id and name there, else empty. */
    val versionId: String = "", val versionLabel: String = "",
    /** For an update of an installed copy: what it is updated from. Null for an install. */
    val update: SteamUpdateBase? = null,
) : SteamPlanResult {
    val root: File get() = SteamCopies.root(library, copyId)
    val folder: File get() = File(root, "steamapps/common/$installDir")
    val manifestFile: File get() = File(root, "steamapps/appmanifest_$appId.acf")
    /** Bytes the game takes when installed, 0 when Steam did not say. */
    val installBytes: Long get() = picks.sumOf { it.size }
    val downloadBytes: Long get() = picks.sumOf { it.download }
    /** Depot id to manifest id: two plans with the same ones fetch the same files. */
    val files: Map<Long, String> get() = picks.associate { it.depot to it.manifest }
    val key: String get() = SteamCopies.key(appId, copyId)

    /** The same plan with the size of its files, when Steam's data had none (a build that is on no branch any more) and there is one depot to have it. */
    fun sized(bytes: Long): SteamInstallPlan = if (installBytes > 0 || bytes <= 0 || picks.size != 1) this else SteamInstallPlan(appId, name, installDir, buildId, platform, branch, language,
        listOf(DepotSelection.pick(picks[0].depot, picks[0].manifest, bytes, picks[0].download)), library, copyId, title, versionId, versionLabel)
}

/** The build an update replaces. [downloadBytes] is what has to be fetched, 0 while that is not known. */
class SteamUpdateBase(val buildId: Long, val manifests: Map<Long, String>, val downloadBytes: Long = 0)

/** The chosen version is on the device already. */
class SteamAlreadyInstalled(val copy: InstalledSteamGame) : SteamPlanResult

/**
 * One line of the version list: a branch, or an older version that the registry knows by its manifests ([manifests] replaces the branch's; an empty [branch] then means
 * that only those depots are fetched).
 */
class SteamVersionChoice(val branch: String, val label: String, val versionId: String = "", val manifests: Map<Long, String> = emptyMap(), val size: Long = 0)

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

    /** As below, for a branch. */
    @JvmStatic
    fun plan(info: SteamAppInfo, platform: String, branch: String, language: String, owned: Set<Long>?, library: File): SteamPlanResult =
        plan(info, platform, SteamVersionChoice(branch, branch), language, owned, library)

    /**
     * The install of one version. A version that is on the device is not installed twice; one whose download was stopped goes on where it is. The first copy of a game goes to
     * the main place, each further one to a place of its own. [mainTaken] says that something else has the main place (the Steam client's own install of the game).
     */
    fun plan(
        info: SteamAppInfo, platform: String, version: SteamVersionChoice, language: String, owned: Set<Long>?, library: File, mainTaken: Boolean = false,
    ): SteamPlanResult {
        var picks = DepotSelection.select(info, platform, language, version.branch.ifEmpty { null }, version.manifests.ifEmpty { null }, owned)
        if (picks.isEmpty()) return SteamInstallRefusal("This game has no files for $platform" + if (version.versionId.isEmpty()) " on the ${version.branch} branch." else " in version ${version.label}.")
        // A build that is on no branch any more has no size in Steam's data: the registry's stands in for a single depot.
        if (version.size > 0 && picks.size == 1 && picks[0].size == 0L) picks = listOf(DepotSelection.pick(picks[0].depot, picks[0].manifest, version.size))
        val files = picks.associate { it.depot to it.manifest }
        val branch = version.branch.ifEmpty { "public" }
        val buildId = if (version.manifests.isEmpty()) info.branches[version.branch]?.buildId ?: 0 else 0
        val label = if (version.manifests.isEmpty()) "" else version.label
        val versionId = if (version.manifests.isEmpty()) "" else version.versionId
        val copies = SteamUninstaller.copies(library, info.appId)
        // The same files are the same version on every platform: which one it runs on is chosen when it is played (SteamPlatforms), and nothing is fetched twice.
        copies.firstOrNull { it.manifests == files }?.let { return SteamAlreadyInstalled(it) }
        copies.firstOrNull { it.platform == platform && buildId != 0L && it.buildId == buildId && it.branch == branch }?.let { return SteamAlreadyInstalled(it) }
        val unfinished = SteamUnfinished.of(library, info.appId)
        unfinished.firstOrNull { it.plan.files == files }?.let { return it.plan }
        val installDir = info.installDir.ifEmpty { "app-" + info.appId }
        fun plan(copyId: String, title: String) =
            SteamInstallPlan(info.appId, info.name, installDir, buildId, platform, branch, language, picks, library, copyId, title, versionId, label)
        val main = plan("", info.name)
        val mainFree = !mainTaken && !main.manifestFile.exists() && unfinished.none { it.plan.copyId.isEmpty() } &&
            !SteamUninstaller.folderUsedByOther(library, info.appId, installDir) && SteamUnfinished.leftoverFits(main)
        if (mainFree) return main
        val copyId = SteamCopies.free(library, info.appId, SteamCopies.id(info.appId, platform, branch, buildId, versionId))
        return plan(copyId, SteamCopies.title(info.name, platform, branch, label, buildId, copies))
    }

    /** The message for "not enough room", or null: the files plus a fifth more (the chunks are spooled before they are put together), without what is [fetched] already. */
    @JvmStatic
    fun spaceProblem(plan: SteamInstallPlan, fetched: Long = 0): String? {
        var check: File? = plan.library
        while (check != null && !check.exists()) check = check.parentFile
        val need = (plan.installBytes * 1.2).toLong() - fetched.coerceIn(0, plan.installBytes)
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
            plan.appId.toInt(), plan.platform, plan.branch, plan.language,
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
                    writeRecord(plan, checked.platform, ownerSteamId, clock())
                    listener.onFinished(true, null)
                } catch (e: java.io.IOException) {
                    listener.onFinished(false, "The files are there but the game's record could not be written: ${e.message}")
                }
            }
        })
    }

    companion object {
        /** Writes the game's appmanifest: from then on the game is installed, as [plan]'s build. */
        fun writeRecord(plan: SteamInstallPlan, platform: String, ownerSteamId: Long, nowSeconds: Long) {
            val text = SteamAppManifest.text(
                plan.appId, plan.name, plan.installDir, plan.buildId, plan.branch, plan.language,
                plan.picks.map { InstalledDepot(it.depot, it.manifest, it.size) }, plan.installBytes, ownerSteamId, nowSeconds, platform,
                plan.title, plan.versionLabel,
            )
            plan.manifestFile.parentFile?.mkdirs()
            val tmp = File(plan.manifestFile.parentFile, plan.manifestFile.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(plan.manifestFile)) throw java.io.IOException("Cannot write ${plan.manifestFile.name}")
        }
    }
}
