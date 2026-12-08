package com.skynetemu.core.api.features

/**
 * The performance HUD. A shared feature: both paths show it, each reads process data in its own way (the renderer's frame timing is
 * the core's). [legacyExtras] maps a setting name (in [settings]) to the shortcut or container extra earlier builds persisted it under.
 */
interface HudPlugin : Feature {
    val legacyExtras: Map<String, String>

    /** The persisted mode that shows nothing. */
    val offMode: Int

    /** The persisted mode the editors write when the HUD is on (any other stored on-mode shows the same HUD). */
    val onMode: Int
}
