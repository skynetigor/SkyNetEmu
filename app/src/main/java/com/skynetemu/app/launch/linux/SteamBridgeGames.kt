package com.skynetemu.app.launch.linux

import com.skynetemu.app.games.GameAdapters
import com.skynetemu.app.setup.ProgramResolver
import com.winlator.cmod.core.ElfLibraries
import com.winlator.cmod.core.ExecutableKind
import java.io.File

/**
 * The Steam games the bridge starts. A game with an adapter (`com.skynetemu.games.<game>`, found through `GameAdapters`) is described by it: library folders, scout and
 * sniper libraries, per-game shims, CS2's TSO switches, the working directories. Any other game with an x86 Linux program is described by [installed], from its files.
 * The variables the launcher may hand over live in `SteamGameLauncher.BRIDGE_VARIABLES`.
 */
object SteamBridgeGames {
    /** The game of [appId]: its adapter's, or null when no adapter knows it. */
    @JvmStatic
    operator fun get(appId: String): SteamBridgeGame? = GameAdapters.steamBridgeGame(appId)

    private val LIBRARY_FOLDERS = listOf(
        "lib64", "lib/x86_64-linux-gnu", "lib/x86_64", "lib/linux64", "lib/x64", "libs/x86_64", "libs/x64", "bin/linux64", "bin/linux_x64", "bin/x86_64", "bin/x64", "bin64",
        "linux64", "x86_64", "x64", "lib", "libs", "bin",
    )
    private val LIBRARY_FOLDERS_32 = listOf(
        "lib32", "lib/i386-linux-gnu", "lib/i686", "lib/i386", "lib/x86", "lib/linux32", "libs/x86", "bin/linux32", "bin/x86", "bin32", "linux32", "x86", "lib", "libs", "bin",
    )

    private fun architecture(is32: Boolean) = if (is32) "i386-linux-gnu" else "x86_64-linux-gnu"

    /** Libraries the system always has in its own version: scout's are older than what the drivers need. */
    private val SYSTEM = Regex("^(ld-linux|libc\\.|libm\\.|libdl\\.|librt\\.|libpthread\\.|libutil\\.|libresolv\\.|libnsl\\.|libstdc\\+\\+|libgcc_s|libGL|libEGL|libvulkan|libdrm).*")
    private const val MOST_LIBRARIES = 600

    private val KINDS = setOf(ExecutableKind.LINUX_X64, ExecutableKind.LINUX_X86)

    /** The x86 program that [entry] (the file Steam starts: a program, or a script that starts one) runs, or null: a script nothing is known of. */
    @JvmStatic
    fun program(entry: File): File? = when (ExecutableKind.of(entry)) {
        in KINDS -> entry
        ExecutableKind.LINUX_SCRIPT -> ProgramResolver.resolveScript(entry)?.takeIf { it.kind in KINDS }?.file
        else -> null
    }

    /** An adapter's [game], with the old libraries it needs found in its files when it is a 32-bit one that names none (there are dozens of them). */
    @JvmStatic
    fun complete(game: SteamBridgeGame, root: File, rootfs: File, scout: File): SteamBridgeGame {
        if (!game.is32 || game.legacyLibraries.isNotEmpty()) return game
        val own = game.libraryDirs.flatMap { libraries(File(root, it)) }
        // The programs beside the game's too: it starts Feral's message window itself.
        val programs = File(root, game.executable).parentFile?.listFiles { file -> ExecutableKind.of(file) == ExecutableKind.LINUX_X86 }.orEmpty().toList()
        return game.copy(legacyLibraries = fromScout(needed(programs + own), own.map { it.name }.toSet(), rootfs, scout, architecture(true)))
    }

    private fun libraries(folder: File) = folder.listFiles()?.filter { it.isFile && ".so" in it.name }.orEmpty()

    private fun needed(files: List<File>): Set<String> = files.flatMapTo(LinkedHashSet()) { ElfLibraries.needed(it) }

    /**
     * A game no adapter knows, as its files describe it; null when its program is not an x86 Linux one.
     * @param root the install folder, [entry] the file in it that Steam starts
     * @param rootfs the x86 root filesystem, [scout] Valve's old runtime (`.../steam-runtime`): the libraries the game needs and the system does not
     * have come from there
     */
    @JvmStatic
    fun installed(appId: String, root: File, entry: File, rootfs: File, scout: File): SteamBridgeGame? {
        val program = program(entry) ?: return null
        val is32 = ExecutableKind.of(program) == ExecutableKind.LINUX_X86
        val executable = relative(root, program) ?: return null
        val folder = executable.substringBeforeLast('/', "")
        val folders = (listOf(folder, "") + (if (is32) LIBRARY_FOLDERS_32 else LIBRARY_FOLDERS).filter { File(root, it).isDirectory }).distinct()
        val own = folders.flatMap { libraries(File(root, it)) }.take(MOST_LIBRARIES)
        val needed = needed(listOf(program) + own)
        return SteamBridgeGame(
            appId, root.name, executable, relative(root, entry).takeIf { it != executable }, steamIpc = true, libraryDirs = folders,
            legacyLibraries = fromScout(needed, own.map { it.name }.toSet(), rootfs, scout, architecture(is32)), workingDir = "", mapRoot = true,
            // SDL finds the pad through its own variable; a game without it looks through /dev/input.
            gamepadInDevInput = (needed + own.map { it.name }).none { it.startsWith("libSDL") },
            is32 = is32,
        )
    }

    /** A game in a folder of the person's own: what it needs, and the folder. */
    class Own(val game: SteamBridgeGame, val root: File)

    /** The folders inside a game that hold its programs: the game is above them. */
    private val PROGRAM_FOLDERS = setOf("bin", "bin32", "bin64", "binaries", "linux", "linux32", "linux64", "linux_x64", "x86", "x86_64", "x64", "i386", "i686")

    /**
     * The game that [entry] (a program, or the script that starts one) belongs to, started without Steam: as its adapter describes it, else as its files do. Null for
     * what is no x86 Linux program.
     */
    @JvmStatic
    fun own(entry: File, rootfs: File, scout: File): Own? {
        GameAdapters.gameAt(entry)?.let { (game, root) ->
            return Own(complete(game.copy(steamIpc = false), root, rootfs, scout), root)
        }
        val program = program(entry) ?: return null
        var root = entry.absoluteFile.parentFile ?: return null
        while (root.name.lowercase() in PROGRAM_FOLDERS) root = root.parentFile ?: break
        val game = installed(OWN, root, entry, rootfs, scout) ?: return null
        // It starts where its script is, or where it is itself.
        val start = relative(root, entry.absoluteFile.parentFile!!).orEmpty()
        return Own(game.copy(steamIpc = false, workingDir = start), root)
    }

    /** What stands for an application id in the file names of a game no adapter knows. */
    private const val OWN = "own"

    /** Whether the game [entry] starts needs libraries that neither it nor the system has, so that Valve's old runtime has to be there. */
    @JvmStatic
    fun needsScout(entry: File, rootfs: File): Boolean {
        val own = own(entry, rootfs, File(rootfs, "no-runtime")) ?: return false
        if (own.game.legacyLibraries.isNotEmpty()) return true
        val files = own.game.libraryDirs.flatMap { libraries(File(own.root, it)) }.take(MOST_LIBRARIES)
        val system = File(rootfs, "usr/lib/" + architecture(own.game.is32))
        val names = files.map { it.name }.toSet()
        return needed(listOf(File(own.root, own.game.executable)) + files).any { it !in names && !SYSTEM.matches(it) && !File(system, it).exists() }
    }

    /** The libraries of [needed] that neither the game nor the system has and Valve's old runtime does, with the ones those need in turn. */
    private fun fromScout(needed: Set<String>, own: Set<String>, rootfs: File, scout: File, architecture: String): List<String> {
        val system = File(rootfs, "usr/lib/$architecture")
        val folders = listOf("lib/$architecture", "usr/lib/$architecture")
        val found = LinkedHashMap<String, String>()
        val open = ArrayDeque(needed)
        val seen = HashSet(needed)
        while (open.isNotEmpty()) {
            val name = open.removeFirst()
            if (name in own || SYSTEM.matches(name) || File(system, name).exists()) continue
            val place = folders.firstOrNull { File(scout, "$it/$name").isFile } ?: continue
            found[name] = "$place/$name"
            val library = File(scout, "$place/$name")
            // (SDL2_image, for one, loads libpng12 and libjpeg when a picture is opened: they are only named in it)
            for (next in ElfLibraries.needed(library) + ElfLibraries.named(library)) if (seen.add(next)) open.add(next)
        }
        return found.values.toList()
    }

    private fun relative(root: File, file: File): String? {
        if (file.canonicalPath == root.canonicalPath) return ""
        val base = root.canonicalPath + "/"
        return file.canonicalPath.takeIf { it.startsWith(base) }?.removePrefix(base)
    }
}
