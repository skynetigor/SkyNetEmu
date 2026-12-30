package com.skynetemu.app.launch.linux

import com.skynetemu.app.games.GameAdapters
import com.skynetemu.app.setup.ProgramResolver
import com.winlator.cmod.core.ElfLibraries
import com.winlator.cmod.core.ExecutableKind
import java.io.File

/**
 * The Steam games the bridge starts. A game with an adapter (`com.skynetemu.games.<game>`, found through `GameAdapters`) is described by it: library folders, scout and
 * sniper libraries, per-game shims, CS2's TSO switches, the working directories. Any other game with a 64-bit Linux program is described by [installed], from its files.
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
    private val SCOUT_FOLDERS = listOf("lib/x86_64-linux-gnu", "usr/lib/x86_64-linux-gnu")

    /** Libraries the system always has in its own version: scout's are older than what the drivers need. */
    private val SYSTEM = Regex("^(ld-linux|libc\\.|libm\\.|libdl\\.|librt\\.|libpthread\\.|libutil\\.|libresolv\\.|libnsl\\.|libstdc\\+\\+|libgcc_s|libGL|libEGL|libvulkan|libdrm).*")
    private const val MOST_LIBRARIES = 600

    /** The x86-64 program that [entry] (the file Steam starts: a program, or a script that starts one) runs, or null: a 32-bit game, or a script nothing is known of. */
    @JvmStatic
    fun program(entry: File): File? = when (ExecutableKind.of(entry)) {
        ExecutableKind.LINUX_X64 -> entry
        ExecutableKind.LINUX_SCRIPT -> ProgramResolver.resolveScript(entry)?.takeIf { it.kind == ExecutableKind.LINUX_X64 }?.file
        else -> null
    }

    /**
     * A game no adapter knows, as its files describe it; null when its program is not a 64-bit Linux one.
     * @param root the install folder, [entry] the file in it that Steam starts
     * @param system the library folder of the x86-64 root filesystem, [scout] Valve's old runtime (`.../steam-runtime`): the libraries the game needs and the system does not
     * have come from there
     */
    @JvmStatic
    fun installed(appId: String, root: File, entry: File, system: File, scout: File): SteamBridgeGame? {
        val program = program(entry) ?: return null
        val executable = relative(root, program) ?: return null
        val folder = executable.substringBeforeLast('/', "")
        val folders = (listOf(folder, "") + LIBRARY_FOLDERS.filter { File(root, it).isDirectory }).distinct()
        val own = folders.flatMap { name -> File(root, name).listFiles()?.filter { it.isFile && ".so" in it.name }.orEmpty() }.take(MOST_LIBRARIES)
        val needed = LinkedHashSet<String>()
        (listOf(program) + own).forEach { needed += ElfLibraries.needed(it) }
        return SteamBridgeGame(
            appId, root.name, executable, relative(root, entry).takeIf { it != executable }, steamIpc = true, libraryDirs = folders,
            legacyLibraries = fromScout(needed, own.map { it.name }.toSet(), system, scout), workingDir = "", mapRoot = true,
            // SDL finds the pad through its own variable; a game without it looks through /dev/input.
            gamepadInDevInput = (needed + own.map { it.name }).none { it.startsWith("libSDL") },
        )
    }

    /** The libraries of [needed] that neither the game nor the system has and Valve's old runtime does, with the ones those need in turn. */
    private fun fromScout(needed: Set<String>, own: Set<String>, system: File, scout: File): List<String> {
        val found = LinkedHashMap<String, String>()
        val open = ArrayDeque(needed)
        val seen = HashSet(needed)
        while (open.isNotEmpty()) {
            val name = open.removeFirst()
            if (name in own || SYSTEM.matches(name) || File(system, name).exists()) continue
            val place = SCOUT_FOLDERS.firstOrNull { File(scout, "$it/$name").isFile } ?: continue
            found[name] = "$place/$name"
            for (next in ElfLibraries.needed(File(scout, "$place/$name"))) if (seen.add(next)) open.add(next)
        }
        return found.values.toList()
    }

    private fun relative(root: File, file: File): String? {
        val base = root.canonicalPath + "/"
        return file.canonicalPath.takeIf { it.startsWith(base) }?.removePrefix(base)
    }
}
