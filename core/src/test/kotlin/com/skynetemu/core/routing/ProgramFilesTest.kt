package com.skynetemu.core.routing

import com.skynetemu.core.api.fixtures.HeaderFixtures as H
import com.skynetemu.core.api.routing.CpuArchitecture
import com.skynetemu.core.api.routing.ExecutableEntry
import com.skynetemu.core.api.routing.ExecutableFormat
import com.skynetemu.core.api.routing.ExecutableProbe
import com.skynetemu.core.api.routing.GameId
import com.skynetemu.core.api.routing.GameIdentifier
import com.skynetemu.core.api.routing.GameRule
import com.skynetemu.core.api.routing.Identification
import com.skynetemu.core.api.routing.LibcFlavor
import com.skynetemu.core.api.routing.VersionFileRule
import com.skynetemu.core.api.routing.VersionRule
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgramFilesTest {
    private val dir: File = Files.createTempDirectory("probe").toFile()

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun put(relative: String, bytes: ByteArray): File {
        val file = File(dir, relative)
        file.parentFile.mkdirs()
        file.writeBytes(bytes)
        return file
    }

    @Test
    fun probesARealFile() {
        val info = ProgramFiles.probe(put("g/prog", H.elf(H.ELF_AARCH64, 64, H.BIONIC_LOADER)))
        assertEquals(ExecutableFormat.ELF, info.format)
        assertEquals(CpuArchitecture.ARM64, info.architecture)
        assertEquals(LibcFlavor.BIONIC, info.libc)
        assertEquals("prog", info.fileName)
    }

    @Test
    fun missingFileAndDirectoryAreMissing() {
        assertEquals(ExecutableFormat.MISSING, ProgramFiles.probe(File(dir, "nope")).format)
        assertEquals(ExecutableFormat.MISSING, ProgramFiles.probe(dir).format)
    }

    @Test
    fun readsOnlyTheHeaderBoundFromALargeFile() {
        // A PE whose header lies beyond the bound inside a big file is not reached: the reader stops at HEADER_BYTES.
        val big = H.pe(H.PE_X64, lfanew = ExecutableProbe.HEADER_BYTES + 100, size = ExecutableProbe.HEADER_BYTES * 4)
        val info = ProgramFiles.probe(put("big.exe", big))
        assertEquals(CpuArchitecture.UNKNOWN, info.architecture)
        assertTrue(info.notes.isNotEmpty())
    }

    @Test
    fun locationFactsComeFromRoots() {
        val roots = LocationRoots(sharedStorage = listOf(dir.path + "/shared"), managedLibraries = listOf(dir.path + "/lib/"))
        assertTrue(ProgramFiles.probe(put("shared/a", H.script()), roots).location.onSharedStorage)
        val managed = ProgramFiles.probe(put("lib/g/a", H.script()), roots).location
        assertTrue(managed.insideManagedLibrary)
        assertFalse(managed.onSharedStorage)
        assertFalse(ProgramFiles.probe(put("libx/a", H.script()), roots).location.insideManagedLibrary)
    }

    @Test
    fun folderViewResolvesIgnoringCaseAndBoundsReads() {
        put("Game/Data/Integrity.JSON", "0123456789".toByteArray())
        val view = FileFolderView()
        assertTrue(view.exists(File(dir, "game/data/integrity.json").path))
        assertFalse(view.exists(File(dir, "game/data").path)) // a folder is not a file
        assertEquals("0123", view.readText(File(dir, "game/data/integrity.json").path, 4, fromEnd = false))
        assertEquals("6789", view.readText(File(dir, "GAME/DATA/INTEGRITY.JSON").path, 4, fromEnd = true))
        assertEquals("0123456789", view.readText(File(dir, "game/data/integrity.json").path, 100, fromEnd = true))
        assertEquals(null, view.readText(File(dir, "game/none").path, 4, fromEnd = false))
    }

    @Test
    fun inspectorIdentifiesFromRealFolderLayout() {
        val rule = GameRule(
            GameId("alpha"), "Alpha", listOf(ExecutableEntry("Bin/alpha", "n")),
            versions = listOf(
                VersionRule("1.x", versionFile = VersionFileRule("integrity.json", 0, 64, "v=([0-9.]+)", "1.0", "2.0")),
                VersionRule("0.x", isDefault = true),
            ),
        )
        put("alpha/integrity.json", "junk v=1.2".toByteArray())
        val program = put("alpha/BIN/alpha", H.elf(H.ELF_X86_64, 64, H.GLIBC_LOADER_X64))
        val ref = ProgramInspector(GameIdentifier(listOf(rule))).inspect(program)
        assertEquals("1.x", ref.identity?.version)
        assertEquals(File(dir, "alpha").path, ref.identity?.root)
        val other = ProgramInspector(GameIdentifier(listOf(rule))).inspect(put("elsewhere/alpha", H.elf(H.ELF_X86_64, 64, H.GLIBC_LOADER_X64)))
        assertEquals(Identification.Unknown, other.identification)
    }
}
