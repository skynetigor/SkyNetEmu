package com.winlator.cmod.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.winlator.cmod.ui.container.UPSCALER_MODES

/**
 * The scaling rows of the shortcut and container editors, one implementation for a Linux and a Windows program (the stored values and the
 * rules are `com.skynetemu.app.display.DisplayScaling`'s). Only the labels differ where the stored value means another thing:
 * `1` is "Fit to screen" for a Linux program and the legacy stretch-to-fill for a Windows one.
 */
internal fun scalingChoices(linux: Boolean): LinkedHashMap<String, String> =
    if (linux) linkedMapOf(
        "1" to "Fit to screen (keep proportions)",
        "2" to "Scale the game window to the screen (a game smaller than the container)",
        "0" to "Original size (1:1)",
    ) else linkedMapOf(
        "0" to "Fit to screen (keep proportions)",
        "2" to "Scale the game window to the screen (a game smaller than the desktop)",
        "1" to "Stretch to fill (may distort)",
    )

/** The scaling choice: [value] is the shortcut's `fullscreenStretched` (`0`, `1` or `2`). */
@Composable
internal fun ScalingChoice(value: String, linux: Boolean, onChange: (String) -> Unit) {
    SettingMappedChoice("Scaling", value, scalingChoices(linux)) { onChange(it) }
}

/** The upscaler choice: [value] is the stored `graphicsFilterMode` (empty for none). The row has one name on both systems; what it needs is in the line under it. */
@Composable
internal fun UpscalerChoice(value: String, linux: Boolean, onChange: (String) -> Unit) {
    SettingMappedChoice(
        "Upscaler",
        value,
        LinkedHashMap<String, String>().apply { UPSCALER_MODES.forEach { put(it.first, it.second) } },
    ) { onChange(it) }
    androidx.compose.material3.Text(
        if (linux) "Needs native output and Fit to screen." else "Needs the Vulkan renderer.",
        style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
        color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = androidx.compose.ui.Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}
