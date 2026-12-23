package com.skynetemu.core.api.features

import com.skynetemu.core.api.LaunchContext
import com.skynetemu.core.api.LaunchPlanBuilder
import com.skynetemu.core.api.Plugin
import com.skynetemu.core.api.PluginId
import com.skynetemu.core.api.PluginKind
import com.skynetemu.core.api.SettingsSchema

/** Whether a path can run a feature for one launch. No null objects: a feature that cannot run says why. */
sealed interface Support {
    object Supported : Support

    data class Unsupported(val reason: String) : Support
}

/**
 * A shared, platform-neutral feature: its logic, its settings schema and its requirements. A shared feature never names a path or a game;
 * a feature of one game is a [com.skynetemu.core.api.games.GameFeature], declared by that game's adapter.
 */
interface Feature : Plugin {
    /** The feature's typed settings (shorthand for its default settings section). */
    val settings: SettingsSchema
}

/** The live session a feature attaches to (observers, metric sources). Marker for now; the paths widen it. */
interface SessionHandle

/** What a path implements to run a feature, or declares it cannot (see [FeatureDeclaration]). */
interface FeatureIntegration<F : Feature> {
    fun support(context: LaunchContext): Support = Support.Supported

    /**
     * Environment, layers, preload entries and files the feature needs on this path. Phase 4e: no launch code calls this yet; the work
     * is still done by the planners' steps and `LsfgManager`, and moves here when a launch plan golden covers it.
     */
    fun contribute(context: LaunchContext, plan: LaunchPlanBuilder) {}

    /** Runtime hooks at session start. Phase 4e: not called yet (sessions arm features through their own edge calls). */
    fun attach(session: SessionHandle) {}
}

/**
 * One line of a path's feature list: the feature and the path's integration, or null when the path does not offer it
 * ([unsupportedReason] then says why). Reading the list of a path shows exactly what it ships.
 */
data class FeatureDeclaration(
    val feature: Feature,
    val integration: FeatureIntegration<*>?,
    val unsupportedReason: String = "",
) {
    val supported: Boolean get() = integration != null
}

/** A shader file a plugin ships, by path in the app's sources (the build compiles it). */
data class ShaderAsset(val path: String)

/** How an upscaler runs. */
enum class UpscalerDelivery {
    /** A shader run by the compositor's renderer on the finished picture. */
    COMPOSITOR_FILTER,

    /** A payload inside the game's process scales each frame before it is presented. */
    IN_GAME,
}

/**
 * An upscaler. Its [id] is the stable persisted id; [legacyFilterMode] maps today's persisted integer (the extra
 * `graphicsFilterMode`) to it, so shortcuts and containers made by earlier builds keep their upscaler.
 */
interface UpscalerPlugin : Feature {
    override val kind: PluginKind get() = PluginKind.UPSCALER

    /** The name in the sidebar's spinner. */
    val label: String

    /** The name in the editors' list, or null when the editors do not offer it. */
    val editorLabel: String? get() = null

    /** Position in the editors' list (lower first); meaningful only with [editorLabel]. */
    val editorOrder: Int get() = 0

    val delivery: UpscalerDelivery

    /** The integer persisted by earlier builds (and by today's spinner: its position plus two). */
    val legacyFilterMode: Int

    /** What a launch uses instead when this one cannot run on the game at hand (for example basic lighting). */
    val fallback: PluginId? get() = null

    /** What the user is told when [requires] is not met. */
    val unavailableText: String get() = ""

    /** Setting name (in [settings]) to the shortcut or container extra it is persisted under today. */
    val legacyExtras: Map<String, String> get() = emptyMap()

    fun shaders(): List<ShaderAsset>
}

/** An upscaler as one path offers it: usable, or not and why. */
data class UpscalerAvailability(val plugin: UpscalerPlugin, val available: Boolean, val reason: String)
