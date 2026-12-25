package com.winlator.cmod.ui.shortcut

import com.winlator.cmod.perf.PerformanceTuning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The catalog is the contract between the editors and the shortcut files, old ones included. */
class ShortcutSettingsCatalogTest {
    private val catalog = ShortcutSettingsCatalog.all

    @Test
    fun theSectionsAreTheWindowsEditorsInItsOrder() {
        assertEquals(
            listOf("General", "Game settings", "Video", "Frame generation", "Compatibility", "Input", "Environment", "Performance tuning", "Advanced"),
            ShortcutSection.values().map { it.title },
        )
    }

    @Test
    fun idsAreUniqueAndNamesAreUniqueInTheirSection() {
        assertEquals(catalog.size, catalog.map { it.id }.toSet().size)
        catalog.groupBy { it.section }.forEach { (section, rows) ->
            val visible = rows.filter { !it.hidden }.map { it.name }
            assertEquals("duplicate name in $section: $visible", visible.size, visible.toSet().size)
        }
    }

    @Test
    fun aLinuxKeyBelongsToOneConcept() {
        val owners = HashMap<String, MutableList<String>>()
        catalog.forEach { row -> row.linuxKeys.forEach { owners.getOrPut(it) { ArrayList() }.add(row.id) } }
        val shared = owners.filterValues { it.size > 1 }.keys
        assertTrue("keys claimed by two concepts: $shared", shared.isEmpty())
    }

    @Test
    fun everyKeyTheEditorWritesIsInTheCatalog() {
        val written = LinuxShortcutSave.writes(
            LinuxShortcutValues(
                options = "", envVars = "", runtimeId = "", nonSteam = false, noProot = "", cpuSelected = listOf(true), fps = "", hud = "", size = "", fit = "",
                touch = "", steamClient = "", steamOffline = "", upscaler = "", gameSettings = emptyMap(), multiplier = "", lsfgLayer = "", lsfgPerformance = "",
                lsfgPresent = "", flowScale = "", engineChanged = true, frameGenEngine = "", profileId = "", profileVersion = "", noSteam = "", gameRoot = "",
                bionic = "", directFex = "", presetId = "", emulatorChoice = "", emulatorId = "", emulatorPreset = "", rootfsId = "", fexPreset = "",
                cross86Preset = "", fexThunks = "", fexGl32 = "", glVendor = "", tuSysmem = "", isolateGameGpu = "", rendererDriverId = "", rendererPresentMode = "", rendererFilterMode = "", driverId = "",
                androidGraphicsConfig = "", gpuMemory = "", glDriver = "", vulkanPresent = "", keyboardButton = "", autoKeyboard = "",
            )
        ).keys
        val known = ShortcutSettingsCatalog.linuxKeys + ShortcutSettingsCatalog.otherKeys
        val missing = written - known
        assertTrue("keys the editor writes that the catalog does not know: $missing", missing.isEmpty())
    }

    private fun extrasOf(resource: String): Map<String, String> {
        val text = javaClass.getResourceAsStream("/shortcuts/linux/$resource")!!.bufferedReader().readText()
        var inExtras = false
        val out = LinkedHashMap<String, String>()
        for (line in text.split('\n').map { it.trimEnd('\r') }) {
            if (line.startsWith("[")) { inExtras = line == "[Extra Data]"; continue }
            if (inExtras && '=' in line) out[line.substringBefore('=')] = line.substringAfter('=')
        }
        return out
    }

    private val fixtures = listOf(
        "beamng-steam", "counter-strike-2", "tomb-raider", "shadow-of-the-tomb-raider", "dead-island",
        "old-no-own-settings", "old-sim-touch-only", "old-steam-launch-options", "bionic-software-output", "no-extras",
    ).map { "$it.desktop" }

    @Test
    fun everyKeyOfTheRealAndOldShortcutsIsKnownToTheCatalog() {
        val known = ShortcutSettingsCatalog.linuxKeys + ShortcutSettingsCatalog.otherKeys + PerformanceTuning.KEYS
        for (file in fixtures) {
            val unknown = extrasOf(file).keys - known
            assertTrue("$file has keys the catalog does not know: $unknown", unknown.isEmpty())
        }
    }

    @Test
    fun theFixturesCoverTheOldFormats() {
        assertTrue("linuxOwnSettings" !in extrasOf("old-no-own-settings.desktop"))
        assertTrue("linuxTouchMode" !in extrasOf("old-sim-touch-only.desktop") && "simTouchScreen" in extrasOf("old-sim-touch-only.desktop"))
        assertEquals("sw", extrasOf("bionic-software-output.desktop")["linuxVulkanPresent"])
        assertTrue(extrasOf("old-steam-launch-options.desktop")["launchOptions"]!!.contains("%command%"))
        assertTrue(extrasOf("no-extras.desktop").isEmpty())
        assertEquals("native", extrasOf("dead-island.desktop")["linuxVulkanPresent"])
    }
}
