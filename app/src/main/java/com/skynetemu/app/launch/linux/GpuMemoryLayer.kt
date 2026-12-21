package com.skynetemu.app.launch.linux

import com.skynetemu.core.api.LaunchContext
import com.skynetemu.core.api.LaunchPlanBuilder
import com.skynetemu.core.api.LaunchStep
import com.skynetemu.core.api.PlanEffect
import com.winlator.cmod.linux.LinuxGpuMemory
import org.json.JSONObject
import java.io.File

/**
 * What `LinuxGpuMemory.prepare` needs to know, read once at the edge: the container's budget, where the layer manifests go, the staged
 * helper script, which loader the process uses, and the layer libraries staged out of the APK (only when a budget is set).
 */
data class GpuMemoryLayerFacts(
    /** The normalised budget in MiB, "0" for none. */
    val megabytes: String,
    /** Absolute path of the folder with one sub-folder of manifests per loader ABI. */
    val layerRoot: String,
    /** The staged helper script, or null when it could not be staged. */
    val script: String?,
    /** `aarch64`, `x86_64`, `i686` or `bionic`. */
    val variant: String,
    val bionic: Boolean,
    val activate: Boolean,
    /** ABI -> staged layer library, in staging order; empty when neither a budget nor a queue count is set. */
    val libraries: Map<String, String>,
    /** The number of queues the layer makes the graphics family report ("2" to "8"), "0" for none. A game whose start-up needs more queues than the driver offers. */
    val queues: String = "0",
) {
    /** Whether the layer does anything: a memory budget or a queue count. */
    val wanted: Boolean get() = "0" != megabytes || "0" != queues
}

/**
 * The GPU memory budget layer, planned: the environment edit and the manifest files, as data. `LinuxGpuMemory.prepare` is this plan
 * applied at once; the L4 and L6 steps put the same edit into a launch plan.
 */
object GpuMemoryLayer {
    const val MANIFEST = "VkLayer_skynet_gpu_memory.json"

    /** The Vulkan loader variant: `bionic` for the Android-libc sessions, else by emulator and program (see `LinuxGpuMemory.prepare`). */
    @JvmStatic
    fun variant(bionic: Boolean, fexWithoutThunks: Boolean, elfMachine: Int, gl32: Boolean): String {
        var variant = "aarch64"
        if (bionic) variant = "bionic" else if (fexWithoutThunks) variant = "x86_64"
        if (!bionic && elfMachine == 183) variant = "aarch64"
        if (!bionic && elfMachine == 3) variant = if (gl32) "aarch64" else "i686"
        return variant
    }

    /** The layer manifests to write (folders and files), in the order the old code wrote them. Empty without a budget. */
    @JvmStatic
    fun effects(f: GpuMemoryLayerFacts): List<PlanEffect> {
        if (!f.wanted) return emptyList()
        val out = ArrayList<PlanEffect>()
        for ((abi, library) in f.libraries) {
            val dir = File(f.layerRoot, abi)
            val layer = JSONObject().put("name", LinuxGpuMemory.LAYER).put("type", "GLOBAL")
                .put("library_path", library).put("api_version", "1.3.0")
                .put("implementation_version", "1").put("description", "SkyNet reported GPU memory budget")
            out.add(PlanEffect.CreateDirectory(dir.path))
            out.add(PlanEffect.WriteFile(File(dir, MANIFEST).path, JSONObject().put("file_format_version", "1.2.0").put("layer", layer).toString()))
        }
        return out
    }

    /** The environment edit: the budget variables, then the layer path variables as `LinuxGpuMemory.apply` edits them. */
    @JvmStatic
    fun applyEnvironment(f: GpuMemoryLayerFacts, env: MutableMap<String, String>) {
        env[LinuxGpuMemory.ENV] = f.megabytes
        if ("0" != f.queues) {
            // The queues the layer reports must be creatable: Turnip backs every queue above the first with the first one's submit queue.
            env[LinuxGpuMemory.QUEUES_ENV] = f.queues
            env["tu_emulate_second_queue"] = "true"
        } else env.remove(LinuxGpuMemory.QUEUES_ENV)
        env["SKY_GPU_MEMORY_LAYER_ROOT"] = f.layerRoot
        f.script?.let { env["SKY_GPU_MEMORY_SCRIPT"] = it }
        env["SKY_GPU_MEMORY_VARIANT"] = f.variant
        LinuxGpuMemory.apply(env, f.bionic, f.activate)
    }

    /**
     * The same edit on a launch plan's environment, in the way the Android-libc builders did it: the budget variables and the layer
     * edit on a copy of the environment, then the copy's differences written back (the layer path variables the edit emptied are
     * removed, every changed or new entry is put). Only entries that differ are written, so the provenance names this step only for
     * what it changed.
     */
    @JvmStatic
    fun reconcile(f: GpuMemoryLayerFacts, plan: LaunchPlanBuilder) {
        val memory = LinkedHashMap(plan.environmentSnapshot())
        applyEnvironment(f, memory)
        for (key in listOf("VK_INSTANCE_LAYERS", "VK_LAYER_PATH", "VK_ADD_LAYER_PATH"))
            if (!memory.containsKey(key) && plan.env(key) != null) plan.unsetEnv(key)
        for ((key, value) in memory) if (plan.env(key) != value) plan.overrideEnv(key, value)
        for (effect in effects(f)) plan.addEffect(effect)
    }
}

/** The GPU memory layer as a step of the Android-libc plans (L4, L6). */
class GpuMemoryReconcileStep(private val facts: GpuMemoryLayerFacts) : LaunchStep {
    override fun apply(context: LaunchContext, plan: LaunchPlanBuilder) = GpuMemoryLayer.reconcile(facts, plan)
}
