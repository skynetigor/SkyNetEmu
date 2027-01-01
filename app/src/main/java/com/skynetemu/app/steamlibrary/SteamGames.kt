package com.skynetemu.app.steamlibrary

/** The shortcut that runs one version on one platform: its environment and settings. The person sees platforms, not these. [own] ones were made by the person ("Add game"). */
class SteamSetup(
    val appId: Long, val copyId: String, val platform: String, val path: String, val environment: String = "", val lastRunAt: Long = 0, val favourite: Boolean = false,
    val own: Boolean = false,
)

/** A way to run a version. [setup] is null until the platform is used for the first time; [program] is empty when only the platform is known. */
class SteamWay(val id: String, val platform: String, val label: String, val copyId: String, val files: InstalledSteamGame?, val program: String, val setup: SteamSetup?, val problem: String?) {
    /** The setup is made without being asked for, as the files were downloaded for this platform; it is not there yet and nothing is known to be in the way. */
    val comesByItself: Boolean get() = setup == null && problem == null && files?.platform == SteamPlatforms.depotPlatform(platform) && platform != SteamPlatforms.WINDOWS_ARM64
}

/** One build of a game on the device. Its [files] are more than one when the platforms were downloaded separately. */
class SteamVersion(val key: String, val label: String, val files: List<InstalledSteamGame>, val ways: List<SteamWay>, val defaultWay: SteamWay) {
    val lastRunAt: Long = ways.maxOf { it.setup?.lastRunAt ?: 0 }
    val installedAt: Long = files.maxOfOrNull { it.installedAtMillis } ?: 0
    val buildId: Long = files.maxOfOrNull { it.buildId } ?: 0
    val bytes: Long = files.sumOf { it.sizeOnDisk }
    val branch: String = files.firstOrNull()?.branch.orEmpty()
    fun way(id: String?): SteamWay? = ways.firstOrNull { it.id == id }
}

/** Everything of one Steam game that is on the device: what its tile and its page show. */
class SteamGame(val appId: Long, val name: String, val versions: List<SteamVersion>, val default: SteamVersion, val favourite: Boolean) {
    val lastRunAt: Long = versions.maxOf { it.lastRunAt }
    val installedAt: Long = versions.maxOf { it.installedAt }
    fun version(key: String?): SteamVersion? = versions.firstOrNull { it.key == key }
}

/** Puts the installed files, their platforms and the shortcuts of one game together. No Android and no storage in it. */
object SteamGames {
    /**
     * What names a version: its branch and build, or the older version of the registry. Never its folder: the main folder is used again for whatever is installed next, and
     * a default that named it would silently mean another version.
     */
    fun versionKey(game: InstalledSteamGame): String = if (game.versionLabel.isNotEmpty()) "v:${game.versionLabel}" else "${game.branch}@${game.buildId}"

    /** What names the files of a download: the same manifests are the same files. */
    fun filesKey(manifests: Map<Long, String>): String = manifests.toSortedMap().entries.joinToString(",") { "${it.key}:${it.value}" }

    /** Shortcuts of a game that the app has no record of (the old Steam client installed it). */
    private const val CLIENT = "client"

    /**
     * @param names what the registry's detection calls a version, by [filesKey]
     * @param problems why a copy could not get its shortcut, by [SteamCopies.key]
     * @return null when nothing of the game is on the device
     */
    fun build(
        appId: Long, name: String, files: List<InstalledSteamGame>, setups: List<SteamSetup>, record: SteamGameRecord,
        names: Map<String, String> = emptyMap(), problems: Map<String, String> = emptyMap(),
    ): SteamGame? {
        val groups = LinkedHashMap<String, List<InstalledSteamGame>>()
        for ((key, group) in files.groupBy(::versionKey)) groups[key] = group
        val withoutFiles = setups.filter { s -> files.none { it.copyId == s.copyId } }
        if (withoutFiles.isNotEmpty()) groups[CLIENT] = emptyList()
        if (groups.isEmpty()) return null

        val labels = labels(groups, names)
        val versions = groups.map { (key, group) ->
            val ways = if (key == CLIENT) ways(emptyList(), withoutFiles, record, problems) else ways(group, setups.filter { s -> group.any { it.copyId == s.copyId } }, record, problems)
            SteamVersion(key, labels.getValue(key), group, ways, defaultWay(ways, group, record.platforms[key]))
        }.sortedWith(compareByDescending<SteamVersion> { it.buildId }.thenByDescending { it.installedAt }.thenBy { it.label })
        val default = versions.firstOrNull { it.key == record.version } ?: versions.sortedWith(compareByDescending<SteamVersion> { it.lastRunAt }.thenByDescending { it.installedAt }).first()
        return SteamGame(appId, name, versions, default, record.favourite ?: setups.any { it.favourite })
    }

    private fun ways(files: List<InstalledSteamGame>, setups: List<SteamSetup>, record: SteamGameRecord, problems: Map<String, String>): List<SteamWay> {
        // Which files each platform runs from: the ones downloaded for it, when several have its program.
        val programs = LinkedHashMap<String, Pair<InstalledSteamGame, SteamProgram>>()
        for (game in files) for (program in record.programs[filesKey(game.manifests)] ?: listOf(SteamProgram(game.platform, ""))) {
            val before = programs[program.platform]
            if (before == null || (before.first.platform != SteamPlatforms.depotPlatform(program.platform) && game.platform == SteamPlatforms.depotPlatform(program.platform)))
                programs[program.platform] = game to program
        }
        val ways = ArrayList<SteamWay>()
        for (platform in SteamPlatforms.sorted(programs.keys + setups.map { it.platform })) {
            val from = programs[platform]
            // The app's own setup first, then the one played last; every further one stays reachable under its environment's name.
            val mine = setups.filter { it.platform == platform && (from == null || it.copyId == from.first.copyId) }.sortedWith(compareBy<SteamSetup> { it.own }.thenByDescending { it.lastRunAt })
            if (from == null && mine.isEmpty()) continue
            val label = SteamPlatforms.label(platform)
            val copyId = from?.first?.copyId ?: mine.first().copyId
            val game = from?.first ?: files.firstOrNull { it.copyId == copyId }
            val problem = if (mine.isEmpty() && game != null && SteamPlatforms.depotPlatform(platform) == game.platform) problems[game.key] else null
            ways.add(SteamWay(platform, platform, label, copyId, game, from?.second?.path.orEmpty(), mine.firstOrNull(), problem))
            for (further in mine.drop(1)) ways.add(SteamWay("$platform:${further.path}", platform, "$label (${further.environment})", further.copyId, game, "", further, null))
        }
        return ways
    }

    /** The saved choice; else the platform played last; else the one that was downloaded (first). */
    private fun defaultWay(ways: List<SteamWay>, files: List<InstalledSteamGame>, saved: String?): SteamWay {
        ways.firstOrNull { it.id == saved }?.let { return it }
        ways.filter { (it.setup?.lastRunAt ?: 0) > 0 }.maxByOrNull { it.setup!!.lastRunAt }?.let { return it }
        val downloaded = files.sortedBy { it.installedAtMillis }.map { it.platform }
        return downloaded.firstNotNullOfOrNull { p -> ways.firstOrNull { it.id == p } } ?: ways.first()
    }

    /** What each version is called: what was detected, else the registry's name, the branch, or "Latest"; the branch and then the build only when two would read the same. */
    private fun labels(groups: Map<String, List<InstalledSteamGame>>, names: Map<String, String>): Map<String, String> {
        val plain = groups.mapValues { (_, group) ->
            val game = group.firstOrNull() ?: return@mapValues "Installed by Steam"
            group.firstNotNullOfOrNull { names[filesKey(it.manifests)]?.takeIf { n -> n.isNotEmpty() } } ?: game.versionLabel.ifEmpty { if (game.branch == "public") "Latest" else game.branch }
        }
        fun twice(labels: Map<String, String>) = labels.values.groupBy { it }.filterValues { it.size > 1 }.keys
        val sameOnce = twice(plain)
        val withBranch = plain.mapValues { (key, label) ->
            val branch = groups.getValue(key).firstOrNull()?.branch.orEmpty()
            if (label in sameOnce && branch.isNotEmpty() && branch != "public" && branch != label) "$label ($branch)" else label
        }
        val sameTwice = twice(withBranch)
        return withBranch.mapValues { (key, label) -> if (label in sameTwice) "$label (build ${groups.getValue(key).firstOrNull()?.buildId ?: 0})" else label }
    }

    /** [record] after the version [from] became [to]. With [keepOld] another copy still is the old version. */
    fun moved(record: SteamGameRecord, from: String, to: String, oldFiles: String, keepOld: Boolean): SteamGameRecord {
        val platform = record.platforms[from]
        val platforms = (if (keepOld) record.platforms else record.platforms - from) + (if (platform != null && to !in record.platforms) mapOf(to to platform) else emptyMap())
        return record.copy(version = if (record.version == from) to else record.version, platforms = platforms, programs = if (keepOld) record.programs else record.programs - oldFiles)
    }

    /** The record with this game's defaults written down, so that playing or installing something else later does not change them; the same one when nothing is missing. */
    fun settled(game: SteamGame, record: SteamGameRecord): SteamGameRecord {
        val platforms = game.versions.associate { it.key to it.defaultWay.id }
        return if (record.version == game.default.key && record.platforms == platforms && record.favourite == game.favourite) record
        else record.copy(version = game.default.key, platforms = platforms, favourite = game.favourite)
    }
}
