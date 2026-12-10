package com.skynetemu.app.features

import android.util.Log
import com.skynetemu.app.routing.ProgramRoutes
import com.skynetemu.core.api.PlatformId
import com.skynetemu.core.api.PluginId
import com.skynetemu.core.api.SchemaVersion
import com.skynetemu.core.api.SettingsSchema
import com.skynetemu.core.api.Extension
import com.skynetemu.core.api.features.FeatureDeclaration
import com.skynetemu.core.api.features.FeatureIntegration
import com.skynetemu.core.api.features.ShaderAsset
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

/** The renderer runs the filter by its mode; there is nothing to add to a launch. */
object CompositorFilterIntegration : FeatureIntegration<SpatialUpscaler>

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
        spatial.map { FeatureDeclaration(it, CompositorFilterIntegration) }

    /** The Windows path's upscaler declarations. */
    val windowsDeclarations: List<FeatureDeclaration> =
        spatial.map { FeatureDeclaration(it, LegacyUpscalerIntegration) }

    /** The app-wide registry ([AppFeatures]); the declarations above are this feature's share of it. */
    private val registry: FeatureRegistry get() = AppFeatures.registry

    private fun path(linux: Boolean): PlatformId = if (linux) ProgramRoutes.LINUX else ProgramRoutes.WINDOWS

    /** The sidebar's upscaler list in spinner order: what the path offers. */
    @JvmStatic
    fun sidebarUpscalers(linux: Boolean): List<UpscalerPlugin> = registry.upscalers(path(linux))

    /** The spinner's label for [plugin]. */
    @JvmStatic
    fun sidebarLabel(plugin: UpscalerPlugin): String = plugin.label

    private val spinnerOrder: List<UpscalerPlugin> get() = registry.upscalers(ProgramRoutes.LINUX)

    /** The persisted integer of the spinner's item at [position] of the full list (stable whatever the list shows). */
    @JvmStatic
    fun filterModeAtPosition(position: Int): Int = spinnerOrder.getOrNull(position)?.legacyFilterMode ?: (position + 2)

    /** The spinner position of a persisted integer, or -1 when no upscaler has it. */
    @JvmStatic
    fun positionOfFilterMode(mode: Int): Int = spinnerOrder.indexOfFirst { it.legacyFilterMode == mode }

    /** The mode of the in-game temporal upscaler (SGSR 2) that earlier builds could store; it was removed. */
    private const val REMOVED_SGSR2_MODE = 7

    /** What a stored SGSR 2 mode now means: Lanczos 2, the owner's blind-test winner. */
    private val SGSR2_REPLACEMENT: Int get() = Lanczos2Upscaler.legacyFilterMode

    /**
     * The mode to use for a persisted integer. Mode 7 (SGSR 2) no longer exists: it is read as Lanczos 2, with one log line; nothing is written
     * back, the stored value stays as it is. Any other integer is returned as it is.
     */
    @JvmStatic
    fun effectiveMode(stored: Int): Int {
        if (stored != REMOVED_SGSR2_MODE) return stored
        Log.i("UpscalerFeatures", "Upscaler mode 7 (SGSR 2) was removed: using Lanczos 2")
        return SGSR2_REPLACEMENT
    }

    /** [effectiveMode] for a persisted text: a text that is no integer is returned as it is. */
    @JvmStatic
    fun effectiveMode(stored: String?): String? {
        val mode = stored?.trim()?.toIntOrNull() ?: return stored
        return if (mode == REMOVED_SGSR2_MODE) effectiveMode(mode).toString() else stored
    }

    /** The Linux editors' upscaler list: persisted integer to label, after "Off". */
    @JvmStatic
    fun editorModes(): List<Pair<String, String>> =
        listOf("0" to "Off (plain scaling)") + spinnerOrder.filter { it.editorLabel != null }.sortedBy { it.editorOrder }
            .map { it.legacyFilterMode.toString() to it.editorLabel!! }
}
