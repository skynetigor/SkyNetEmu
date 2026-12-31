package com.skynetemu.app.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SteamWindowsGamesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file(path: String, size: Int): File = File(tmp.root, path).also { it.parentFile.mkdirs(); it.writeBytes(ByteArray(size)) }

    @Test
    fun theProgramIsTheBiggestExeThatIsNotAHelper() {
        file("DetroitBecomeHuman.exe", 58_000)
        file("breakpad_server.exe", 60)
        file("unins000.exe", 900)
        file("UnityCrashHandler64.exe", 1_200)
        file("DXGI_Helper.dll", 11)
        assertEquals("DetroitBecomeHuman.exe", WindowsGameExe.find(tmp.root)!!.name)
    }

    @Test
    fun whenThereIsNoExeAtTheTopItLooksOneAndTwoLevelsDown() {
        file("Bin64/Game.exe", 500)
        file("Bin64/crashreport.exe", 900)
        file("Redist/vcredist_x64.exe", 20_000)
        assertEquals("Game.exe", WindowsGameExe.find(tmp.root)!!.name)
        file("Deep/er/Other.exe", 5)
        assertEquals("Game.exe", WindowsGameExe.find(tmp.root)!!.name)
    }

    @Test
    fun aFolderWithoutAProgramGivesNothing() {
        file("data.pak", 10)
        file("setup.exe", 10)
        assertNull(WindowsGameExe.find(tmp.root))
        assertNull(WindowsGameExe.find(File(tmp.root, "missing")))
    }

    @Test
    fun aGameNameBecomesAFileName() {
        assertEquals("Detroit Become Human", SteamWindowsGames.shortcutName("Detroit: Become Human"))
        assertEquals("What If", SteamWindowsGames.shortcutName("What/If?"))
        assertEquals("Steam game", SteamWindowsGames.shortcutName("???"))
    }

    /** A problem that counted as new every time reloaded the Library for ever, and the app froze (0.3.0, a game whose folder was deleted). */
    @Test
    fun theSameProblemFoundAgainIsNoNews() {
        fun found(reason: String) = mapOf("1222670" to SteamWindowsGames.ShortcutProblem(1222670, "", "The Sims 4", reason))
        assertEquals(found("The game's program was not found in its files."), found("The game's program was not found in its files."))
        assertNotEquals(found("The game's program was not found in its files."), found("Not enough space."))
    }
}
