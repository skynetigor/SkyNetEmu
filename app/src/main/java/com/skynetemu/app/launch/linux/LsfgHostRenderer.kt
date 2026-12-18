package com.skynetemu.app.launch.linux

import com.skynetemu.core.api.LaunchContext
import com.skynetemu.core.api.LaunchPlanBuilder
import com.skynetemu.core.api.LaunchStep
import java.util.Locale

/**
 * What arming frame generation on the host compositor needs, read at the edge (`LsfgManager.hostRendererFacts`). The Linux sessions on
 * Android's C library run the Vulkan layer in the host, so nothing of it goes into the program's environment: arming only writes
 * `conf.toml` and tells the compositor how many frames are generated.
 */
data class LsfgHostFacts @JvmOverloads constructor(
    /** A Lossless.dll was imported and the layer is not switched off. */
    val armed: Boolean,
    /** The layer is not switched off for the container (says why a layer that is not armed is not loaded). */
    val layerEnabled: Boolean,
    /** The multiplier (0 or 2..4); read only when the layer is enabled, else 0. */
    val multiplier: Int,
    val dllPath: String,
    val flowScale: Float,
    val performanceMode: Boolean,
    /** The layer's base frame cap for [multiplier] on this display. */
    val fpsLimit: Int,
    val presentMode: String,
    /** The `[[game]]` profile name the layer matches. */
    val processId: String,
    val configPath: String,
    /** The frame generation engine ("lsfg" or "zerofg"); an older caller that does not pass it means "lsfg". ZeroFG needs no Lossless.dll and writes no conf.toml. */
    val engine: String = "lsfg",
)

/** The result of planning the host-compositor arming: whether it arms, the config file and the values the compositor is given. */
data class LsfgHostPlan(
    val armed: Boolean,
    val configPath: String,
    val configToml: String,
    val multiplier: Int,
    val flowScale: Float,
    /** The log line the old code wrote, with its level ("i" or "w"); null for none. */
    val logLevel: String?,
    val logLine: String?,
    val engine: String = "lsfg",
)

/** Frame generation on the host compositor, planned. Pure: `LsfgManager` applies the plan (config file, compositor state). */
object LsfgHostRenderer {
    private fun clamp(value: Float): Float = Math.max(0.25f, Math.min(1.0f, value))

    @JvmStatic
    fun formatFlowScale(value: Float): String = String.format(Locale.US, "%.2f", clamp(value))

    private fun tomlString(value: String): String = '"' + value.replace("\\", "\\\\").replace("\"", "\\\"") + '"'

    /** conf.toml, as `LsfgManager.writeConfig` writes it. */
    @JvmStatic
    fun toml(dllPath: String, processId: String, multiplier: Int, flowScale: Float, performanceMode: Boolean, fpsLimit: Int, presentMode: String): String {
        val toml = StringBuilder()
        toml.append("version = 1\n\n")
        toml.append("[global]\n")
        toml.append("dll = ").append(tomlString(dllPath)).append('\n')
        toml.append("no_fp16 = false\n\n")
        toml.append("[[game]]\n")
        toml.append("exe = ").append(tomlString(processId)).append('\n')
        toml.append("multiplier = ").append(Math.max(1, Math.min(4, multiplier))).append('\n')
        toml.append("flow_scale = ").append(formatFlowScale(flowScale)).append('\n')
        toml.append("performance_mode = ").append(performanceMode).append('\n')
        toml.append("hdr_mode = false\n")
        toml.append("fps_limit = ").append(fpsLimit).append('\n')
        toml.append("experimental_present_mode = ").append(tomlString(presentMode)).append('\n')
        return toml.toString()
    }

    @JvmStatic
    fun plan(f: LsfgHostFacts): LsfgHostPlan {
        // The shortcut's engine is "off": no layer, no compositor generation, no config file.
        if (f.engine == "off") {
            return LsfgHostPlan(false, f.configPath, "", 0, 0f, "i", "Frame generation is off for this shortcut; not in the pipeline", "off")
        }
        if (f.engine == "zerofg") {
            if (!f.armed) {
                val note = if (!f.layerEnabled) "i" to "Frame generation layer switched off; not loaded" else null
                return LsfgHostPlan(false, f.configPath, "", 0, 0f, note?.first, note?.second, "zerofg")
            }
            // ZeroFG: no Lossless.dll, no conf.toml (an empty toml is never written), only the compositor's multiplier and engine id.
            return LsfgHostPlan(true, f.configPath, "", f.multiplier, 0f, "i",
                String.format(Locale.US, "ZeroFG host compositor: multiplier=%d", f.multiplier), "zerofg")
        }
        if (!f.armed) {
            val note = if (!f.layerEnabled) "i" to "LSFG layer switched off; not loaded"
            else if (f.multiplier >= 2) "w" to "LSFG multiplier set but no Lossless.dll imported; skipping"
            else null
            return LsfgHostPlan(false, f.configPath, "", 0, 0f, note?.first, note?.second)
        }
        return LsfgHostPlan(
            true, f.configPath,
            toml(f.dllPath, f.processId, f.multiplier, f.flowScale, f.performanceMode, f.fpsLimit, f.presentMode),
            f.multiplier, f.flowScale,
            "i", String.format(Locale.US, "LSFG host compositor: multiplier=%d flowScale=%s", f.multiplier, formatFlowScale(f.flowScale)),
        )
    }
}

/**
 * Declares the frame-generation arming for the host compositor as a hook of the plan (the work of `LsfgManager`'s applier at the edge:
 * delete the stale vsync file, write the config atomically, publish multiplier and flow scale to the compositor).
 */
class LsfgHostRendererStep(private val facts: LsfgHostFacts) : LaunchStep {
    override fun apply(context: LaunchContext, plan: LaunchPlanBuilder) {
        val p = LsfgHostRenderer.plan(facts)
        plan.addHook(
            "lsfg-host-renderer",
            if (p.armed && p.engine == "zerofg") "arm ZeroFG: multiplier ${p.multiplier} (no Lossless.dll, no config file)"
            else if (p.armed) "arm: multiplier ${p.multiplier} flowScale ${LsfgHostRenderer.formatFlowScale(p.flowScale)}, config ${p.configPath}\n${p.configToml.trimEnd()}"
            else "not armed" + (p.logLine?.let { ": $it" } ?: ""),
        )
    }
}
