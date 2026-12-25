package com.winlator.cmod.ui.shortcut

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the Linux shortcut editor writes: the set of keys is frozen (an older shortcut, or an older app, reads the same file) and each rule is pinned. */
class LinuxShortcutSaveTest {
    private fun values(
        options: String = "", envVars: String = "", nonSteam: Boolean = false, noProot: String = "", cpu: List<Boolean> = listOf(true, true),
        touch: String = "native", hud: String = "0", bionic: String = "0", engineChanged: Boolean = false, size: String = " 1280x720 ",
        rendererDriverId: String = "auto", gameSettings: Map<String, String?> = emptyMap(),
    ) = LinuxShortcutValues(
        options = options, envVars = envVars, runtimeId = "bannerlator-r9", nonSteam = nonSteam, noProot = noProot, cpuSelected = cpu,
        fps = "0", hud = hud, size = size, fit = "1", touch = touch, steamClient = "", steamOffline = "1", upscaler = "",
        gameSettings = gameSettings, multiplier = "", lsfgLayer = "0", lsfgPerformance = "1", lsfgPresent = "mailbox", flowScale = "0.80",
        engineChanged = engineChanged, frameGenEngine = "zerofg", profileId = "", profileVersion = "", noSteam = "", gameRoot = "",
        bionic = bionic, directFex = "1", presetId = "", emulatorChoice = "fex", emulatorId = "fex-2611", emulatorPreset = "", rootfsId = "", fexPreset = "",
        cross86Preset = "", fexThunks = "1", fexGl32 = "1", glVendor = "nvidia", tuSysmem = "0", isolateGameGpu = "0",
        rendererDriverId = rendererDriverId, driverId = "", androidGraphicsConfig = "", gpuMemory = "0", glDriver = "zink", vulkanPresent = "native",
        keyboardButton = "1", autoKeyboard = "1",
    )

    /** The keys the editor wrote on 2026-12-25 for a Steam game, one by one. A change to this list is a change to what an old shortcut or app reads. */
    private val frozenKeys = listOf(
        "launchOptions", "envVars", "linuxRuntime", "linuxNoProot", "cpuList", "graphicsFpsPreset", "hudMode", "screenSize", "fullscreenStretched",
        "linuxTouchMode", "simTouchScreen", "steamMinimal", "steamOffline", "graphicsFilterMode", "lsfgMultiplier", "lsfgLayer", "lsfgPerformanceMode",
        "lsfgPresentMode", "lsfgFlowScale", "gameProfile", "gameProfileVersion", "noSteam", "gameRoot", "linuxBionic", "linuxDirectFex", "containerConfig",
        "linuxEmulator", "linuxEmulatorId", "linuxEmulatorPreset", "linuxRootfsId", "linuxFexPreset", "linuxCross86Preset", "linuxFexThunks", "linuxFexGl32",
        "linuxGlVendor", "linuxTuSysmem", "linuxIsolateGameGpu", "rendererDriverId", "linuxVulkanDriver", "graphicsDriverConfig", "linuxGpuMemoryMB",
        "linuxGlDriver", "linuxVulkanPresent", "linuxKeyboardButton", "linuxAutoKeyboard", "linuxOwnSettings",
    )

    @Test
    fun theKeysAreTheOnesAnOldShortcutKnows() {
        val keys = LinuxShortcutSave.writes(values()).keys.toList()
        assertEquals(frozenKeys, keys)
    }

    @Test
    fun theEngineIsWrittenOnlyWhenTheUserChoseOne() {
        assertFalse("lsfgEngine" in LinuxShortcutSave.writes(values(engineChanged = false)).keys.map { it })
        val withEngine = LinuxShortcutSave.writes(values(engineChanged = true))
        assertEquals(frozenKeys.size + 1, withEngine.size)
        assertTrue(withEngine.values.contains("zerofg"))
    }

    @Test
    fun aProgramThatIsNotSteamNeverWritesTheExecutionModeOrTheBionicChoice() {
        val keys = LinuxShortcutSave.writes(values(nonSteam = true)).keys
        assertFalse("linuxNoProot" in keys)
        assertFalse("linuxBionic" in keys)
        assertTrue("linuxBionic" in LinuxShortcutSave.writes(values(nonSteam = false)).keys)
    }

    @Test
    fun theTouchModeAlsoSetsTheOlderKey() {
        assertEquals("1", LinuxShortcutSave.writes(values(touch = "native"))["simTouchScreen"])
        assertEquals("0", LinuxShortcutSave.writes(values(touch = "touchpad"))["simTouchScreen"])
        assertEquals("0", LinuxShortcutSave.writes(values(touch = "mouse"))["simTouchScreen"])
        assertEquals("touchpad", LinuxShortcutSave.writes(values(touch = "touchpad"))["linuxTouchMode"])
    }

    @Test
    fun emptyTextsRemoveTheExtraAndTheOthersAreCleaned() {
        val w = LinuxShortcutSave.writes(values(options = " a\nb ", envVars = "  ", size = ""))
        assertEquals("a b", w["launchOptions"])
        assertNull(w["envVars"])
        assertNull(w["screenSize"])
        assertEquals("1280x720", LinuxShortcutSave.writes(values())["screenSize"])
    }

    @Test
    fun theCoresAreACommaListOfTheSelectedOnes() {
        assertEquals("0,2,3", LinuxShortcutSave.writes(values(cpu = listOf(true, false, true, true)))["cpuList"])
    }

    @Test
    fun aBionicSessionAlwaysWritesAutoAsTheRendererDriver() {
        assertEquals("auto", LinuxShortcutSave.writes(values(bionic = "1", rendererDriverId = "DD-Turnip v0.1.1"))["rendererDriverId"])
        assertEquals("DD-Turnip v0.1.1", LinuxShortcutSave.writes(values(bionic = "0", rendererDriverId = "DD-Turnip v0.1.1"))["rendererDriverId"])
    }

    @Test
    fun theGameSettingsOfTheAdaptersAreWrittenAsGiven() {
        val w = LinuxShortcutSave.writes(values(gameSettings = linkedMapOf("beamngGfx" to "high", "beamngOther" to null)))
        assertEquals("high", w["beamngGfx"])
        assertTrue(w.containsKey("beamngOther"))
        assertNull(w["beamngOther"])
    }

    @Test
    fun theHiddenVulkanOutputIsWrittenAsItWasHeld() {
        // the editor no longer shows it, and keeps what the shortcut had: an empty text removes the key, a stored value stays
        assertEquals("native", LinuxShortcutSave.writes(values())["linuxVulkanPresent"])
    }

    @Test
    fun theShortcutIsMarkedAsHavingItsOwnSettings() {
        assertEquals("1", LinuxShortcutSave.writes(values())["linuxOwnSettings"])
    }
}
