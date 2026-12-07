package com.skynetemu.app.routing

import com.skynetemu.core.api.fixtures.HeaderFixtures as H
import com.skynetemu.core.api.routing.ProgramRef
import com.skynetemu.core.routing.LocationRoots
import com.skynetemu.core.routing.ProgramInspector
import com.winlator.cmod.gameprofile.GameProfile
import java.io.File
import java.nio.file.Files

/** Shared helpers of the routing tests: the real registry files and real folder layouts built from synthetic headers. */
class RoutingTestSupport : AutoCloseable {
    /** Root of the temporary layouts; a "managed library" folder lives at [library]. */
    val root: File = Files.createTempDirectory("routing").toFile()
    val library: File = File(root, "managed-library")

    val roots = LocationRoots(managedLibraries = listOf(library.path))

    fun put(relative: String, bytes: ByteArray?): File {
        val file = File(root, relative)
        if (bytes != null) {
            file.parentFile.mkdirs()
            file.writeBytes(bytes)
        }
        return file
    }

    fun inspect(file: File, profiles: List<GameProfile> = registry()): ProgramRef =
        ProgramInspector(RegistryProfiles.identifier(profiles), roots).inspect(file)

    override fun close() {
        root.deleteRecursively()
    }

    companion object {
        /** The real registry files, parsed with the production parser. Gradle runs unit tests from the module directory. */
        val GAMES = File("src/main/assets/registry/games")

        fun registry(): List<GameProfile> {
            val files = GAMES.listFiles { _, name -> name.endsWith(".json") } ?: error("registry games folder not found: ${GAMES.absolutePath}")
            return files.sortedBy { it.name }.map {
                GameProfile.parse(it.readText(Charsets.UTF_8)) ?: error("cannot parse ${it.name}")
            }
        }

        const val INTEGRITY = "integrity.json"

        fun integrity(version: String): ByteArray = H.text("{\"files\":[],\"version\": \"$version\"}")
    }
}
