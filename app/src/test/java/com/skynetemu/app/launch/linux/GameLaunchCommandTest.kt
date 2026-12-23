package com.skynetemu.app.launch.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/** What a direct program command says about the program and the game's user folder (read for the companions that run beside a game). */
class GameLaunchCommandTest {
    private val home = File("/h/root")
    private val default = File("/h/root/.local/share/BeamNG/BeamNG.drive")

    @Test
    fun directProgramIsReadFromTheLayoutAfterBannerlatorRun() {
        val command = arrayOf("x", "bannerlator-run", "/g/BinLinux/game", "fex", "1", "0", "A=1", "-nosteam", "-userpath", "/u")
        val (program, arguments) = GameLaunchCommand.directProgram(command)!!
        assertEquals("/g/BinLinux/game", program)
        assertEquals(listOf("-nosteam", "-userpath", "/u"), arguments)
    }

    @Test
    fun aCommandWithoutTheEntryIsNoDirectLaunch() {
        assertNull(GameLaunchCommand.directProgram(arrayOf("proot", "steam")))
        assertNull(GameLaunchCommand.directProgram(arrayOf("bannerlator-run", "p")))
    }

    @Test
    fun userPathFollowsTheArgumentAndFallsBackToTheDefault() {
        val program = File("/g/BinLinux/game")
        assertEquals(File("/h/root/data"), GameLaunchCommand.userPath(program, listOf("-userpath", "/root/data"), home, default))
        assertEquals(File("/abs/u"), GameLaunchCommand.userPath(program, listOf("-userpath", "/abs/u"), home, default))
        assertEquals(File("/g/BinLinux/rel"), GameLaunchCommand.userPath(program, listOf("-userpath", "rel"), home, default))
        assertEquals(default, GameLaunchCommand.userPath(program, listOf("-nosteam"), home, default))
    }
}
