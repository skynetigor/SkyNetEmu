package com.winlator.cmod.ui.shortcut

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The row names of the two shortcut editors. Every name a row shows is listed here, so a new row (or a renamed one) is a decision made in this file, and a
 * concept that both editors show has the same name in both. When a row is added or renamed, change the editor and the list together; a row that exists on
 * both systems also belongs in [ShortcutSettingsCatalog].
 */
class ShortcutEditorLabelsTest {
    private val rowCall = Regex("""\bSetting(?:Mapped|Install|Driver)?(?:Choice|Toggle|Text)\(\s*"([^"]+)"""")

    private fun labelsOf(file: String): Set<String> {
        val dir = listOf("src/main/java", "app/src/main/java").map { File(it) }.first { it.isDirectory }
        return rowCall.findAll(File(dir, "com/winlator/cmod/ui/shortcut/$file").readText()).map { it.groupValues[1] }.toSet()
    }

    private val linuxRows = setOf(
        "32-bit games on the GPU (OpenGL thunk)",
        "BCN Emulation",
        "Box64 Preset",
        "Cross86 Preset",
        "Disable Present Wait",
        "Driver Present Mode",
        "Emulator",
        "Environment",
        "Exec Arguments",
        "FEXCore Preset",
        "Flow scale",
        "GPU a 32-bit game is told it has",
        "Game",
        "Game folder",
        "Isolate Steam game GPU settings (experimental)",
        "Keyboard button on the screen",
        "Launch without Steam",
        "Libraries: glibc or bionic",
        "Load frame generation",
        "Max Device Memory",
        "Multiplier",
        "Name",
        "Offline mode",
        "Open the keyboard when a text field is tapped",
        "OpenGL Driver",
        "Present Mode",
        "Texture Filter",
        "Rendering Mode",
        "Vulkan Version",
        "GPU Name",
        "Sync Frame",
        "BCN Emulation Type",
        "BCN Emulation Cache",
        "Performance mode",
        "Present mode",
        "Resource Type",
        "Settings preset",
        "Steam client",
        "Use the runtime's Vulkan (FEX thunk)",
        "Version",
        "x86-64 root filesystem"
    )

    private val windowsRows = setOf(
        "\$type Version",
        "32-bit Emulator",
        "Async",
        "Async Cache",
        "Audio Driver",
        "Automatic backup",
        "BCN Emulation",
        "BCN Emulation Cache",
        "BCN Emulation Type",
        "Box64 Preset",
        "Bypass X11",
        "CSMT",
        "Controls Profile",
        "DX Wrapper",
        "DXVK HUD",
        "DXVK Version",
        "Disable Mouse",
        "Disable Present Wait",
        "Disable XInput",
        "Disabled Vulkan Extensions",
        "Driver Present Mode",
        "Driver Version",
        "Enable DInput",
        "Enable XInput",
        "Environment",
        "Exclusive Input",
        "FEXCore Preset",
        "FEXCore Version",
        "File system cache (experimental)",
        "Flow scale",
        "Frame Rate",
        "GPU Name",
        "Game Saves",
        "Graphics Driver",
        "Load frame generation",
        "Locale (LC_ALL)",
        "MIDI SoundFont",
        "Max Device Memory",
        "Max Frame Latency",
        "Multiplier",
        "Name",
        "Oboe backend",
        "Oboe latency",
        "Offscreen Rendering Mode",
        "Performance mode",
        "Precise presentation",
        "Proton / Wine",
        "Present Mode",
        "Present at refresh rate",
        "Present mode",
        "Relative Mouse",
        "Renderer",
        "Renderer Driver",
        "Renderer performance mode",
        "Rendering Mode",
        "Resource Type",
        "Sharpness Effect",
        "Startup Selection",
        "Strict Shader Math",
        "Submit every buffer",
        "Surface format",
        "Sync CPU Topology",
        "Sync Frame",
        "Texture Filter",
        "VKD3D Feature Level",
        "VKD3D Version",
        "Video Memory",
        "Vulkan Version",
        "Wine Renderer"
    )

    @Test
    fun theLinuxEditorShowsOnlyTheListedRows() {
        val found = labelsOf("LinuxShortcutEditor.kt")
        assertEquals("rows not in the list: ${found - linuxRows}; listed rows no longer in the editor: ${linuxRows - found}", linuxRows, found)
    }

    @Test
    fun theWindowsEditorShowsOnlyTheListedRows() {
        val found = labelsOf("ShortcutEditorV2.kt")
        assertEquals("rows not in the list: ${found - windowsRows}; listed rows no longer in the editor: ${windowsRows - found}", windowsRows, found)
    }

    @Test
    fun aNameBothEditorsShowIsSpelledTheSameInBoth() {
        val byLower = (linuxRows + windowsRows).groupBy { it.lowercase() }
        val clashes = byLower.filterValues { it.size > 1 }
        // "Present mode" (frame generation) and "Present Mode" (the renderer's) are two settings of the Windows editor itself; they are the one exception
        assertEquals(setOf("present mode"), clashes.keys)
    }

    @Test
    fun everyRowOfTheCatalogThatAnEditorShowsIsSpelledAsTheCatalogSpellsIt() {
        val shown = linuxRows + windowsRows
        for (row in ShortcutSettingsCatalog.all.filter { !it.hidden }) {
            val spelled = shown.filter { it.equals(row.name, ignoreCase = true) }
            // "Present Mode" is the one name the Windows editor itself spells two ways (the frame generation card's "Present mode"): the exact one must be there.
            val ok = if (row.name == "Present Mode") row.name in spelled else spelled.all { it == row.name }
            assertTrue("${row.id}: the editors spell '${row.name}' as $spelled", ok)
        }
    }
}
