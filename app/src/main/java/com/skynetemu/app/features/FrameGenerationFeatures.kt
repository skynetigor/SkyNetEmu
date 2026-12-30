package com.skynetemu.app.features

import android.content.Context
import com.skynetemu.app.launch.linux.LsfgHostFacts
import com.skynetemu.app.launch.linux.LsfgHostRenderer
import com.skynetemu.app.launch.linux.LsfgHostRendererStep
import com.skynetemu.app.routing.ProgramRoutes
import com.skynetemu.core.api.Extension
import com.skynetemu.core.api.LaunchContext
import com.skynetemu.core.api.LaunchPlanBuilder
import com.skynetemu.core.api.LaunchStep
import com.skynetemu.core.api.PluginId
import com.skynetemu.core.api.PluginKind
import com.skynetemu.core.api.SchemaVersion
import com.skynetemu.core.api.SettingKey
import com.skynetemu.core.api.SettingScope
import com.skynetemu.core.api.SettingsSchema
import com.skynetemu.core.api.features.Feature
import com.skynetemu.core.api.features.FeatureDeclaration
import com.skynetemu.core.api.features.FeatureIntegration
import com.skynetemu.core.api.features.Support
import com.skynetemu.core.features.FeatureRegistry
import com.winlator.cmod.container.Container
import com.winlator.cmod.core.EnvVars
import com.winlator.cmod.xenvironment.ImageFs
import com.winlator.cmod.lsfg.LsfgManager

/**
 * Frame generation (Lossless Scaling through the lsfg-vk layer). The settings are typed keys that map to the extras and app preferences
 * earlier builds persisted, so nothing is migrated: [legacyExtras] names the extra of each setting, [legacyPrefs] the app-wide default.
 * `LsfgManager` still resolves the values (session over container over app default) and owns the Lossless.dll, the config file and the
 * compositor state; the Linux paths integrate through [LinuxFrameGenIntegration].
 */
object FrameGenerationFeature : Feature {
    const val EXTRA_MULTIPLIER = "lsfgMultiplier"
    const val EXTRA_FLOW_SCALE = "lsfgFlowScale"
    const val EXTRA_PERFORMANCE_MODE = "lsfgPerformanceMode"
    const val EXTRA_PRESENT_MODE = "lsfgPresentMode"

    /**
     * Which engine generates the frames: "lsfg" (Lossless Scaling through a user-imported Lossless.dll) or "zerofg" (built in). Additive:
     * absent means "lsfg", exactly what every build before it did; nothing is rewritten on load. A shortcut's value wins over its container's.
     */
    const val EXTRA_ENGINE = "frameGenEngine"
    const val ENGINE_LSFG = "lsfg"
    const val ENGINE_ZEROFG = "zerofg"

    /**
     * The "Load frame generation" switch, whatever the engine: "0" keeps frame generation out of the pipeline entirely (no layer, no
     * generation in the compositor, nothing armed, and the game's sidebar offers none of it); anything else loads it (LSFG once Lossless.dll
     * is imported, ZeroFG always). The engine only chooses which engine runs when it is loaded.
     */
    const val EXTRA_LAYER = "lsfgLayer"
    const val PREF_FLOW_SCALE = "lsfg_flow_scale"
    const val PREF_PERFORMANCE_MODE = "lsfg_performance_mode"
    const val PREF_PRESENT_MODE = "lsfg_present_mode"
    const val PRESENT_MODE_MAILBOX = "mailbox"
    const val PRESENT_MODE_FIFO = "fifo"

    override val id = PluginId("frame-generation")
    override val kind get() = PluginKind.FEATURE

    private val scopes = setOf(SettingScope.GLOBAL, SettingScope.CONTAINER, SettingScope.SHORTCUT)
    override val settings = SettingsSchema(
        id, SchemaVersion.V1, listOf(
            SettingKey.int(id, "multiplier", 0, 0..4, "Frames shown per game frame: 0 is off, 2 to 4 generate frames", scopes),
            SettingKey.decimal(id, "flow-scale", 0.80, 0.25..1.0, "Motion estimation resolution scale", scopes),
            SettingKey.bool(id, "performance-mode", true, "The layer's faster, lighter model", scopes),
            SettingKey.text(id, "present-mode", PRESENT_MODE_MAILBOX, "mailbox or fifo", scopes),
            SettingKey.text(id, "engine", ENGINE_LSFG, "lsfg (Lossless Scaling, needs Lossless.dll) or zerofg (built in); absent means lsfg", setOf(SettingScope.CONTAINER, SettingScope.SHORTCUT)),
            SettingKey.bool(id, "layer", true, "Load frame generation at all, with any engine: off leaves it out of the pipeline completely", setOf(SettingScope.CONTAINER, SettingScope.SHORTCUT)),
        )
    )

    /** Setting name to the shortcut or container extra it is persisted under (a boolean is "1" or "0"; the layer's absent value is on). */
    val legacyExtras = mapOf(
        "multiplier" to EXTRA_MULTIPLIER, "flow-scale" to EXTRA_FLOW_SCALE, "performance-mode" to EXTRA_PERFORMANCE_MODE,
        "present-mode" to EXTRA_PRESENT_MODE, "layer" to EXTRA_LAYER, "engine" to EXTRA_ENGINE,
    )

    /** Setting name to the app preference holding the app-wide default. */
    val legacyPrefs = mapOf("flow-scale" to PREF_FLOW_SCALE, "performance-mode" to PREF_PERFORMANCE_MODE, "present-mode" to PREF_PRESENT_MODE)

    override fun extensions(): List<Extension> = emptyList()
}

/** The Linux runtimes that run frame generation, one integration each (the plan's "per runtime backend"). */
enum class LinuxFrameGenRuntime { LIFTED, FEX_BIONIC, BOX64_BIONIC, RUNTIME }

/**
 * Frame generation on one Linux runtime. All four arm the layer in the host compositor (the guest's Vulkan calls reach the host's loader),
 * so nothing goes into the program's environment: arming writes `conf.toml` and tells the compositor how many frames to generate.
 * The facts are read at the edge ([readFacts]); the launch plans declare the arming as a hook ([step]); the applier performs it ([apply]).
 */
open class LinuxHostFrameGenIntegration(val runtime: LinuxFrameGenRuntime) : FeatureIntegration<FrameGenerationFeature> {
    override fun support(context: LaunchContext): Support = Support.Supported

    /** The hook of the plan, with facts read earlier by [readFacts]. */
    fun step(facts: LsfgHostFacts): LaunchStep = LsfgHostRendererStep(facts)

    override fun contribute(context: LaunchContext, plan: LaunchPlanBuilder) {}

    /** Selects the host compositor and reads what arming needs (in this order, as the call sites did). */
    fun readFacts(context: Context, container: Container): LsfgHostFacts {
        LsfgManager.useHostRenderer(true)
        return LsfgManager.hostRendererFacts(context, container)
    }

    /** Performs the arming the plan declared: stale vsync file, config, compositor multiplier and flow scale. */
    fun apply(context: Context, container: Container, facts: LsfgHostFacts) {
        LsfgManager.applyHostRenderer(context, container, LsfgHostRenderer.plan(facts))
    }

    /** True when the layer is armed with a multiplier of 2 or more (the session generates frames). */
    fun generatesFrames(context: Context, container: Container): Boolean =
        LsfgManager.isArmed(context, container) && LsfgManager.getMultiplier(container) >= 2
}

/** FEX on Android's C library arms at the edge of its direct session (no plan hook yet): select the host compositor, then arm. */
object FexBionicFrameGenIntegration : LinuxHostFrameGenIntegration(LinuxFrameGenRuntime.FEX_BIONIC) {
    fun armAtEdge(context: Context, imageFs: ImageFs, container: Container, nativeEnv: EnvVars) {
        LsfgManager.useHostRenderer(true)
        LsfgManager.prepareLaunch(context, imageFs, container, nativeEnv)
    }
}

object LiftedFrameGenIntegration : LinuxHostFrameGenIntegration(LinuxFrameGenRuntime.LIFTED)
object Box64BionicFrameGenIntegration : LinuxHostFrameGenIntegration(LinuxFrameGenRuntime.BOX64_BIONIC)
/** A session of the glibc runtime (the desktop, the Steam host, a native program). */
object RuntimeFrameGenIntegration : LinuxHostFrameGenIntegration(LinuxFrameGenRuntime.RUNTIME)

/** The Linux path's integration: dispatches to the runtime's own. */
object LinuxFrameGenIntegration : FeatureIntegration<FrameGenerationFeature> {
    private val runtimes: Map<LinuxFrameGenRuntime, LinuxHostFrameGenIntegration> = mapOf(
        LinuxFrameGenRuntime.LIFTED to LiftedFrameGenIntegration,
        LinuxFrameGenRuntime.FEX_BIONIC to FexBionicFrameGenIntegration,
        LinuxFrameGenRuntime.BOX64_BIONIC to Box64BionicFrameGenIntegration,
        LinuxFrameGenRuntime.RUNTIME to RuntimeFrameGenIntegration,
    )

    fun forRuntime(runtime: LinuxFrameGenRuntime): LinuxHostFrameGenIntegration = runtimes.getValue(runtime)
}

/** The Windows path keeps its own code (decision D25: the Wine layer in `LsfgManager.prepareLaunch`); this only marks that it offers frame generation. */
object LegacyFrameGenIntegration : FeatureIntegration<FrameGenerationFeature>

/** Frame generation's declarations and the helpers callers use instead of reaching into `LsfgManager` for path questions. */
object FrameGenerationFeatures {
    /** The Linux path's frame generation declarations (a share of [AppFeatures.registry]). */
    val linuxDeclarations: List<FeatureDeclaration> = listOf(FeatureDeclaration(FrameGenerationFeature, LinuxFrameGenIntegration))

    /** The Windows path's frame generation declarations. */
    val windowsDeclarations: List<FeatureDeclaration> = listOf(FeatureDeclaration(FrameGenerationFeature, LegacyFrameGenIntegration))

    private val registry: FeatureRegistry get() = AppFeatures.registry

    private fun declaration(linux: Boolean) =
        registry.find(if (linux) ProgramRoutes.LINUX else ProgramRoutes.WINDOWS, FrameGenerationFeature.id)

    /** Whether the path offers frame generation (the editors and the sidebar show it only then). */
    @JvmStatic
    fun offered(linux: Boolean): Boolean = declaration(linux)?.supported == true

    /** Why a path does not offer it; empty when it does. */
    @JvmStatic
    fun unsupportedReason(linux: Boolean): String = declaration(linux)?.unsupportedReason.orEmpty()

    /** The integration of a Linux runtime, or null when the Linux path does not declare frame generation. */
    @JvmStatic
    fun linux(runtime: LinuxFrameGenRuntime): LinuxHostFrameGenIntegration? =
        (declaration(true)?.integration as? LinuxFrameGenIntegration)?.forRuntime(runtime)

    /** The plan hook for [runtime]; a runtime that is not declared contributes nothing. */
    @JvmStatic
    fun hostStep(runtime: LinuxFrameGenRuntime, facts: LsfgHostFacts): LaunchStep =
        linux(runtime)?.step(facts) ?: LaunchStep { _, _ -> }
}
