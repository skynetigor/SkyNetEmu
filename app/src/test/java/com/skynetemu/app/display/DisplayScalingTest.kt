package com.skynetemu.app.display

import org.junit.Assert.assertEquals
import org.junit.Test

/** The scaling decision for both platforms. The Linux rows are what `UiSetup` decided before it called this: they must not change. */
class DisplayScalingTest {
    private fun plan(linux: Boolean, shortcut: String?, stretched: Boolean = false, scale: String = "", steam: Boolean = false, container: Boolean = true) =
        DisplayScaling.plan(linux, shortcut, container, stretched, scale, steam)

    // ---- Linux (unchanged) ----

    @Test fun linuxShortcutTwoZoomsTheGameWindow() = assertEquals(ScalingPlan(true, false), plan(true, "2"))
    @Test fun linuxShortcutOneAndZeroDrawTheFitAndToggleNothing() {
        assertEquals(ScalingPlan(false, false), plan(true, "1"))
        assertEquals(ScalingPlan(false, false), plan(true, "0"))
    }
    @Test fun linuxShortcutThatSaysNothingFollowsItsContainer() {
        assertEquals(ScalingPlan(false, false), plan(true, null, stretched = false))
        assertEquals(ScalingPlan(false, false), plan(true, null, stretched = true))
        assertEquals(ScalingPlan(true, false), plan(true, null, stretched = true, scale = "1"))
        // The window scale only applies where the container is stretched ("Fit to screen" on).
        assertEquals(ScalingPlan(false, false), plan(true, null, stretched = false, scale = "1"))
    }
    @Test fun aLinuxSteamContainerScalesTheWindowByDefaultUnlessTold() {
        assertEquals(ScalingPlan(true, false), plan(true, null, steam = true))
        assertEquals(ScalingPlan(true, false), plan(true, null, stretched = true, scale = "", steam = true))
        // scaleGameWindow = "0" is not "not set": the caller passes steam = false then.
        assertEquals(ScalingPlan(false, false), plan(true, null, stretched = true, scale = "0", steam = false))
    }
    @Test fun aLinuxShortcutsOwnChoiceWinsOverTheSteamDefault() = assertEquals(ScalingPlan(false, false), plan(true, "1", steam = true))

    // ---- Windows ----

    @Test fun windowsShortcutOneIsTheLegacyStretchToFill() = assertEquals(ScalingPlan(false, true), plan(false, "1"))
    @Test fun windowsShortcutTwoZoomsTheWindowWithoutTheDistortingStretch() = assertEquals(ScalingPlan(true, false), plan(false, "2"))
    @Test fun aWindowsShortcutThatSaysNothingFollowsItsContainer() {
        // The session passes null for a value that is not there (it used to pass "", which skipped the container's setting).
        assertEquals(ScalingPlan(false, true), plan(false, null, stretched = true))
        assertEquals(ScalingPlan(false, false), plan(false, null, stretched = false))
    }
    @Test fun aWindowsContainerCanScaleTheGameWindowToo() {
        assertEquals(ScalingPlan(true, false), plan(false, null, stretched = true, scale = "1"))
        // As on Linux the window scale only applies where "Fit" is on.
        assertEquals(ScalingPlan(false, false), plan(false, null, stretched = false, scale = "1"))
    }
    @Test fun noContainerAndNoShortcutDoesNothing() = assertEquals(ScalingPlan(false, false), plan(false, null, stretched = true, container = false))

    // ---- the value a new shortcut gets from its container ----

    @Test fun theContainersTwoSettingsAreTheShortcutValueBothWays() {
        for (value in listOf("0", "1", "2")) {
            val (stretched, scale) = DisplayScaling.containerFlagsFor(value)
            assertEquals(value, DisplayScaling.shortcutValueFor(stretched, scale))
        }
        assertEquals(false to "", DisplayScaling.containerFlagsFor("nonsense"))
    }

    @Test fun anUpscalerThatIsOnScalesTheWindowWhateverTheSettingSaysAndOffGoesBackToIt() {
        assertEquals(true, DisplayScaling.windowZoomWanted(upscalerOn = true, configured = false))
        assertEquals(true, DisplayScaling.windowZoomWanted(upscalerOn = false, configured = true))
        assertEquals(false, DisplayScaling.windowZoomWanted(upscalerOn = false, configured = false))
    }

    @Test fun aNewShortcutCopiesTheContainersTwoSettings() {
        assertEquals("0", DisplayScaling.shortcutValueFor(false, ""))
        assertEquals("0", DisplayScaling.shortcutValueFor(false, "1"))
        assertEquals("1", DisplayScaling.shortcutValueFor(true, ""))
        assertEquals("1", DisplayScaling.shortcutValueFor(true, "0"))
        assertEquals("2", DisplayScaling.shortcutValueFor(true, "1"))
    }
}
