package com.skynetemu.core.api.routing

import com.skynetemu.core.api.fixtures.HeaderFixtures as H
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GameIdentifierTest {
    private class MapFolder(private val files: Map<String, String>) : FolderView {
        override fun exists(path: String) = files.keys.any { it.equals(path, ignoreCase = true) }
        override fun readText(path: String, limit: Int, fromEnd: Boolean): String? {
            val text = files.entries.firstOrNull { it.key.equals(path, ignoreCase = true) }?.value ?: return null
            return if (fromEnd) text.takeLast(limit) else text.take(limit)
        }
    }

    private val version = VersionFileRule("integrity.json", head = 0, tail = 256, pattern = "\"version\":\\s*\"([0-9.]+)\"", from = "1.0", until = "2.0")
    private val alpha = GameRule(
        GameId("alpha"), "Alpha",
        executables = listOf(ExecutableEntry("bin/alpha.exe", "w"), ExecutableEntry("Bin64/Alpha.x64", "n")),
        versions = listOf(VersionRule("1.x", versionFile = version), VersionRule("0.x", isDefault = true)),
    )
    private val beta = GameRule(GameId("beta"), "Beta", listOf(ExecutableEntry("run.sh", "n")), requiredSiblings = setOf("beta.marker"))

    private fun info(path: String, format: ExecutableFormat = ExecutableFormat.ELF) =
        ExecutableInfo(fileName = path.substringAfterLast('/'), format = format, location = LocationFacts(path = path))

    @Test
    fun matchesTheEntrySuffixAtASegmentBoundaryIgnoringCase() {
        val id = GameIdentifier(listOf(alpha))
        val hit = id.identify(info("/s/Alpha/BIN/ALPHA.EXE", ExecutableFormat.PE)) as Identification.Identified
        assertEquals("/s/Alpha", hit.identity.root)
        assertEquals("w", hit.identity.group)
        assertEquals(Identification.Unknown, id.identify(info("/s/Alpha/xbin/alpha.exe", ExecutableFormat.PE)))
        assertEquals(Identification.Unknown, id.identify(info("/s/Alpha/alpha.exe", ExecutableFormat.PE)))
    }

    @Test
    fun sameFileNameInAnotherFolderIsUnknown() {
        val id = GameIdentifier(listOf(alpha))
        assertEquals(Identification.Unknown, id.identify(info("/downloads/Alpha.x64")))
        assertTrue(id.identify(info("/g/Bin64/Alpha.x64")) is Identification.Identified)
    }

    @Test
    fun versionFromFileThenDefaultThenNone() {
        val id = GameIdentifier(listOf(alpha))
        val withFile = MapFolder(mapOf("/g/integrity.json" to "{\"a\":1,\"version\": \"1.4.2\"}"))
        val v1 = (id.identify(info("/g/Bin64/Alpha.x64"), withFile) as Identification.Identified).identity
        assertEquals("1.x", v1.version)
        assertEquals("version-file 1.4.2", v1.versionHow)
        val outOfRange = MapFolder(mapOf("/g/integrity.json" to "{\"version\": \"3.0\"}"))
        val v0 = (id.identify(info("/g/Bin64/Alpha.x64"), outOfRange) as Identification.Identified).identity
        assertEquals("0.x", v0.version)
        assertEquals("default", v0.versionHow)
        val none = GameIdentifier(listOf(GameRule(GameId("gamma"), "G", listOf(ExecutableEntry("g", "n")))))
        val g = (none.identify(info("/x/g")) as Identification.Identified).identity
        assertEquals(null, g.version)
        assertEquals("none", g.versionHow)
    }

    @Test
    fun requiredSiblingsDecide() {
        val id = GameIdentifier(listOf(beta))
        val program = info("/b/run.sh", ExecutableFormat.SCRIPT)
        assertEquals(Identification.Unknown, id.identify(program, FolderView.EMPTY))
        assertTrue(id.identify(program, MapFolder(mapOf("/b/BETA.marker" to ""))) is Identification.Identified)
    }

    @Test
    fun twoGamesClaimingTheSameProgramAreAmbiguous() {
        val twin = GameRule(GameId("alpha-twin"), "Twin", listOf(ExecutableEntry("Bin64/Alpha.x64", "n")))
        val result = GameIdentifier(listOf(twin, alpha)).identify(info("/g/Bin64/Alpha.x64"))
        val ambiguous = result as Identification.Ambiguous
        assertEquals(listOf("alpha", "alpha-twin"), ambiguous.candidates.map { it.game.value })
    }

    @Test
    fun formatConstraintOfAnEntry() {
        val rule = GameRule(GameId("delta"), "D", listOf(ExecutableEntry("d/prog", "n", ExecutableFormat.ELF)))
        val id = GameIdentifier(listOf(rule))
        assertTrue(id.identify(info("/x/d/prog", ExecutableFormat.ELF)) is Identification.Identified)
        assertEquals(Identification.Unknown, id.identify(info("/x/d/prog", ExecutableFormat.SCRIPT)))
    }

    @Test
    fun missingFileAndEmptyPathAreUnknown() {
        val id = GameIdentifier(listOf(alpha))
        assertEquals(Identification.Unknown, id.identify(ExecutableProbe.missing("alpha.exe", LocationFacts(path = "/g/bin/alpha.exe"))))
        assertEquals(Identification.Unknown, id.identify(ExecutableInfo("alpha.exe", ExecutableFormat.PE)))
    }

    @Test
    fun backslashPathsAreNormalised() {
        val id = GameIdentifier(listOf(alpha))
        assertTrue(id.identify(info("C:\\g\\bin\\alpha.exe", ExecutableFormat.PE)) is Identification.Identified)
    }

    @Test
    fun duplicateGameIdsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { GameIdentifier(listOf(alpha, alpha)) }
    }

    @Test
    fun dottedVersionOrder() {
        assertEquals(0, DottedVersion.compare("0.39", "0.39.0.0"))
        assertTrue(DottedVersion.compare("0.39.4.0", "0.40") < 0)
        assertTrue(DottedVersion.compare("0.100", "0.99") > 0)
        assertTrue(DottedVersion.inRange("0.39.4.0", "0.39", "0.40"))
        assertEquals(false, DottedVersion.inRange("0.40", "0.39", "0.40"))
        assertEquals(false, DottedVersion.inRange("", "", ""))
    }

    @Test
    fun entryAndVersionRuleValidation() {
        assertThrows(IllegalArgumentException::class.java) { ExecutableEntry("/abs", "g") }
        assertThrows(IllegalArgumentException::class.java) { VersionFileRule("f", 0, 0, ".") }
        assertEquals(H.ELF_X86_64, 62) // fixtures are on the test classpath
    }
}
