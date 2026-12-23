package com.skynetemu.core.architecture

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Proves the scanner finds what it should, on synthetic sources, so a quiet architecture test means something. */
class ArchitectureScannerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun write(path: String, text: String): File = tmp.root.resolve(path).apply { parentFile!!.mkdirs(); writeText(text) }

    @Test
    fun findsAndroidImportsWithLineNumbers() {
        write("core-api/src/main/kotlin/A.kt", "package x\nimport android.os.Build\nimport androidx.core.app.X\nimport java.io.File\n")
        val found = ArchitectureScanner.androidImports(tmp.root.resolve("core-api/src/main"), "core-api")
        assertEquals(listOf("core-api/kotlin/A.kt:2", "core-api/kotlin/A.kt:3"), found.map { it.location })
    }

    @Test
    fun findsForbiddenWordsInAnyCaseAndOnePerWord() {
        write("core/src/main/kotlin/B.kt", "val a = 1\nfun isLinux() = true // windows too\nval s = \"steam\"\nval g = \"beamng cs2\"\n")
        val found = ArchitectureScanner.forbiddenWords(tmp.root.resolve("core/src/main"), "core")
        // line 2: isLinux, Linux (substring) and Windows; line 3: Steam; line 4: BeamNG and CS2
        assertEquals(listOf(2, 2, 2, 3, 4, 4), found.map { it.location.substringAfterLast(':').toInt() }.sorted())
    }

    @Test
    fun cleanSourcesHaveNoViolations() {
        write("core-api/src/main/kotlin/C.kt", "package x\nclass C\n")
        assertTrue(ArchitectureScanner.forbiddenWords(tmp.root.resolve("core-api/src/main"), "core-api").isEmpty())
        assertTrue(ArchitectureScanner.androidImports(tmp.root.resolve("core-api/src/main"), "core-api").isEmpty())
    }

    @Test
    fun readsProjectDependenciesAndSkipsComments() {
        val gradle = write(
            "core/build.gradle",
            "dependencies {\n    api project(':core-api')\n    // implementation project(':app')\n    implementation project(\":other\")\n}\n",
        )
        assertEquals(setOf("core-api", "other"), ArchitectureScanner.projectDependencies(gradle))
    }

    @Test
    fun readsIncludes() {
        val settings = write("settings.gradle", "rootProject.name = \"X\"\r\ninclude ':app'\r\ninclude ':core-api'\r\n")
        assertEquals(listOf("app", "core-api"), ArchitectureScanner.includedModules(settings))
    }

    @Test
    fun edgeRules() {
        assertTrue(ArchitectureScanner.edgeViolations("core-api", emptySet()).isEmpty())
        assertEquals(1, ArchitectureScanner.edgeViolations("core-api", setOf("core")).size)
        assertTrue(ArchitectureScanner.edgeViolations("core", setOf("core-api")).isEmpty())
        assertEquals(1, ArchitectureScanner.edgeViolations("core", setOf("app")).size)
        assertTrue(ArchitectureScanner.edgeViolations("app", setOf("core", "core-api", "anything")).isEmpty())
        assertEquals("module-not-in-table", ArchitectureScanner.edgeViolations("platform-x", emptySet()).single().rule)
    }

    @Test
    fun scanRepoCombinesTheRules() {
        write("settings.gradle", "include ':app'\ninclude ':core-api'\ninclude ':core'\n")
        write("app/build.gradle", "dependencies { implementation project(':core') }\n")
        write("core-api/build.gradle", "dependencies { implementation project(':core') }\n")
        write("core/build.gradle", "dependencies { api project(':core-api') }\n")
        write("core-api/src/main/kotlin/D.kt", "import android.util.Log\n")
        write("core/src/main/kotlin/E.kt", "// Steam\n")
        val rules = ArchitectureScanner.scanRepo(tmp.root).map { it.rule }.sorted()
        assertEquals(listOf("dependency-edge", "no-android-in-core-api", "no-platform-or-game-names"), rules)
    }

    @Test
    fun findsTheRepoRootFromASubdirectory() {
        write("settings.gradle", "")
        val deep = tmp.root.resolve("a/b").apply { mkdirs() }
        assertEquals(tmp.root.canonicalFile, ArchitectureScanner.findRepoRoot(deep)!!.canonicalFile)
    }

    @Test
    fun findsGameNamesInCodeOutsideTheGamesPackagesAndAllowedFiles() {
        write("app/src/main/java/com/x/Shared.kt", "package x\n// BeamMP in a comment\n/** Earth in a doc */\nval a = \"BeamMP\"\nfun earth() = 1\nval planet = \"Earthquake\"\n")
        write("app/src/main/java/com/skynetemu/games/beamng/Own.kt", "val b = \"BeamNG.Earth\"\n")
        write("app/src/main/java/com/x/Allowed.kt", "val c = \"BeamNG\"\n")
        val found = ArchitectureScanner.gameNamesOutsideGames(tmp.root.resolve("app/src/main/java"), setOf("com/x/Allowed.kt"))
        // line 4 (a string) and line 5 (`earth` as a word); comments, `Earthquake`, the games package and the allowed file are not reported
        assertEquals(listOf("app/com/x/Shared.kt:4", "app/com/x/Shared.kt:5"), found.map { it.location })
    }
}
