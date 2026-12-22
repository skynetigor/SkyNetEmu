package com.skynetemu.app.display

import com.skynetemu.app.features.UpscalerFeatures
import com.winlator.cmod.container.Container

/** What a new shortcut starts with for scaling, from its container: one rule for a Linux and a Windows shortcut. */
object DisplayScalingDefaults {
    const val SCALING = "fullscreenStretched"
    const val UPSCALER = "graphicsFilterMode"

    @JvmStatic
    fun shortcutDefaults(container: Container): Map<String, String> {
        val values = LinkedHashMap<String, String>()
        values[SCALING] = DisplayScaling.shortcutValueFor(container.isFullscreenStretched, container.getExtra("scaleGameWindow"))
        UpscalerFeatures.effectiveMode(container.getExtra(UPSCALER, "0"))?.let { values[UPSCALER] = it }
        return values
    }
}
