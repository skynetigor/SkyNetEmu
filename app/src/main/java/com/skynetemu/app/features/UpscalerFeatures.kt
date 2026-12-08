package com.skynetemu.app.features

import com.skynetemu.app.routing.ProgramRoutes
import com.skynetemu.core.api.LaunchContext
import com.skynetemu.core.api.PlatformId
import com.skynetemu.core.api.PluginId
import com.skynetemu.core.api.Requirement
import com.skynetemu.core.api.SchemaVersion
import com.skynetemu.core.api.SettingKey
import com.skynetemu.core.api.SettingScope
import com.skynetemu.core.api.SettingsSchema
import com.skynetemu.core.api.Extension
import com.skynetemu.core.api.features.FeatureDeclaration
import com.skynetemu.core.api.features.FeatureIntegration
import com.skynetemu.core.api.features.ShaderAsset
import com.skynetemu.core.api.features.Support
import com.skynetemu.core.api.features.UpscalerDelivery
import com.skynetemu.core.api.features.UpscalerPlugin
import com.skynetemu.core.features.FeatureRegistry

private val NO_EXTENSIONS: List<Extension> = emptyList()

/** A compositor filter: a fragment shader run by the Vulkan renderer. Has no settings of its own (the sidebar's sharpness slider is shared). */
abstract class SpatialUpscaler(
    idValue: String,
    override val label: String,
    override val legacyFilterMode: Int,
    private val shader: String,
    override val editorLabel: String? = null,
    override val editorOrder: Int = 0,
) : UpscalerPlugin {
    override val id: PluginId = PluginId(idValue)
    override val settings: SettingsSchema = SettingsSchema(id, SchemaVersion.V1, emptyList())
    override val delivery: UpscalerDelivery get() = UpscalerDelivery.COMPOSITOR_FILTER
    override fun extensions(): List<Extension> = NO_EXTENSIONS
    override fun shaders(): List<ShaderAsset> = listOf(ShaderAsset(shader))
}

object Sgsr1Upscaler : SpatialUpscaler("sgsr1", "SGSR", 2, "window_sgsr.frag", "SGSR (Qualcomm)", 1)

object FsrStyleUpscaler : SpatialUpscaler("fsr-style", "FSR-style", 3, "window_fsr1.frag", "FSR-style (an SGSR variant)", 2)

object Lanczos2Upscaler : SpatialUpscaler("lanczos2", "Lanczos 2", 4, "window_lanczos.frag", "Lanczos 2", 4)

object ColorBoostUpscaler : SpatialUpscaler("color-boost", "Color Boost", 5, "window_postfx.frag")

object AmdFsr1Upscaler : SpatialUpscaler("amd-fsr1", "AMD FSR 1.0", 6, "window_amdfsr.frag", "AMD FSR 1.0 (EASU + RCAS)", 3)

/**
 * SGSR 2, the in-game temporal upscaler (the interposer of a lifted game; see beamng-039-sgsr2-upscaling.md). The game renders at its own
 * resolution and the payload upscales each frame. It needs the frame's motion vectors and depth, and uses the compositor's FSR-style
 * filter when a game cannot provide them for this launch (basic lighting).
 */
object Sgsr2InGameUpscaler : UpscalerPlugin {
    const val EXTRA_GAME_RESOLUTION = "gameResolution"
    const val EXTRA_ASPECT = "upscaleAspect"
    const val EXTRA_SHARPNESS = "sgsr2Sharp"
    const val EXTRA_ANTIALIAS = "sgsr2AA"
    const val EXTRA_VELOCITY = "sgsr2Velocity"
    const val EXTRA_SHADOWS = "sgsr2Shadows"

    override val id = PluginId("sgsr2-ingame")
    override val label = "SGSR 2 (temporal)"
    override val legacyFilterMode = 7
    override val delivery get() = UpscalerDelivery.IN_GAME
    override val requires = setOf(Requirement.MOTION_VECTORS, Requirement.DEPTH)
    override val fallback get() = FsrStyleUpscaler.id
    override val unavailableText =
        "SGSR 2 (temporal) needs motion vectors from the game; this game does not provide them, so only spatial upscalers are offered."

    private val scopes = setOf(SettingScope.SHORTCUT, SettingScope.CONTAINER)
    override val settings = SettingsSchema(
        id, SchemaVersion.V1, listOf(
            SettingKey.text(id, "game-resolution", "960x544", "What the game renders at", scopes),
            SettingKey.text(id, "aspect", "auto", "auto, stretch or fit", scopes),
            SettingKey.int(id, "sharpness", 30, 0..100, "Output sharpening, 0 is off", scopes),
            SettingKey.text(id, "anti-aliasing", "smaa", "none, fxaa or smaa", scopes),
            SettingKey.bool(id, "velocity", true, "Use the game's velocity buffer", scopes),
            SettingKey.text(id, "shadows", "auto", "The game's shadow quality: auto, Lowest, Low, Normal, High", scopes),
        )
    )
    override val legacyExtras = mapOf(
        "game-resolution" to EXTRA_GAME_RESOLUTION, "aspect" to EXTRA_ASPECT, "sharpness" to EXTRA_SHARPNESS,
        "anti-aliasing" to EXTRA_ANTIALIAS, "velocity" to EXTRA_VELOCITY, "shadows" to EXTRA_SHADOWS,
    )

    override fun extensions(): List<Extension> = NO_EXTENSIONS

    /** The payload ships its own shaders (compute and HLSL, inside the game's folder); the app compiles none. */
    override fun shaders(): List<ShaderAsset> = emptyList()
}

/** The renderer runs the filter by its mode; there is nothing to add to a launch. */
object CompositorFilterIntegration : FeatureIntegration<SpatialUpscaler>

/** The runtime's configuration (`SKY_UP*`) is still written by `LinuxUpscale.apply` into the launch options; moves to a launch step later. */
object InGameInterposerIntegration : FeatureIntegration<Sgsr2InGameUpscaler> {
    override fun support(context: LaunchContext): Support = Support.Supported
}

/** The Windows path keeps its own code (decision D25); this only lists what the shared spinner shows there. */
object LegacyUpscalerIntegration : FeatureIntegration<SpatialUpscaler>

/**
 * The upscalers of the app, one plugin each, and the two path declarations. The persisted integer of earlier builds (the extra
 * `graphicsFilterMode`, also the renderer's filter mode) stays the stored value; each plugin owns the mapping to its string id, so
 * shortcuts made by earlier builds keep their upscaler. Shared code asks this object instead of counting spinner positions.
 *
 * Phase 4a: the renderer's filter modes are still the native switch (`VulkanRendererFilters.cpp`); a plugin names its shaders but the
 * renderer does not yet run a plugin's stage.
 */
object UpscalerFeatures {
    private val spatial = listOf(Sgsr1Upscaler, FsrStyleUpscaler, Lanczos2Upscaler, ColorBoostUpscaler, AmdFsr1Upscaler)

    /** The Linux path's upscaler declarations. Order is the spinner's order: position plus two is the persisted integer. */
    val linuxDeclarations: List<FeatureDeclaration> =
        spatial.map { FeatureDeclaration(it, CompositorFilterIntegration) } +
            FeatureDeclaration(Sgsr2InGameUpscaler, InGameInterposerIntegration)

    /** The Windows path's upscaler declarations. */
    val windowsDeclarations: List<FeatureDeclaration> =
        spatial.map { FeatureDeclaration(it, LegacyUpscalerIntegration) } +
            FeatureDeclaration(Sgsr2InGameUpscaler, null, "The in-game upscaler runs only on the Linux path.")

    /** The app-wide registry ([AppFeatures]); the declarations above are this feature's share of it. */
    private val registry: FeatureRegistry get() = AppFeatures.registry

    @JvmField
    val SGSR2: UpscalerPlugin = Sgsr2InGameUpscaler

    /** The renderer's mode for SGSR 2. */
    @JvmStatic
    fun sgsr2FilterMode(): Int = Sgsr2InGameUpscaler.legacyFilterMode

    /** The renderer's mode used for SGSR 2 when the game cannot provide its inputs (the declared fallback). */
    @JvmStatic
    fun sgsr2FallbackFilterMode(): Int = registry.fallbackFor(ProgramRoutes.LINUX, Sgsr2InGameUpscaler)?.legacyFilterMode ?: 0

    private fun path(linux: Boolean): PlatformId = if (linux) ProgramRoutes.LINUX else ProgramRoutes.WINDOWS

    /** What a game provides, from the capability words its adapter or container gives ("temporal": the frame, its motion vectors and depth). */
    @JvmStatic
    fun provided(capabilityWords: String): Set<Requirement> =
        if ((" $capabilityWords ").contains(" temporal ")) setOf(Requirement.MOTION_VECTORS, Requirement.DEPTH) else emptySet()

    /** The sidebar's upscaler list in spinner order: what the path offers and the game can use. */
    @JvmStatic
    fun sidebarUpscalers(linux: Boolean, capabilityWords: String): List<UpscalerPlugin> {
        val path = path(linux)
        val provided = provided(capabilityWords)
        return registry.upscalers(path).filter { registry.availability(path, it, provided).available }
    }

    /** True when the Linux path can run [plugin] for a game with these capability words. */
    @JvmStatic
    fun available(plugin: UpscalerPlugin, capabilityWords: String): Boolean =
        registry.availability(ProgramRoutes.LINUX, plugin, provided(capabilityWords)).available

    /** The spinner's label for [plugin]; the one using its fallback says so. */
    @JvmStatic
    fun sidebarLabel(plugin: UpscalerPlugin, fallbackActive: Boolean): String {
        val fallback = if (fallbackActive) registry.fallbackFor(ProgramRoutes.LINUX, plugin) else null
        return if (fallback != null) fallback.label + " (fallback)" else plugin.label
    }

    private val spinnerOrder: List<UpscalerPlugin> get() = registry.upscalers(ProgramRoutes.LINUX)

    /** The persisted integer of the spinner's item at [position] of the full list (stable whatever the list shows). */
    @JvmStatic
    fun filterModeAtPosition(position: Int): Int = spinnerOrder.getOrNull(position)?.legacyFilterMode ?: (position + 2)

    /** The spinner position of a persisted integer, or -1 when no upscaler has it. */
    @JvmStatic
    fun positionOfFilterMode(mode: Int): Int = spinnerOrder.indexOfFirst { it.legacyFilterMode == mode }

    /**
     * The renderer's own filter mode for a persisted integer: an in-game upscaler leaves the compositor's scaling off, or uses its
     * fallback filter when [fallbackActive]. Any other mode is the renderer's mode.
     */
    @JvmStatic
    fun compositorFilterMode(mode: Int, fallbackActive: Boolean): Int {
        val plugin = spinnerOrder.firstOrNull { it.legacyFilterMode == mode } ?: return mode
        if (plugin.delivery != UpscalerDelivery.IN_GAME) return mode
        return if (fallbackActive) registry.fallbackFor(ProgramRoutes.LINUX, plugin)?.legacyFilterMode ?: 0 else 0
    }

    /** The Linux editors' upscaler list: persisted integer to label, after "Off". */
    @JvmStatic
    fun editorModes(): List<Pair<String, String>> =
        listOf("0" to "Off (plain scaling)") + spinnerOrder.filter { it.editorLabel != null }.sortedBy { it.editorOrder }
            .map { it.legacyFilterMode.toString() to it.editorLabel!! }
}
