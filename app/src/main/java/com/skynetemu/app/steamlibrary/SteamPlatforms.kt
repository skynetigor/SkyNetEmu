package com.skynetemu.app.steamlibrary

import com.winlator.cmod.core.ExecutableKind
import com.winlator.cmod.core.WindowsExecutable
import com.winlator.cmod.linux.SteamAppInfo
import java.io.File

/** One of the ways Steam starts a game (`config.launch`), as far as it says which program is for which platform. [branch] is empty when it is for every branch. */
data class SteamStart(val executable: String, val osList: String = "", val osArch: String = "", val branch: String = "", val type: String = "") {
    companion object {
        fun of(info: SteamAppInfo): List<SteamStart> = info.launch.map { SteamStart(it.executable, it.osList, it.osArch, it.branch, it.type) }
    }
}

/** A platform that a version's files can run on, and the game's program for it ([path] is relative to the game's folder, with "/"; empty when only the platform is known). */
data class SteamProgram(val platform: String, val path: String)

/** The files of a build: their names, and their size together. */
class SteamFileList(val names: List<String>, val bytes: Long)

/**
 * Which platforms the files of one build have the game's program for. Steam has no such field, but its start options name the programs and the build's file list says whether
 * they are in it; the registry adds programs that Steam does not name. A program that merely is for a platform does not count: many games carry helpers and servers for others.
 */
object SteamPlatforms {
    const val LINUX = "linux"
    const val WINDOWS = "windows"
    const val WINDOWS_ARM64 = "windows-arm64"
    private val ORDER = listOf(LINUX, WINDOWS, WINDOWS_ARM64)

    @JvmStatic
    fun label(platform: String): String = when (platform) {
        LINUX -> "Linux"
        WINDOWS -> "Windows"
        WINDOWS_ARM64 -> "Windows ARM64"
        else -> platform.replaceFirstChar { it.uppercase() }
    }

    /** The platform of Steam's depots and of the install records: the two kinds of Windows program are in the same files. */
    fun depotPlatform(platform: String): String = if (platform == WINDOWS_ARM64) WINDOWS else platform

    fun sorted(platforms: Collection<String>): List<String> = platforms.distinct().sortedBy { ORDER.indexOf(it).let { i -> if (i < 0) ORDER.size else i } }

    /** Start options that do not start the game itself. */
    private val NOT_THE_GAME = setOf("config", "editor", "manual", "server", "tool", "safemode", "benchmark")
    private val ARM64 = Regex("arm64|aarch64", RegexOption.IGNORE_CASE)

    /** @param files the build's files, relative to the game's folder, with "/" or "\". */
    fun find(files: Collection<String>, starts: List<SteamStart>, registryWindows: List<String> = emptyList(), registryLinux: List<String> = emptyList(), branch: String = "public"): List<SteamProgram> {
        val present = HashMap<String, String>(files.size * 2)
        for (file in files) clean(file).let { present[it.lowercase()] = it }
        fun there(path: String): String? = present[clean(path).lowercase()]
        val found = ArrayList<SteamProgram>()

        val linux = named(starts, LINUX, branch).firstNotNullOfOrNull(::there) ?: registryLinux.firstNotNullOfOrNull(::there)
        if (linux != null) found.add(SteamProgram(LINUX, linux))

        val windowsNames = named(starts, WINDOWS, branch) + registryWindows
        val windows = windowsNames.filterNot { ARM64.containsMatchIn(it) }.firstNotNullOfOrNull(::there)
        if (windows != null) found.add(SteamProgram(WINDOWS, windows))

        // Steam's start options have no word for ARM64: the registry names the program, or it is called like the game's own with "arm64" in it.
        val mains = windowsNames.mapNotNull(::there).map(::stem).toSet()
        val arm64 = windowsNames.filter { ARM64.containsMatchIn(it) }.firstNotNullOfOrNull(::there)
            ?: present.values.filter { it.endsWith(".exe", true) && ARM64.containsMatchIn(it.substringAfterLast('/')) && stem(it) in mains }.minByOrNull { it.count { c -> c == '/' } }
        if (arm64 != null) found.add(SteamProgram(WINDOWS_ARM64, arm64))
        return found
    }

    /** The depots that Steam has for one platform only, by platform: without them the files of that platform are not complete, whatever program lies in the common ones. */
    fun ownDepots(info: SteamAppInfo): Map<String, Set<Long>> = listOf(LINUX, WINDOWS).associateWith { platform ->
        info.depots.filter { it.fromApp == 0L && it.dlcAppId == 0L && it.osList.isNotEmpty() && it.forPlatform(platform) }.map { it.id }.toSet()
    }.filterValues { it.isNotEmpty() }

    /** [found] without the platforms whose own depots are not among [depots]. Counter-Strike 2 for Linux has a Windows helper in its common files, and no Windows game. */
    fun complete(found: List<SteamProgram>, depots: Set<Long>, own: Map<String, Set<Long>>): List<SteamProgram> =
        found.filter { program -> own[depotPlatform(program.platform)].orEmpty().let { needed -> needed.isEmpty() || needed.any { it in depots } } }

    /** The programs the start options name for a platform, the likeliest first: of this branch, of the usual kind, 64-bit. */
    private fun named(starts: List<SteamStart>, platform: String, branch: String): List<String> = starts
        .filter { start ->
            (start.branch.isEmpty() || start.branch == branch) && start.type.lowercase() !in NOT_THE_GAME && !start.type.startsWith("option", true) &&
                if (start.osList.isNotEmpty()) start.osList.split(',').any { it.trim().equals(platform, true) } else start.executable.endsWith(".exe", true) == (platform == WINDOWS)
        }
        .filter { platform != WINDOWS || it.executable.endsWith(".exe", true) }
        .sortedWith(compareBy({ if (it.branch.isEmpty()) 1 else 0 }, { if (it.type.equals("default", true)) 0 else 1 }, { when (it.osArch) { "64" -> 0; "" -> 1; else -> 2 } }))
        .map { it.executable }

    private fun clean(path: String): String = path.trim().trim('"').replace('\\', '/').removePrefix("./").trimStart('/')

    /** A program's name without what only says which processor it is for. */
    private fun stem(path: String): String = path.substringAfterLast('/').lowercase().removeSuffix(".exe").replace(Regex("arm64|aarch64|x86_64|x86|x64|win64|win32|64|32"), "").filter { it.isLetterOrDigit() }

    /**
     * The programs of an installed game. The header of each program has the last word about its platform. When nothing is found (Steam's data is missing or wrong) the answer
     * is the platform the files were downloaded for, so an installed game always has one.
     */
    fun ofInstalled(game: InstalledSteamGame, starts: List<SteamStart>, own: Map<String, Set<Long>>, registryWindows: List<String>, registryLinux: List<String>): List<SteamProgram> {
        val found = complete(find(fileNames(game), starts, registryWindows, registryLinux, game.branch), game.manifests.keys, own).mapNotNull { program -> confirmed(game.folder, program) }.distinctBy { it.platform }
        if (found.any { depotPlatform(it.platform) == game.platform }) return found
        // The files were downloaded for this platform, and the search the shortcuts use finds a program for it.
        val searched = InstalledProgramCheck.has(game.platform, game.folder)
        return if (found.isEmpty() || searched) (found + SteamProgram(game.platform, "")) else found
    }

    private fun confirmed(folder: File, program: SteamProgram): SteamProgram? {
        val file = File(folder, program.path)
        if (!file.isFile) return null
        if (program.platform == LINUX) return program.takeIf { ExecutableKind.of(file).isLinux }
        val arm64 = WindowsExecutable.detect(file) == WindowsExecutable.Architecture.ARM64
        return SteamProgram(if (arm64) WINDOWS_ARM64 else WINDOWS, program.path).takeIf { arm64 || program.platform == WINDOWS }
    }

    /** The files of an installed game: as Steam's own lists of the build say (they are kept beside the game), else those in its folder, a few levels deep. */
    fun fileNames(game: InstalledSteamGame): List<String> = listed(game) ?: game.folder.walkTopDown().maxDepth(4).onEnter { it.name != ".DepotDownloader" }
        .filter { it.isFile }.map { it.relativeTo(game.folder).path }.toList()

    /** Steam's file lists of the installed build, or null when one of them is missing. */
    fun listed(game: InstalledSteamGame): List<String>? {
        val folder = File(game.folder, ".DepotDownloader")
        val names = ArrayList<String>()
        for ((depot, manifest) in game.manifests) names += readList(File(folder, "${depot}_$manifest.manifest")) ?: return null
        return names.takeIf { it.isNotEmpty() }
    }

    /** The names in one of Steam's file lists (a depot manifest), or null when it cannot be read. */
    fun readList(file: File): List<String>? = readFileList(file)?.names

    /** As [readList], with the size of the files together. */
    fun readFileList(file: File): SteamFileList? {
        if (!file.isFile) return null
        val read = try { `in`.dragonbra.javasteam.types.DepotManifest.loadFromFile(file.path) } catch (e: Exception) { null } ?: return null
        return SteamFileList(read.files.map { it.fileName }, read.files.sumOf { it.totalSize })
    }
}
