package com.winlator.cmod.ui.settings

import androidx.compose.runtime.Composable

/**
 * Rows a Windows and a Linux shortcut share: one implementation, one name, one set of choices, so the two editors cannot drift apart. The stored
 * values are the shortcuts' own (`graphicsFpsPreset`, `hudMode`, `cpuList`).
 */

/** The FPS limit (`graphicsFpsPreset`): `0` off, `1` 30, `2` 60, `3` 90, `4` 120. The in-game panel sets the same value. */
@Composable
internal fun FpsLimitRow(value: String, onChange: (String) -> Unit) {
    SettingMappedChoice(
        "FPS limit", value.ifEmpty { "0" },
        linkedMapOf("0" to "Off", "1" to "30 FPS", "2" to "60 FPS", "3" to "90 FPS", "4" to "120 FPS"),
    ) { onChange(it) }
}

/** The Winlator HUD (`hudMode`): `0` off, anything else is shown as the modern one (`2`). */
@Composable
internal fun HudRow(value: String, onChange: (String) -> Unit) {
    SettingMappedChoice("Winlator HUD", if (value == "0" || value.isEmpty()) "0" else "2", linkedMapOf("0" to "Off", "2" to "Modern")) { onChange(it) }
}

/** The cores the program may use (`cpuList`); [onChange] gets the core and whether it is selected. */
@Composable
internal fun ProcessorAffinityRow(selected: List<Boolean>, onChange: (Int, Boolean) -> Unit) {
    CpuSelectorRow("Processor Affinity", selected) { index, checked -> onChange(index, checked) }
}
