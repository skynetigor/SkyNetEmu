package com.skynetemu.app.steamlibrary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class InstalledProgramCheckTest {
    @get:Rule val temp = TemporaryFolder()

    private fun elf(file: File, machine: Int = 62) {
        file.parentFile.mkdirs()
        val header = ByteArray(64)
        header[0] = 0x7f; header[1] = 'E'.code.toByte(); header[2] = 'L'.code.toByte(); header[3] = 'F'.code.toByte(); header[4] = 2; header[5] = 1
        header[18] = (machine and 0xff).toByte(); header[19] = (machine shr 8).toByte()
        file.writeBytes(header)
    }

    private fun exe(file: File) { file.parentFile.mkdirs(); file.writeBytes(byteArrayOf('M'.code.toByte(), 'Z'.code.toByte(), 0, 0)) }

    @Test fun aLinuxInstallOfOnlyWindowsFilesIsAWindowsGame() {
        val root = temp.newFolder()
        exe(File(root, "SteamworksExample.exe")); File(root, "steam_api.dll").writeText("x")
        val r = InstalledProgramCheck.check("linux", root)
        assertEquals("windows", r.platform)
        assertTrue(r.note!!.contains("Windows"))
    }

    @Test fun aLinuxInstallWithALinuxProgramStaysLinuxEvenWithWindowsFilesToo() {
        val root = temp.newFolder()
        exe(File(root, "game/bin/win64/game.exe")); elf(File(root, "game/bin/linuxsteamrt64/game"))
        val r = InstalledProgramCheck.check("linux", root)
        assertEquals("linux", r.platform); assertNull(r.note)
    }

    @Test fun aStartScriptCountsAsALinuxProgram() {
        val root = temp.newFolder()
        File(root, "Game.sh").writeText("#!/bin/sh\nexec ./bin/Game\n")
        exe(File(root, "Game.exe"))
        assertEquals("linux", InstalledProgramCheck.check("linux", root).platform)
    }

    @Test fun aWindowsInstallWithOnlyLinuxFilesIsALinuxGame() {
        val root = temp.newFolder()
        elf(File(root, "bin/game"), 3)
        val r = InstalledProgramCheck.check("windows", root)
        assertEquals("linux", r.platform); assertTrue(r.note!!.contains("Linux"))
    }

    @Test fun sharedLibrariesAreNotPrograms() {
        val root = temp.newFolder()
        elf(File(root, "lib/libsomething.so")); exe(File(root, "Game.exe"))
        assertEquals("windows", InstalledProgramCheck.check("linux", root).platform)
    }

    @Test fun anEmptyOrUnclearInstallKeepsWhatWasAsked() {
        assertEquals("linux", InstalledProgramCheck.check("linux", temp.newFolder()).platform)
        val data = temp.newFolder(); File(data, "readme.txt").writeText("hi")
        assertEquals("windows", InstalledProgramCheck.check("windows", data).platform)
        assertEquals("macos", InstalledProgramCheck.check("macos", data).platform)
    }
}
