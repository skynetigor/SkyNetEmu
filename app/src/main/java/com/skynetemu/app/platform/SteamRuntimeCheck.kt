package com.skynetemu.app.platform

import android.os.Environment
import com.skynetemu.app.games.GameAdapters
import com.winlator.cmod.container.Container
import com.winlator.cmod.core.FileUtils
import com.winlator.cmod.linux.LinuxSteamGames
import java.io.File

/**
 * Which Steam Linux Runtime a Steam game needs and whether it is really installed, checked before the game's session starts.
 * Steam can leave a runtime "downloaded and staged, never committed": an empty folder and a manifest that says nothing is installed.
 * The game then fails inside the launcher with only a line in steam-game-launch.log. Reads files only; writes nothing.
 */
object SteamRuntimeCheck {
    /** A Steam tool that has a folder under steamapps/common and an appmanifest. */
    class Runtime(val appId: String, val folder: String, val label: String)

    /** A runtime the game needs and why it does not count as installed. */
    class Problem(val runtime: Runtime, val unfinished: Boolean)

    val SCOUT = Runtime("1070560", "SteamLinuxRuntime", "scout")
    val SOLDIER = Runtime("1391110", "SteamLinuxRuntime_soldier", "soldier")
    val SNIPER = Runtime("1628350", "SteamLinuxRuntime_sniper", "sniper")

    /**
     * The runtimes the game needs: scout for a game whose adapter lists old libraries from it (the launcher stops without them).
     * Soldier is never required by this app's launcher; sniper has bundled copies of what the bridge takes from it.
     */
    @JvmStatic
    fun needed(appId: String): List<Runtime> {
        val game = GameAdapters.steamBridgeGame(appId)
        return if (game != null && game.legacyLibraries.isNotEmpty()) listOf(SCOUT) else emptyList()
    }

    /** What is missing or half installed for this installed game; empty when everything it needs is there. */
    @JvmStatic
    fun problems(container: Container, game: LinuxSteamGames.Game): List<Problem> {
        val out = ArrayList<Problem>()
        for (runtime in needed(game.appId)) {
            val libraries = GameAdapters.steamBridgeGame(game.appId)!!.legacyLibraries
            // The library of the game, and the container's own Steam (where the direct bridge looks for the runtime).
            val places = listOf(game.library, LinuxSteamGames.steamRoot(container))
            var installed = false
            var unfinished = false
            for ((index, place) in places.withIndex()) {
                val files = hasFiles(place, runtime, libraries)
                val stuck = stuckManifest(File(place, "steamapps/appmanifest_${runtime.appId}.acf"))
                if (files && !stuck) { installed = true; break }
                if (index == 0 && stuck) unfinished = true
            }
            if (!installed) out.add(Problem(runtime, unfinished))
        }
        return out
    }

    /** The runtimes missing for any installed game of the container, for example "scout" (Settings). */
    @JvmStatic
    fun missingLabels(container: Container): List<String> {
        val labels = LinkedHashSet<String>()
        for (game in LinuxSteamGames.installed(container).values)
            for (problem in problems(container, game)) labels.add(problem.runtime.label)
        return labels.toList()
    }

    private fun hasFiles(library: File, runtime: Runtime, needed: List<String>): Boolean {
        val folder = File(library, "steamapps/common/${runtime.folder}")
        if (runtime === SCOUT) return needed.all { File(folder, "steam-runtime/$it").isFile }
        val children = folder.list()
        return children != null && children.isNotEmpty()
    }

    private fun stuckManifest(manifest: File): Boolean {
        if (!manifest.isFile) return false
        val text = FileUtils.readString(manifest) ?: return false
        return manifestStuck(text)
    }

    private val PAIR = Regex("\"([^\"]+)\"\\s+\"([^\"]*)\"")
    private val NO_DEPOTS = Regex("\"InstalledDepots\"\\s*\\{\\s*\\}", RegexOption.IGNORE_CASE)

    /** A manifest that is not fully installed (StateFlags bit 4), or says nothing is on disk and no depot is installed. */
    internal fun manifestStuck(text: String): Boolean {
        var flags: Int? = null
        var size: Long? = null
        for (m in PAIR.findAll(text)) {
            when (m.groupValues[1].lowercase()) {
                "stateflags" -> if (flags == null) flags = m.groupValues[2].trim().toIntOrNull()
                "sizeondisk" -> if (size == null) size = m.groupValues[2].trim().toLongOrNull()
            }
        }
        if (flags != null && (flags and 4) == 0) return true
        return size == 0L && NO_DEPOTS.containsMatchIn(text)
    }

    /**
     * The message the launcher script printed just before it stopped (its fail function: "SkyNetEmu: ..."), from the last launch
     * of this app in steam-game-launch.log; null when the last lines are not such a message.
     */
    @JvmStatic
    fun launcherMessage(appId: String): String? {
        val log = File(Environment.getExternalStorageDirectory(), "Winlator/logs/steam-game-launch.log")
        if (!log.isFile) return null
        val tail = try {
            java.io.RandomAccessFile(log, "r").use { f ->
                val start = maxOf(0L, f.length() - 65536)
                f.seek(start)
                val bytes = ByteArray((f.length() - start).toInt())
                f.readFully(bytes)
                String(bytes, Charsets.UTF_8)
            }
        } catch (e: java.io.IOException) { return null }
        val lines = tail.lines()
        val header = lines.indexOfLast { it.startsWith("== ") && it.endsWith("appid=$appId") }
        if (header < 0) return null
        val exit = (header + 1 until lines.size).firstOrNull { lines[it].startsWith("exit: ") } ?: return null
        val last = (exit - 1 downTo header + 1).map { lines[it] }.firstOrNull { it.isNotBlank() } ?: return null
        if (!last.startsWith("SkyNetEmu: ")) return null
        return last.removePrefix("SkyNetEmu: ").trim().take(400)
    }
}
