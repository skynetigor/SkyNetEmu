package com.skynetemu.app.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WindowsGameExeTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file(root: File, path: String, size: Int): File =
        File(root, path).also { it.parentFile.mkdirs(); it.writeBytes(ByteArray(size)) }

    @Test fun aSetupProgramInTheInstallerFolderIsNotTheGame() {
        // The Sims 4: Touchup.exe (6 MB there) sits at depth 1, the game at depth 2.
        val root = tmp.newFolder("The Sims 4")
        file(root, "__Installer/Touchup.exe", 600)
        file(root, "__Installer/Cleanup.exe", 500)
        file(root, "Game/Bin/TS4_x64.exe", 400)
        file(root, "Game/Bin/TS4_DX9_x64.exe", 300)
        assertEquals("TS4_x64.exe", WindowsGameExe.find(root)?.name)
    }

    @Test fun aProgramAtTheTopWinsOverOneInAFolder() {
        val root = tmp.newFolder("Game")
        file(root, "Game.exe", 100)
        file(root, "bin/Other.exe", 900)
        assertEquals("Game.exe", WindowsGameExe.find(root)?.name)
    }

    @Test fun onlyInstallersMeansNoProgram() {
        val root = tmp.newFolder("Only")
        file(root, "_CommonRedist/vcredist_x64.exe", 100)
        file(root, "__Installer/Touchup.exe", 100)
        assertNull(WindowsGameExe.find(root))
    }
}
