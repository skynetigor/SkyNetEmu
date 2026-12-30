package com.skynetemu.app.steamlibrary

import com.winlator.cmod.core.ExecutableKind
import java.io.File

/**
 * What a finished Steam install really contains, so the shortcut follows the program and not the platform that was chosen for the download: a "Linux" install that has no Linux
 * program but does have a Windows one is a Windows game (and the reverse). Looks at the files only, a few levels deep, and stops as soon as the question is settled.
 */
object InstalledProgramCheck {
    private const val MAX_DEPTH = 4
    private const val MAX_ENTRIES = 40_000

    class Result(val platform: String, val note: String?)

    /** The platform to record for an install of [declared] ("linux" or "windows") in [folder], and a sentence for the user when it differs. */
    @JvmStatic
    fun check(declared: String, folder: File): Result {
        if (declared != "linux" && declared != "windows") return Result(declared, null)
        val found = scan(folder)
        return when {
            declared == "linux" && !found.linux && found.windows ->
                Result("windows", "Steam sent Windows files for this game, so its shortcut is a Windows one.")
            declared == "windows" && !found.windows && found.linux ->
                Result("linux", "Steam sent Linux files for this game, so its shortcut is a Linux one.")
            else -> Result(declared, null)
        }
    }

    /** Whether [folder] has some program for [platform] ("linux" or "windows"), as [check] looks for it. */
    fun has(platform: String, folder: File): Boolean = scan(folder).let { if (platform == "linux") it.linux else it.windows }

    private class Found(var linux: Boolean = false, var windows: Boolean = false)

    private fun scan(root: File): Found {
        val found = Found()
        var seen = 0
        var level = listOf(root)
        for (depth in 0..MAX_DEPTH) {
            val next = ArrayList<File>()
            for (dir in level) {
                val children = dir.listFiles() ?: continue
                for (file in children) {
                    if (++seen > MAX_ENTRIES) return found
                    if (file.isDirectory) {
                        if (!file.name.startsWith(".")) next.add(file)
                    } else when (ExecutableKind.of(file)) {
                        ExecutableKind.WINDOWS -> if (file.name.endsWith(".exe", ignoreCase = true)) found.windows = true
                        ExecutableKind.NONE -> Unit
                        else -> found.linux = true
                    }
                    if (found.linux && found.windows) return found
                }
            }
            level = next
            if (level.isEmpty()) break
        }
        return found
    }
}
