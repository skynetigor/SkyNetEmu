package com.skynetemu.core.routing

import com.skynetemu.core.api.routing.ExecutableInfo
import com.skynetemu.core.api.routing.ExecutableProbe
import com.skynetemu.core.api.routing.FolderView
import com.skynetemu.core.api.routing.GameIdentifier
import com.skynetemu.core.api.routing.LocationFacts
import com.skynetemu.core.api.routing.ProgramRef
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets

/**
 * Where the app keeps things, as path prefixes (with `/` separators): used to fill the [LocationFacts] of a picked file.
 * Plain data; the app builds it from its storage and library settings.
 */
data class LocationRoots(
    val sharedStorage: List<String> = emptyList(),
    val managedLibraries: List<String> = emptyList(),
) {
    fun factsFor(path: String): LocationFacts {
        val normal = path.replace('\\', '/')
        fun inside(roots: List<String>) = roots.any {
            val root = it.replace('\\', '/').trimEnd('/')
            root.isNotEmpty() && (normal == root || normal.startsWith("$root/"))
        }
        return LocationFacts(path = normal, onSharedStorage = inside(sharedStorage), insideManagedLibrary = inside(managedLibraries))
    }
}

/** The thin file reader of the routing pipeline: bounded reads that feed the pure [ExecutableProbe]. */
object ProgramFiles {
    /** Reads at most [ExecutableProbe.HEADER_BYTES] bytes of [file] and probes them; a missing or unreadable file gives `MISSING`. */
    fun probe(file: File, roots: LocationRoots = LocationRoots()): ExecutableInfo {
        val location = roots.factsFor(file.path)
        if (!file.isFile) return ExecutableProbe.missing(file.name, location)
        return try {
            FileInputStream(file).use { input ->
                val buffer = ByteArray(ExecutableProbe.HEADER_BYTES)
                var filled = 0
                while (filled < buffer.size) {
                    val n = input.read(buffer, filled, buffer.size - filled)
                    if (n < 0) break
                    filled += n
                }
                ExecutableProbe.parse(buffer.copyOf(filled), file.name, location)
            }
        } catch (e: IOException) {
            ExecutableProbe.missing(file.name, location, "cannot read: ${e.message}")
        } catch (e: SecurityException) {
            ExecutableProbe.missing(file.name, location, "cannot read: ${e.message}")
        }
    }
}

/**
 * [FolderView] over a real folder tree. Paths are resolved segment by segment ignoring case (the game files may come from
 * case-insensitive storage), reads are bounded by the caller's limit.
 */
class FileFolderView : FolderView {
    override fun exists(path: String): Boolean = resolve(path)?.isFile == true

    override fun readText(path: String, limit: Int, fromEnd: Boolean): String? {
        val file = resolve(path)?.takeIf { it.isFile } ?: return null
        return try {
            RandomAccessFile(file, "r").use { input ->
                val count = minOf(file.length(), limit.toLong().coerceAtLeast(0)).toInt()
                val bytes = ByteArray(count)
                input.seek(if (fromEnd) file.length() - count else 0)
                input.readFully(bytes)
                String(bytes, StandardCharsets.ISO_8859_1)
            }
        } catch (e: IOException) {
            null
        }
    }

    private fun resolve(path: String): File? {
        val absolute = path.startsWith("/")
        var current = File(if (absolute) "/" else ".")
        for (part in path.replace('\\', '/').split('/')) {
            if (part.isEmpty()) continue
            val exact = File(current, part)
            current = if (exact.exists()) exact else {
                current.listFiles()?.firstOrNull { it.name.equals(part, ignoreCase = true) } ?: return null
            }
        }
        return current
    }
}

/** Probe, then identify: the data side of the creation flow (step 2 and 3 of section 5a), without the routing step. */
class ProgramInspector(private val identifier: GameIdentifier, private val roots: LocationRoots = LocationRoots()) {
    private val folders = FileFolderView()

    fun inspect(file: File): ProgramRef {
        val info = ProgramFiles.probe(file, roots)
        return ProgramRef(info, identifier.identify(info, folders))
    }
}
