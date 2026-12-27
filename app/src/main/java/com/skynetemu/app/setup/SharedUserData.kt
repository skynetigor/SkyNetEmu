package com.skynetemu.app.setup

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * A game's saves must not live in a Wine prefix: every Wine build has a prefix of its own, so a game that moves to another build's environment would leave them behind.
 * In an environment the app made, the folders where games keep their data (Documents, Saved Games, AppData's Roaming, LocalLow and Local) are links to one folder that every such
 * environment shares. A link is relative, so it resolves the same from the host and from inside the Wine file system, and deleting an environment removes only the link
 * (`FileUtils.delete` does not follow it). The registry is not shared: it stays in the prefix.
 */
object SharedUserData {
    /** Where, inside a prefix's user folder, each shared folder is, and its name in the shared folder. */
    class Folder(val relative: String, val shared: String)

    val FOLDERS: List<Folder> = listOf(
        Folder("Documents", "Documents"),
        Folder("Saved Games", "Saved Games"),
        Folder("AppData/Roaming", "AppData-Roaming"),
        Folder("AppData/LocalLow", "AppData-LocalLow"),
        Folder("AppData/Local", "AppData-Local"),
    )

    class Result(val linked: Int, val merged: Int, val kept: Int, val problems: List<String>)

    /** The shared folder, beside the environments in the image's home folder. */
    @JvmStatic
    fun sharedRoot(container: com.winlator.cmod.container.Container): File = File(container.rootDir.parentFile, "userdata-shared")

    /**
     * Links the save folders of a Windows environment the app made (its extra `autoCreated`); an environment the user made is left as it is. Does nothing when the prefix has
     * no user folder yet. Logs what it did; never throws. Returns null when nothing applied.
     */
    @JvmStatic
    fun linkContainer(container: com.winlator.cmod.container.Container): Result? {
        if (container.isLinux || container.getExtra(com.winlator.cmod.container.EnvironmentProvider.EXTRA_AUTO_CREATED) != "1") return null
        val userDir = File(container.rootDir, ".wine/drive_c/users/" + com.winlator.cmod.xenvironment.ImageFs.USER)
        if (!userDir.isDirectory) return null
        return try {
            link(userDir, sharedRoot(container), container.id.toString()).also {
                if (it.linked > 0 || it.problems.isNotEmpty())
                    android.util.Log.i("SharedUserData", "Environment ${container.id}: linked ${it.linked}, merged ${it.merged} files, kept ${it.kept} older copies" +
                        (if (it.problems.isEmpty()) "" else ", problems: " + it.problems))
            }
        } catch (e: Exception) {
            android.util.Log.w("SharedUserData", "Environment ${container.id}: not linked: $e")
            null
        }
    }

    /**
     * Makes the shared folders links in [userDir] (the prefix's `drive_c/users/<name>`), merging what is there into [sharedRoot] first. Safe to repeat: a folder that is already a link
     * is left alone. A file that exists in both places: the newer stays, and the older one is kept beside it as `name.from-<tag>` (nothing is ever deleted). A folder whose merge
     * fails is left as it was. Call while the environment's Wine is not running.
     */
    @JvmStatic
    fun link(userDir: File, sharedRoot: File, tag: String): Result {
        var linked = 0; var merged = 0; var kept = 0
        val problems = ArrayList<String>()
        for (folder in FOLDERS) {
            val here = File(userDir, folder.relative)
            val shared = File(sharedRoot, folder.shared)
            try {
                if (Files.isSymbolicLink(here.toPath())) continue
                shared.mkdirs()
                if (here.isDirectory) {
                    val counts = mergeInto(here.toPath(), shared.toPath(), tag)
                    merged += counts.first; kept += counts.second
                    deleteTree(here.toPath())
                } else if (here.exists()) {
                    problems.add("${folder.relative} is not a folder"); continue
                }
                here.parentFile?.mkdirs()
                Files.createSymbolicLink(here.toPath(), relativeTo(here, shared))
                linked++
            } catch (e: IOException) {
                problems.add("${folder.relative}: ${e.message}")
            } catch (e: UnsupportedOperationException) {
                problems.add("${folder.relative}: links are not supported here")
            }
        }
        return Result(linked, merged, kept, problems)
    }

    /** The link's target as a relative path from the link's own folder. */
    private fun relativeTo(link: File, target: File): Path =
        link.absoluteFile.toPath().normalize().parent.relativize(target.absoluteFile.toPath().normalize())

    /** Copies every file of [from] into [to] that [to] does not have; for one it has, the newer stays and the older is kept as `name.from-tag`. Returns (files copied, conflicts kept). */
    private fun mergeInto(from: Path, to: Path, tag: String): Pair<Int, Int> {
        var copied = 0; var conflicts = 0
        Files.walk(from).use { stream ->
            for (path in stream.iterator()) {
                if (path == from) continue
                val target = to.resolve(from.relativize(path).toString())
                if (Files.isSymbolicLink(path)) continue
                if (Files.isDirectory(path)) { Files.createDirectories(target); continue }
                if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                    Files.createDirectories(target.parent)
                    Files.copy(path, target, StandardCopyOption.COPY_ATTRIBUTES)
                    copied++
                } else if (Files.size(path) != Files.size(target) || !sameBytes(path, target)) {
                    val newer = Files.getLastModifiedTime(path) > Files.getLastModifiedTime(target)
                    val keepAs = target.resolveSibling(target.fileName.toString() + ".from-" + tag)
                    if (newer) {
                        Files.move(target, keepAs, StandardCopyOption.REPLACE_EXISTING)
                        Files.copy(path, target, StandardCopyOption.COPY_ATTRIBUTES)
                    } else {
                        Files.copy(path, keepAs, StandardCopyOption.REPLACE_EXISTING)
                    }
                    conflicts++
                }
            }
        }
        return copied to conflicts
    }

    private fun sameBytes(a: Path, b: Path): Boolean {
        Files.newInputStream(a).buffered().use { x ->
            Files.newInputStream(b).buffered().use { y ->
                while (true) {
                    val p = x.read(); val q = y.read()
                    if (p != q) return false
                    if (p < 0) return true
                }
            }
        }
    }

    private fun deleteTree(root: Path) {
        Files.walk(root).use { stream ->
            stream.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) }
        }
    }
}
