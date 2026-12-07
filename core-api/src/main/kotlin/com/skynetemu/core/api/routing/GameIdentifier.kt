package com.skynetemu.core.api.routing

/**
 * Read-only view of the files around a picked program, supplied by the caller (the `:core` implementation reads a folder;
 * tests use a map). Paths are the folder's path as the identifier built it (`/`-separated), compared without regard to case
 * by implementations that sit on case-insensitive storage.
 */
interface FolderView {
    fun exists(path: String): Boolean

    /**
     * Up to [limit] bytes of the file at [path], from its end when [fromEnd] is true, decoded as ISO-8859-1 (so every byte is
     * one char); null when the file is missing or unreadable.
     */
    fun readText(path: String, limit: Int, fromEnd: Boolean): String?

    companion object {
        /** A folder with nothing in it. */
        val EMPTY: FolderView = object : FolderView {
            override fun exists(path: String) = false
            override fun readText(path: String, limit: Int, fromEnd: Boolean): String? = null
        }
    }
}

/** One program a game ships, relative to the game's folder, and the group (a platform key of the data) it is listed under. */
data class ExecutableEntry(val path: String, val group: String, val format: ExecutableFormat? = null) {
    init {
        require(path.isNotBlank() && !path.startsWith("/")) { "executable entry must be a relative path: '$path'" }
        require(group.isNotBlank()) { "executable entry needs a group" }
    }
}

/** A version number read out of a small file (the first [head] or last [tail] bytes) with a regex; `from <= v < until`. */
data class VersionFileRule(
    val path: String,
    val head: Int,
    val tail: Int,
    val pattern: String,
    val from: String = "",
    val until: String = "",
) {
    init {
        require((head > 0) != (tail > 0)) { "exactly one of head and tail must be positive" }
    }
}

/** How one version of a game is recognised; the first version (in list order) whose file matches wins, else the default. */
data class VersionRule(val id: String, val isDefault: Boolean = false, val versionFile: VersionFileRule? = null)

/**
 * Data that identifies one game. All of it comes from data files (the registry) or from a game module's own list.
 *
 * @param requiredSiblings files, relative to the game's folder, that must all exist for the rule to apply
 */
data class GameRule(
    val game: GameId,
    val displayName: String,
    val executables: List<ExecutableEntry>,
    val requiredSiblings: Set<String> = emptySet(),
    val versions: List<VersionRule> = emptyList(),
)

/**
 * A recognised game.
 *
 * @param version the version id, or null when the rule lists none and none matched
 * @param versionHow how the version was found: `version-file <found>`, `default` or `none`
 * @param group the group of the executable entry that matched (the data's platform key)
 * @param root the game's folder: the picked path without the matched entry
 */
data class GameIdentity(
    val game: GameId,
    val displayName: String,
    val version: String?,
    val versionHow: String,
    val group: String,
    val root: String,
)

/** What [GameIdentifier] concluded; it never guesses. */
sealed interface Identification {
    data class Identified(val identity: GameIdentity) : Identification

    /** Two or more games (or two groups) claim the program; the caller must ask. */
    data class Ambiguous(val candidates: List<GameIdentity>) : Identification

    data object Unknown : Identification
}

/**
 * Maps a probed program and its folder to a [GameIdentity] using [GameRule] data.
 *
 * A rule matches when the picked path ends with one of its executable entries (at a path-segment boundary, ignoring case),
 * the entry's format constraint (if any) holds, and every required sibling exists in the game's folder. The same file name in
 * a different folder therefore does not match, and a program that two rules both claim yields [Identification.Ambiguous].
 * The version detectors that need file hashes or store build ids are not part of this class.
 */
class GameIdentifier(rules: List<GameRule>) {
    private val rules: List<GameRule> = rules.toList()

    init {
        val ids = this.rules.map { it.game }
        require(ids.size == ids.toSet().size) { "duplicate game ids: ${ids.groupBy { it }.filter { it.value.size > 1 }.keys}" }
    }

    fun identify(info: ExecutableInfo, folder: FolderView = FolderView.EMPTY): Identification {
        if (info.format == ExecutableFormat.MISSING) return Identification.Unknown
        val path = info.location.path.replace('\\', '/')
        if (path.isEmpty()) return Identification.Unknown
        val lower = path.lowercase()
        val found = LinkedHashMap<Triple<GameId, String, String>, GameIdentity>()
        for (rule in rules) {
            for (entry in rule.executables) {
                if (entry.format != null && entry.format != info.format) continue
                val root = rootOf(path, lower, entry.path) ?: continue
                if (!rule.requiredSiblings.all { folder.exists(join(root, it)) }) continue
                val key = Triple(rule.game, entry.group, root)
                if (key in found) continue
                val (version, how) = versionOf(rule, root, folder)
                found[key] = GameIdentity(rule.game, rule.displayName, version, how, entry.group, root)
            }
        }
        val all = found.values.toList()
        return when (all.size) {
            0 -> Identification.Unknown
            1 -> Identification.Identified(all[0])
            else -> Identification.Ambiguous(all.sortedWith(compareBy({ it.game.value }, { it.group })))
        }
    }

    private fun rootOf(path: String, lowerPath: String, entry: String): String? {
        val suffix = entry.replace('\\', '/').lowercase()
        if (lowerPath == suffix) return ""
        val withSlash = "/$suffix"
        return if (lowerPath.endsWith(withSlash)) path.substring(0, path.length - withSlash.length) else null
    }

    private fun join(root: String, relative: String) = if (root.isEmpty()) relative else "$root/$relative"

    private fun versionOf(rule: GameRule, root: String, folder: FolderView): Pair<String?, String> {
        for (version in rule.versions) {
            val spec = version.versionFile ?: continue
            val found = readVersion(spec, join(root, spec.path), folder) ?: continue
            if (DottedVersion.inRange(found, spec.from, spec.until)) return version.id to "version-file $found"
        }
        val fallback = rule.versions.firstOrNull { it.isDefault }
        return if (fallback != null) fallback.id to "default" else null to "none"
    }

    private fun readVersion(spec: VersionFileRule, path: String, folder: FolderView): String? {
        val fromEnd = spec.tail > 0
        val text = folder.readText(path, if (fromEnd) spec.tail else spec.head, fromEnd) ?: return null
        val regex = try { Regex(spec.pattern) } catch (e: IllegalArgumentException) { return null }
        // Nearest to the end for a tail read, nearest to the start for a head read.
        val matches = regex.findAll(text).toList()
        val chosen = (if (fromEnd) matches.lastOrNull() else matches.firstOrNull()) ?: return null
        return chosen.groupValues.getOrNull(1)?.takeIf { it.isNotEmpty() }
    }
}

/** Dotted version numbers compared part by part, numeric parts as numbers, a missing part as 0 (so 0.39 equals 0.39.0.0). */
object DottedVersion {
    fun compare(a: String, b: String): Int {
        val left = parts(a)
        val right = parts(b)
        for (i in 0 until maxOf(left.size, right.size)) {
            val x = left.getOrElse(i) { "0" }
            val y = right.getOrElse(i) { "0" }
            val xn = x.all { it.isDigit() }
            val yn = y.all { it.isDigit() }
            val c = when {
                xn && yn -> {
                    val p = x.trimStart('0').ifEmpty { "0" }
                    val q = y.trimStart('0').ifEmpty { "0" }
                    if (p.length != q.length) p.length - q.length else p.compareTo(q)
                }
                xn -> -1
                yn -> 1
                else -> x.compareTo(y, ignoreCase = true)
            }
            if (c != 0) return c
        }
        return 0
    }

    /** True when `from <= version < until`; an empty bound is no bound. */
    fun inRange(version: String, from: String, until: String): Boolean {
        if (version.isEmpty()) return false
        if (from.isNotEmpty() && compare(version, from) < 0) return false
        if (until.isNotEmpty() && compare(version, until) >= 0) return false
        return true
    }

    private fun parts(version: String): List<String> =
        version.split(Regex("[^A-Za-z0-9]+")).filter { it.isNotEmpty() }
}
