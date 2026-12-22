package com.skynetemu.app.display

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GameWindowPickerTest {
    private fun w(x: Int, y: Int, width: Int, height: Int, name: String = "", cls: String = "", or: Boolean = false, mapped: Boolean = true, kids: List<PickWindow> = emptyList()) =
        PickWindow(x, y, width, height, mapped, or, name, cls, kids)

    private val screen = 1920 to 1080
    private fun pick(vararg roots: PickWindow) = GameWindowPicker.pick(roots.toList(), screen.first, screen.second)

    // ---- the rule Linux has always had ----

    @Test fun theBiggestMappedWindowThatDoesNotCoverTheScreenIsPicked() =
        assertArrayEquals(intArrayOf(10, 20, 800, 600), pick(w(0, 0, 300, 300), w(10, 20, 800, 600), w(5, 5, 400, 200)))

    @Test fun menusSmallWindowsUnmappedWindowsAndSteamWindowsAreNotTheGame() {
        assertNull(pick(w(0, 0, 800, 600, or = true), w(0, 0, 90, 600), w(0, 0, 800, 600, mapped = false),
            w(0, 0, 800, 600, name = "Steam"), w(0, 0, 800, 600, name = "Steam - News"), w(0, 0, 800, 600, name = "Steam Big Picture Mode")))
    }

    @Test fun aWindowThatCoversTheScreenIsPassedOverForTheWindowUnderneath() =
        assertArrayEquals(intArrayOf(0, 0, 1280, 720), pick(w(0, 0, 1920, 1080), w(0, 0, 1280, 720)))

    @Test fun aTieGoesToTheLaterWindow() =
        assertArrayEquals(intArrayOf(50, 50, 400, 400), pick(w(0, 0, 400, 400), w(50, 50, 400, 400)))

    @Test fun nothingWhenOnlyFullScreenWindowsExist() = assertNull(pick(w(0, 0, 1920, 1080)))

    // ---- Wine ----

    private val taskbar = w(0, 1030, 1680, 20, cls = "explorer.exe", or = true)

    @Test fun aFullscreenWineGameIsPickedThroughItsShrunkDesktop() {
        // Observed: Wine resizes its desktop window to the game's mode (1680x1050 on a 1920x1080 screen).
        val desktop = w(0, 0, 1680, 1050, cls = "explorer.exe", kids = listOf(taskbar, w(0, 0, 1680, 1050, cls = "beamng.drive.arm64.exe", or = true)))
        assertArrayEquals(intArrayOf(0, 0, 1680, 1050), pick(desktop))
    }

    @Test fun aWindowedWineGameIsPickedInsideTheDesktopThatCoversTheScreen() {
        // Observed: the desktop stays 1920x1080 and the game's window (override-redirect, as every Wine window) is 1280x720 inside it.
        val game = w(0, 0, 1280, 720, cls = "beamng.drive.arm64.exe", or = true)
        val desktop = w(0, 0, 1920, 1080, cls = "explorer.exe", kids = listOf(w(0, 1060, 1920, 20, cls = "explorer.exe", or = true), w(0, 0, 1, 1, or = true, mapped = false), game))
        assertArrayEquals(intArrayOf(0, 0, 1280, 720), pick(desktop))
    }

    @Test fun theWineGameIsPlacedByItsDesktopsOffset() {
        val desktop = w(100, 50, 1920, 1080, cls = "explorer.exe", kids = listOf(w(30, 40, 800, 600, cls = "game.exe", or = true)))
        assertArrayEquals(intArrayOf(130, 90, 800, 600), pick(desktop))
    }

    @Test fun aWineGameAsBigAsTheDesktopHasNothingToScale() =
        assertNull(pick(w(0, 0, 1920, 1080, cls = "explorer.exe", kids = listOf(w(0, 0, 1920, 1080, cls = "game.exe", or = true)))))

    @Test fun aCoveringWindowThatIsNotAWineDesktopIsNotWalked() =
        assertNull(pick(w(0, 0, 1920, 1080, cls = "steam", kids = listOf(w(0, 0, 800, 600)))))
}
