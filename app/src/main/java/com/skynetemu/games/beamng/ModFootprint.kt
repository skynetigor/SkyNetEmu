package com.skynetemu.games.beamng

import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes

/**
 * What a BeamNG feature leaves in the game's user folder (`<-userpath>/current`): exact paths below it and the registry entries that activate
 * them. Removal deletes these paths and nothing else: never a folder such as `mods` or `settings`, never a link, never by name pattern.
 */
class ModFootprint(
    /** Single files, relative to the folder. */
    val files: List<String> = emptyList(),
    /** Folders removed with everything in them. */
    val trees: List<String> = emptyList(),
    /** Folders that belong to the feature: the files directly in them go, and the folder when it is empty afterwards. */
    val looseFilesIn: List<String> = emptyList(),
    /** Registry paths (lower case, `/` separators, a leading `/`): an entry whose path equals one or lies below it goes; one ending in `/` is a folder prefix. */
    val registryPaths: List<String> = emptyList(),
) {
    fun matchesRegistry(path: String): Boolean = registryPaths.any { p -> if (p.endsWith("/")) path.startsWith(p) else path == p || path.startsWith("$p/") }
}

/** What a removal did: [removed] describes each thing that went, [failed] each thing that could not (and is left as it was). */
class RemovalReport(val removed: List<String>, val failed: List<String>) {
    val nothingHappened get() = removed.isEmpty() && failed.isEmpty()
}

object ModRemoval {
    private const val REGISTRY = "mods/db.json"

    /** Removes [footprint] from the game's user folder [current]. Idempotent: a second call finds nothing. Never throws for a file problem. */
    @JvmStatic
    fun apply(current: File, footprint: ModFootprint): RemovalReport {
        val removed = ArrayList<String>()
        val failed = ArrayList<String>()
        for (rel in footprint.files) {
            val path = current.toPath().resolve(rel)
            if (!exists(path)) continue
            if (Files.isSymbolicLink(path) || Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) { failed.add("$rel is a link or a folder, left alone"); continue }
            try { Files.delete(path); removed.add(rel) } catch (e: IOException) { failed.add("$rel: ${e.message}") }
        }
        for (rel in footprint.trees) {
            val path = current.toPath().resolve(rel)
            if (!exists(path)) continue
            if (Files.isSymbolicLink(path)) { failed.add("$rel is a link, left alone"); continue }
            try { deleteTree(path); removed.add("$rel/") } catch (e: IOException) { failed.add("$rel: ${e.message}") }
        }
        for (rel in footprint.looseFilesIn) {
            val dir = current.toPath().resolve(rel)
            if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) continue
            try {
                Files.newDirectoryStream(dir).use { children ->
                    for (child in children) {
                        if (Files.isSymbolicLink(child) || !Files.isRegularFile(child, LinkOption.NOFOLLOW_LINKS)) continue
                        try { Files.delete(child); removed.add("$rel/${child.fileName}") } catch (e: IOException) { failed.add("$rel/${child.fileName}: ${e.message}") }
                    }
                }
                Files.newDirectoryStream(dir).use { if (!it.iterator().hasNext()) Files.delete(dir) }
            } catch (e: IOException) {
                failed.add("$rel: ${e.message}")
            }
        }
        if (footprint.registryPaths.isNotEmpty()) dropRegistryEntries(File(current, REGISTRY), footprint, removed, failed)
        return RemovalReport(removed, failed)
    }

    private fun exists(path: Path) = Files.exists(path, LinkOption.NOFOLLOW_LINKS)

    /** Deletes a folder and its content; links inside it are deleted as links, never followed. */
    private fun deleteTree(root: Path) {
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult { Files.delete(file); return FileVisitResult.CONTINUE }
            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                if (exc != null) throw exc
                Files.delete(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }

    private fun dropRegistryEntries(db: File, footprint: ModFootprint, removed: MutableList<String>, failed: MutableList<String>) {
        if (!db.isFile) return
        try {
            val text = String(db.readBytes(), StandardCharsets.UTF_8)
            when (val result = ModRegistry.withoutEntries(text) { _, path -> footprint.matchesRegistry(path) }) {
                ModRegistry.Result.Unchanged -> {}
                is ModRegistry.Result.Unreadable -> failed.add("$REGISTRY left unchanged: ${result.reason}")
                is ModRegistry.Result.Changed -> {
                    val temp = File(db.parentFile, "db.json.skynet-tmp")
                    temp.writeBytes(result.text.toByteArray(StandardCharsets.UTF_8))
                    Files.move(temp.toPath(), db.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    result.removed.forEach { removed.add("$REGISTRY entry $it") }
                }
            }
        } catch (e: IOException) {
            failed.add("$REGISTRY: ${e.message}")
        }
    }
}
