package com.skynetemu.core.architecture

import java.io.File
import org.junit.Assert.assertNotNull
import org.junit.Assert.fail
import org.junit.Test

/**
 * The architecture test of the refactoring plan, in WARN mode: it prints every violation and writes
 * `core/build/reports/architecture-violations.txt`, and it does not fail the build.
 *
 * Rules checked (plan 3.1 rule 7, the parts that exist in phase 1):
 *  - no `android.` or `androidx.` import in `:core-api`;
 *  - none of the words isLinux, Linux, Windows, BeamNG, CS2, Steam (any case) in `:core-api` or `:core` main sources;
 *  - every module's Gradle project dependencies are in [ArchitectureScanner.ALLOWED_EDGES] (`:core-api` none, `:core` only
 *    `:core-api`, `:app` any).
 *
 * TO TURN IT TO FAIL MODE (phase 8 of the plan): set [FAIL_MODE_VARIABLE] to 1 in CI, or make [failOnViolations] return
 * true unconditionally (delete the environment lookup). Either way, first clear the listed violations; the scanner
 * logic itself is covered by [ArchitectureScannerTest] and needs no change.
 */
class ArchitectureTest {
    @Test
    fun architectureRules() {
        val start = File(System.getProperty("user.dir") ?: ".")
        val root = ArchitectureScanner.findRepoRoot(start)
        assertNotNull("settings.gradle not found above $start", root)
        val violations = ArchitectureScanner.scanRepo(root!!)

        val report = buildString {
            appendLine("Architecture violations: ${violations.size} (mode: ${if (failOnViolations()) "FAIL" else "WARN"})")
            violations.forEach { appendLine("  $it") }
        }
        println(report)
        File("build/reports").apply { mkdirs() }.resolve("architecture-violations.txt").writeText(report)

        if (violations.isNotEmpty() && failOnViolations()) fail(report)
    }

    /**
     * Always a failure (not warn mode): a game's features belong to its adapter, so no code outside `com/skynetemu/games/` and the allow-list
     * ([ArchitectureScanner.GAME_NAME_ALLOW_LIST]) may name BeamMP, BeamNG or Earth. See `docs/game-features-into-adapters-plan-2026-12-23.md`.
     */
    @Test
    fun gameNamesStayInTheGamePackages() {
        val root = ArchitectureScanner.findRepoRoot(File(System.getProperty("user.dir") ?: "."))
        assertNotNull("settings.gradle not found", root)
        val violations = ArchitectureScanner.gameNamesOutsideGames(File(root!!, "app/src/main/java"))
        if (violations.isNotEmpty()) fail("Game names outside the games' packages (move the code into the game's adapter):\n" + violations.joinToString("\n") { "  $it" })
    }

    private fun failOnViolations(): Boolean = System.getenv(FAIL_MODE_VARIABLE) == "1"

    companion object {
        const val FAIL_MODE_VARIABLE = "SKYNET_ARCH_FAIL"
    }
}
