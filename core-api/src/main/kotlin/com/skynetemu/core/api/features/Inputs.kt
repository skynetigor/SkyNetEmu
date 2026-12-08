package com.skynetemu.core.api.features

import com.skynetemu.core.api.PluginKind

/** The kinds of input plugin (plan 6a). Touch-as-mouse, the virtual keyboard and XR input are not covered (gap G22). */
enum class InputKind {
    /** On-screen gamepad and controls drawn over the game, edited by the user. */
    OVERLAY,

    /** A hardware controller connected to the device. */
    PHYSICAL_GAMEPAD,
}

/**
 * An input plugin. [legacyPreferences] maps a setting name (in [settings]) to the app preference key it is stored under today; these
 * are global preferences (never per game), and the plugin's settings are declared with the global scope only.
 */
interface InputPlugin : Feature {
    override val kind: PluginKind get() = PluginKind.INPUT

    val inputKind: InputKind

    val legacyPreferences: Map<String, String>
}
