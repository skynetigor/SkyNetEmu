package com.skynetemu.games.beamng.multiplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The BeamMP launcher's sidecar plan: command, environment, ports and the file that proves the mod is installed. */
class BeamMpSidecarPlannerTest {
    private fun inputs(binary: String = "/f/BeamMP-Launcher") = BeamMpInputs(
        launcherBinary = binary, workDir = "/f/work", homeDir = "/f/home", gameRoot = "/g", userPath = "/u", caFile = "/ca.pem", port = 4444,
    )

    @Test
    fun theLauncherRunsWithoutStartingTheGameOnTheModsPort() {
        val plan = BeamMpSidecarPlanner.plan(inputs())
        assertEquals(listOf("/f/BeamMP-Launcher", "--no-launch", "--port", "4444", "--user-path", "/u"), plan.command)
        assertEquals("/g", plan.environment["BEAMMP_GAME_DIR"])
        assertEquals("/f/home", plan.environment["HOME"])
        assertEquals("/ca.pem", plan.environment["SSL_CERT_FILE"])
        assertEquals("/f/work", plan.workingDirectory)
        assertEquals(listOf(4444, 4445), plan.ports)
        assertEquals(listOf("/u/current/mods/multiplayer/beammp.zip"), plan.expectedFiles)
    }

    @Test
    fun theBinaryMustHaveTheNameTheLauncherExpects() {
        val failure = runCatching { BeamMpSidecarPlanner.plan(inputs("/f/renamed")) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }
}
