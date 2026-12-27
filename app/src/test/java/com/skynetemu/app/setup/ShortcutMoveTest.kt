package com.skynetemu.app.setup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutMoveTest {
    private val sample = """
[Desktop Entry]
Name=PICO PARK
Exec=env WINEPREFIX="/home/xuser-2/.wine" wine "/storage/emulated/0/SkyNetEmu/SteamLibrary/steamapps/common/PICO_PARK_ONLINE/PICO PARK.exe"
Type=Application
Icon=PICO PARK
container_id:2

[Extra Data]
screenSize=1280x720
box64Preset=COMPATIBILITY
box64Version=0.4.4
dxwrapper=dxvk
wincomponents=direct3d=1
wineVersion=proton-9
containerConfig=builtin-windows-x64
envVars=FOO=1
cpuList=0,1,2,3
lastRunAt=123
steamAppClient=1
""".trimStart()

    @Test fun theContainerAndThePrefixChangeAndEverythingElseStays() {
        val moved = ShortcutMove.rewrite(sample, "/home/xuser-5/.wine", 5, kindChanges = false)
        assertTrue(moved.contains("Exec=env WINEPREFIX=\"/home/xuser-5/.wine\" wine \"/storage/emulated/0/SkyNetEmu/SteamLibrary/steamapps/common/PICO_PARK_ONLINE/PICO PARK.exe\""))
        assertTrue(moved.contains("container_id:5\n"))
        assertFalse(moved.contains("container_id:2"))
        // Without a change of kind every setting is kept, the runner-bound ones too; only the old per-shortcut build goes (the new environment is made for its own build).
        for (kept in listOf("screenSize=1280x720", "box64Preset=COMPATIBILITY", "dxwrapper=dxvk", "envVars=FOO=1", "cpuList=0,1,2,3", "lastRunAt=123", "steamAppClient=1"))
            assertTrue(kept, moved.contains(kept + "\n"))
        assertFalse(moved.contains("wineVersion="))
    }

    @Test fun aChangeOfKindDropsOnlyTheRunnerBoundSettings() {
        val moved = ShortcutMove.rewrite(sample, "/home/xuser-5/.wine", 5, kindChanges = true)
        for (dropped in listOf("box64Preset", "box64Version", "dxwrapper", "wincomponents", "wineVersion", "containerConfig"))
            assertFalse(dropped, moved.contains("$dropped="))
        for (kept in listOf("screenSize=1280x720", "envVars=FOO=1", "cpuList=0,1,2,3", "lastRunAt=123", "steamAppClient=1", "Name=PICO PARK", "Icon=PICO PARK"))
            assertTrue(kept, moved.contains(kept + "\n"))
    }

    @Test fun theDesktopEntryKeepsItsOrderAndBlankLine() {
        val moved = ShortcutMove.rewrite(sample, "/home/xuser-5/.wine", 5, kindChanges = true)
        assertEquals(listOf("[Desktop Entry]", "Name=PICO PARK"), moved.lines().take(2))
        assertTrue(moved.indexOf("container_id:5") < moved.indexOf("[Extra Data]"))
        assertTrue(moved.contains("\n\n[Extra Data]\n"))
    }

    @Test fun aMissingContainerIdLineIsAdded() {
        val text = "[Desktop Entry]\nName=X\nExec=env WINEPREFIX=\"/home/xuser-2/.wine\" wine \"/a.exe\"\n\n[Extra Data]\nscreenSize=1x1\n"
        val moved = ShortcutMove.rewrite(text, "/home/xuser-3/.wine", 3, kindChanges = false)
        assertTrue(moved.contains("container_id:3\n"))
        assertTrue(moved.indexOf("container_id:3") < moved.indexOf("[Extra Data]"))
    }

    @Test fun theWinePrefixIsReplacedWhateverTheQuoting() {
        assertEquals("Exec=env WINEPREFIX=\"/n/.wine\" wine \"/a b.exe\"", ShortcutMove.replacePrefix("Exec=env WINEPREFIX=\"/o/.wine\" wine \"/a b.exe\"", "/n/.wine"))
        assertEquals("Exec=env WINEPREFIX=/n/.wine wine \"/a.exe\"", ShortcutMove.replacePrefix("Exec=env WINEPREFIX=/o/.wine wine \"/a.exe\"", "/n/.wine"))
        assertEquals("Exec=wine \"/a.exe\"", ShortcutMove.replacePrefix("Exec=wine \"/a.exe\"", "/n/.wine"))
    }

    @Test fun aProgramInsideTheContainerIsNotMovable() {
        val root = "/data/user/0/app/files/imagefs/home/xuser-2"
        assertTrue(ShortcutMove.isInsideContainer("$root/.wine/drive_c/Games/a.exe", root))
        assertTrue(ShortcutMove.isInsideContainer("$root/.wine/drive_c/Games/a.exe/", root))
        assertFalse(ShortcutMove.isInsideContainer("/data/user/0/app/files/imagefs/home/xuser-22/.wine/a.exe", root))
        assertFalse(ShortcutMove.isInsideContainer("/storage/emulated/0/Games/a.exe", root))
        assertFalse(ShortcutMove.isInsideContainer("/x/a.exe", ""))
    }

    @Test fun theRunnerBoundSetsAreWhatThePlanSays() {
        assertTrue("wineVersion" in ShortcutMove.WINDOWS_RUNNER_BOUND)
        assertTrue("screenSize" !in ShortcutMove.WINDOWS_RUNNER_BOUND && "envVars" !in ShortcutMove.WINDOWS_RUNNER_BOUND && "cpuList" !in ShortcutMove.WINDOWS_RUNNER_BOUND)
        assertTrue("linuxEmulatorPreset" in ShortcutMove.LINUX_RUNNER_BOUND)
    }
}
