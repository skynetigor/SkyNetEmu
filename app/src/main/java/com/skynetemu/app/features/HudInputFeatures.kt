package com.skynetemu.app.features

import com.skynetemu.app.routing.ProgramRoutes
import com.skynetemu.core.api.Extension
import com.skynetemu.core.api.PlatformId
import com.skynetemu.core.api.PluginId
import com.skynetemu.core.api.SchemaVersion
import com.skynetemu.core.api.SettingKey
import com.skynetemu.core.api.SettingScope
import com.skynetemu.core.api.SettingsSchema
import com.skynetemu.core.api.features.FeatureDeclaration
import com.skynetemu.core.api.features.FeatureIntegration
import com.skynetemu.core.api.features.HudPlugin
import com.skynetemu.core.api.features.InputKind
import com.skynetemu.core.api.features.InputPlugin
import com.skynetemu.core.features.FeatureRegistry
import com.skynetemu.core.features.hud
import com.skynetemu.core.features.input

private val NO_EXTENSIONS: List<Extension> = emptyList()

/**
 * The performance HUD (`WinlatorHUD`). The persisted value stays the extra `hudMode` ("0" off; any other stored on-mode shows the one
 * Modern HUD; editors write "2"). Container-level fallback when the extra is empty is the container's own `showFPS` flag.
 */
object HudFeature : HudPlugin {
    const val EXTRA_MODE = "hudMode"
    const val MODE_OFF = 0
    const val MODE_MODERN = 2

    override val id = PluginId("hud")
    override val kind get() = com.skynetemu.core.api.PluginKind.FEATURE
    override val offMode get() = MODE_OFF
    override val onMode get() = MODE_MODERN

    override val settings = SettingsSchema(
        id, SchemaVersion.V1, listOf(
            SettingKey.int(id, "mode", MODE_OFF, 0..MODE_MODERN, "0 hides the HUD, 2 shows the Modern HUD",
                setOf(SettingScope.SHORTCUT, SettingScope.CONTAINER)),
        )
    )
    override val legacyExtras = mapOf("mode" to EXTRA_MODE)

    override fun extensions(): List<Extension> = NO_EXTENSIONS
}

/** Frame timing comes from the renderer and process data from the game; both paths feed the same view (`WinlatorHUD`). */
object LinuxHudIntegration : FeatureIntegration<HudFeature>

/** The Windows path keeps its own code (decision D25); this only lists that it shows the HUD. */
object LegacyHudIntegration : FeatureIntegration<HudFeature>

/**
 * The on-screen gamepad and controls (`InputControlsView`, controls profiles). Global app preferences; the one per-game value is the
 * visibility of the controls ([EXTRA_SHOW_CONTROLS], a shortcut or container extra no editor shows or rewrites).
 */
object OverlayGamepadInput : InputPlugin {
    const val PREF_OPACITY = "overlay_opacity"
    const val PREF_TIMEOUT = "touchscreen_timeout_enabled"
    const val PREF_HAPTICS = "touchscreen_haptics_enabled"
    const val PREF_SHOW_CONTROLS = "show_touchscreen_controls_enabled"
    const val PREF_SELECTED_PROFILE = "selected_controls_profile"
    /** Additive per-game extra (shortcut, else container), "1" or "0", written only when the user toggles the sidebar switch; absent means today's behaviour. */
    const val EXTRA_SHOW_CONTROLS = "showTouchscreenControls"

    override val id = PluginId("overlay-gamepad")
    override val inputKind get() = InputKind.OVERLAY

    private val scopes = setOf(SettingScope.GLOBAL)
    override val settings = SettingsSchema(
        id, SchemaVersion.V1, listOf(
            SettingKey.decimal(id, "opacity", 0.85, 0.0..1.0, "How opaque the controls are", scopes),
            SettingKey.bool(id, "hide-after-idle", false, "Hide the controls after a few seconds without touch", scopes),
            SettingKey.bool(id, "haptics", false, "Vibrate on a control press", scopes),
            SettingKey.bool(id, "show-controls", false, "Show the touch controls", scopes),
            SettingKey.text(id, "profile", "", "The controls profile of the games without a choice of their own (ControlsProfile.getKey), empty for none", scopes),
        )
    )
    override val legacyPreferences = mapOf(
        "opacity" to PREF_OPACITY, "hide-after-idle" to PREF_TIMEOUT, "haptics" to PREF_HAPTICS,
        "show-controls" to PREF_SHOW_CONTROLS, "profile" to PREF_SELECTED_PROFILE,
    )

    override fun extensions(): List<Extension> = NO_EXTENSIONS
}

/** A hardware controller (`ExternalController`, `WinHandler`, the native input transport and `fakeinput`). Global preferences only. */
object PhysicalGamepadInput : InputPlugin {
    const val PREF_XINPUT_DISABLED = "xinput_toggle"
    /** The preference of slot N is this prefix followed by N (0-based). */
    const val PREF_VIBRATION_SLOT_PREFIX = "vibration_slot_"

    override val id = PluginId("physical-gamepad")
    override val inputKind get() = InputKind.PHYSICAL_GAMEPAD

    private val scopes = setOf(SettingScope.GLOBAL)
    override val settings = SettingsSchema(
        id, SchemaVersion.V1, listOf(
            SettingKey.bool(id, "xinput-disabled", false, "Do not offer XInput (exclusive mouse and keyboard)", scopes),
            SettingKey.bool(id, "vibration", true, "Rumble, per controller slot", scopes),
        )
    )
    override val legacyPreferences = mapOf("xinput-disabled" to PREF_XINPUT_DISABLED, "vibration" to PREF_VIBRATION_SLOT_PREFIX)

    override fun extensions(): List<Extension> = NO_EXTENSIONS
}

/**
 * Linux: the X server's input and the native input transport deliver events (state file read by the guest shim and `fakeinput`). The
 * session's gamepad file and shim preload are still planner steps (`gamepad-file`, `GamepadShimStep`); they move here later.
 */
object LinuxOverlayInputIntegration : FeatureIntegration<OverlayGamepadInput>

object LinuxGamepadInputIntegration : FeatureIntegration<PhysicalGamepadInput>

/** The Windows path delivers through `WinHandler` and keeps its own code (decision D25). */
object LegacyOverlayInputIntegration : FeatureIntegration<OverlayGamepadInput>

object LegacyGamepadInputIntegration : FeatureIntegration<PhysicalGamepadInput>

/** The HUD and the two input plugins of the app and the per-path declarations. Shared code asks this object instead of parsing extras. */
object HudInputFeatures {
    /** The Linux path's HUD and input declarations (a share of [AppFeatures.registry]). */
    val linuxDeclarations: List<FeatureDeclaration> = listOf(
        FeatureDeclaration(HudFeature, LinuxHudIntegration),
        FeatureDeclaration(OverlayGamepadInput, LinuxOverlayInputIntegration),
        FeatureDeclaration(PhysicalGamepadInput, LinuxGamepadInputIntegration),
    )

    /** The Windows path's HUD and input declarations. */
    val windowsDeclarations: List<FeatureDeclaration> = listOf(
        FeatureDeclaration(HudFeature, LegacyHudIntegration),
        FeatureDeclaration(OverlayGamepadInput, LegacyOverlayInputIntegration),
        FeatureDeclaration(PhysicalGamepadInput, LegacyGamepadInputIntegration),
    )

    private val registry: FeatureRegistry get() = AppFeatures.registry

    private fun path(linux: Boolean): PlatformId = if (linux) ProgramRoutes.LINUX else ProgramRoutes.WINDOWS

    /** The extra the HUD mode is stored under (`hudMode`). */
    @JvmStatic
    fun hudExtraName(): String = HudFeature.legacyExtras.getValue("mode")

    /** True when the path shows the HUD at all. */
    @JvmStatic
    fun hudOffered(linux: Boolean): Boolean = registry.hud(path(linux)) != null

    /**
     * The HUD mode from the stored extra, or the container's `showFPS` flag when the extra is empty (on gives the Modern mode). A
     * stored number is returned as it is (an old on-mode keeps meaning "on"); text that is not a number counts as off.
     */
    @JvmStatic
    fun hudMode(storedExtra: String?, containerShowFps: Boolean): Int {
        if (storedExtra.isNullOrEmpty()) return if (containerShowFps) HudFeature.onMode else HudFeature.offMode
        return storedExtra.toIntOrNull() ?: HudFeature.offMode
    }

    @JvmStatic
    fun hudEnabled(storedExtra: String?, containerShowFps: Boolean): Boolean = hudMode(storedExtra, containerShowFps) != HudFeature.offMode

    /** Any stored on-mode reads as the one on-mode; what the editors show and write. */
    @JvmStatic
    fun normalizeHudMode(mode: Int): Int = if (mode == HudFeature.offMode) HudFeature.offMode else HudFeature.onMode

    /** True when [linux]'s path declares the overlay gamepad. */
    @JvmStatic
    fun overlayOffered(linux: Boolean): Boolean = registry.input(path(linux), InputKind.OVERLAY) != null

    /** True when the path declares the physical gamepad. */
    @JvmStatic
    fun physicalGamepadOffered(linux: Boolean): Boolean = registry.input(path(linux), InputKind.PHYSICAL_GAMEPAD) != null
}
