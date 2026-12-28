package com.skynetemu.app.launch.linux

import com.skynetemu.core.api.NoSettingsContext
import com.skynetemu.app.display.DisplayServers
import com.skynetemu.app.display.GuestDisplayEnv
import com.skynetemu.core.api.Contribution
import com.skynetemu.core.api.Extension
import com.skynetemu.core.api.LaunchPhase
import com.skynetemu.core.api.LaunchPlan
import com.skynetemu.core.api.LaunchPlanBuilder
import com.skynetemu.core.api.LaunchStep
import com.skynetemu.core.api.PlanEffect
import com.skynetemu.core.api.PluginId
import org.json.JSONObject
import java.io.File

/** Java's `String.trim()` (every char up to the space), which is not Kotlin's `trim()` (Unicode white space). */
internal fun String.javaTrim(): String = trim { it <= ' ' }

/** A log line a step wants written: the edge writes it where the old code did. Level `I` info, `W` warning, `FW` warning that is also reported (LinuxFail.w). */
internal fun LaunchPlanBuilder.log(level: String, tag: String, message: String) = addHook("log", "$level:$tag:$message")

/** The graphics driver the container chose for the guest (an imported Turnip build or the runtime's own). */
data class GuestDriverFacts(
    /** `LinuxDriverManager.resolve(...)`, "" for none. */
    val driverId: String,
    val installed: Boolean,
    val icdFile: String?,
    /** `usr/share/vulkan/icd.d/freedreno_icd.json` exists in the runtime. */
    val runtimeFreedrenoIcd: Boolean,
)

/** The installed emulator build the container resolves to. */
data class EmulatorBuildFacts(val kind: String, val id: String, val dir: String, val binary: String, val hasHostLibs: Boolean)

/** FEX as the second emulator of a Box64 container (only the 32-bit programs Box64 cannot run), and its 32-bit thunk selection. */
data class Fex32Facts(
    val binary: String,
    val rootfsDir: String,
    val presetPairs: List<String>,
    /** `LinuxFex.prepareFor32Bit(...)`: the thunk selection as the guest sees it, or null. */
    val thunks32: String?,
    val gl32Enabled: Boolean,
    val glVendor: String,
    /** The staged gl32 script (staged only when [thunks32] and [gl32Enabled]). */
    val gl32Script: String?,
)

/** The program's folder, as far as the Box64 variables read it. */
data class ProgramFolderFacts(val hasMimalloc: Boolean, val hasLibcef: Boolean, val parentHasIcudata: Boolean)

data class Box64GuestFacts(
    val libraryPath: String,
    val overrideStamp: Boolean,
    /** The private ELF image cache folder when it could be made, else null. */
    val elfCacheDir: String?,
    val fex32: Fex32Facts?,
    val launcher: String?,
    val mimallocStub: String?,
    /** The staged x86-64 shims, in order (a shim that could not be staged is left out). */
    val shims: List<String>,
    /** The staged mimalloc stub for a program that ships mimalloc. */
    val programMimallocStub: String?,
    val logEnabled: Boolean,
    /** `KEY=value` pairs of the Box64 preset. */
    val presetPairs: List<String>,
    /**
     * The staged host library that answers a system call Android's filter refuses (instead of the process dying of SIGSYS); null when it could not be staged.
     * The launcher preloads it into the Box64 process only (see `skynet-launcher.sh`).
     */
    val sigsysShim: String? = null,
)

data class FexGuestFacts(
    /** Why FEX is not ready (null: ready). */
    val problem: String?,
    val presetPairs: List<String>,
    val rootfsDir: String?,
    val binary: String,
    val launcher: String?,
    val thunks32: String?,
    val gl32Enabled: Boolean,
    val glVendor: String,
    val gl32Script: String?,
)

data class VenusFacts(val dir: String, val socket: String)

data class VenusProbeFacts(val runner: String?, val binary: String?)

/** The frame-pipeline probe layer (an opt-in diagnostic); its manifest was written when the facts were read. */
data class FramePipelineFacts(val layerDir: String, val reportsDir: String)

/**
 * Everything the guest environment of a Linux session on the glibc runtime reads, as plain data, read once at the edge
 * (`com.winlator.cmod.linux.LinuxGuestEnvironment`). The impure helpers (staging out of the APK, the FEX configuration files, the debug Box64
 * copy, the ELF cache folder, the Venus manifests, the frame probe manifest) run there, in the old order, and leave their results here.
 */
data class GuestEnvFacts(
    /** False for the Steam client's session (it needs the startup scripts). */
    val directProgram: Boolean,
    val timeZone: String,
    val displayNumber: Int,
    val glDriverZink: Boolean,
    val pulseSocket: String,
    val gpuRenderer: String?,
    val steamTaskset: String?,
    val steamInstaller: String?,
    val steamLogExport: String?,
    val steamCompatInstaller: String?,
    val steamGpuOff: Boolean,
    val driver: GuestDriverFacts,
    val inputDir: String,
    val inputProtocolV2: Boolean,
    val tuSysmem: Boolean,
    val vulkanPresent: String,
    val lsfg: LsfgHostFacts,
    val emulator: EmulatorBuildFacts?,
    val program: ProgramFolderFacts?,
    val programGuestPath: String?,
    val box64: Box64GuestFacts?,
    val fex: FexGuestFacts?,
    val hostlibsFolder: Boolean,
    val xssFolder: String?,
    /** The container's own variables ("A=1 B=2") and the value that means "none". */
    val containerEnvVars: String?,
    val defaultEnvVars: String,
    val venus: VenusFacts?,
    val venusProbe: VenusProbeFacts?,
    /** The lines of `Winlator/linux-env.txt` in a debug build, null when there is none. */
    val debugEnvLines: List<String>?,
    /** The GPU memory layer facts (staged libraries; the variant is decided from the environment by the step); null for no layer step. */
    val gpu: GpuMemoryLayerFacts?,
    /** The variant inputs of the GPU memory layer. */
    val gpuFexWithoutThunks: Boolean,
    val gpuElfMachine: Int,
    val framePipeline: FramePipelineFacts?,
    /** Cross86 container: the Steam client's session has no x86 emulator of its own, but its compatibility tool still needs the game launcher. */
    val crossLauncher: String? = null,
)

/**
 * The guest environment of the glibc Linux sessions (L1, L2, L3, the Steam client and what the Android-libc builders read from it), as steps
 * writing the child environment of a plan. This is `LinuxSession.guestEnv` split at its natural joints; every entry keeps its place.
 */
object GuestEnvironment {
    const val GPU_STEP = "guest-gpu-memory"
    const val PROBE_STEP = "guest-venus-probe"

    private fun step(id: String, order: Int, block: (LaunchPlanBuilder) -> Unit) =
        Contribution(PluginId(id), Extension.LaunchContribution(LaunchPhase.ENVIRONMENT, order, LaunchStep { _, plan -> block(plan) }, critical = true))

    private const val VENUS_LAYER = "VK_LAYER_DROIDDECK_mali_compat"
    const val SDL_JOYSTICK_DEVICE = "/dev/input/event0:/dev/input/event1:/dev/input/event2:/dev/input/event3"

    @JvmStatic
    fun contributions(f: GuestEnvFacts): List<Contribution> = listOf(
        step("guest-base-env", 0) { plan -> baseEnvironment(f, plan) },
        step("guest-gl-driver", 10) { plan -> glDriver(f, plan.childEnvironmentView()) },
        step("guest-audio-and-renderer", 20) { plan -> audioAndRenderer(f, plan.childEnvironmentView()) },
        step("guest-steam-startup", 30) { plan -> steamStartup(f, plan.childEnvironmentView()) },
        step("guest-vulkan-driver", 40) { plan -> vulkanDriver(f, plan) },
        step("guest-input-env", 50) { plan -> input(f, plan.childEnvironmentView()) },
        step("guest-vulkan-present", 60) { plan -> if ("native" != f.vulkanPresent) plan.childEnvironmentView()["MESA_VK_WSI_DEBUG"] = "sw" },
        step("lsfg-host-renderer", 70) { plan -> com.skynetemu.app.features.FrameGenerationFeatures.hostStep(com.skynetemu.app.features.LinuxFrameGenRuntime.PROOT, f.lsfg).apply(NoSettingsContext, plan) },
        step("guest-box64-env", 80) { plan -> f.box64?.let { box64(f, it, plan.childEnvironmentView()) } },
        step("guest-fex-env", 90) { plan -> f.fex?.let { fex(it, plan) } },
        step("guest-cross86-launcher", 91) { plan -> f.crossLauncher?.let { plan.childEnvironmentView()["SKY_LAUNCHER"] = it } },
        step("guest-extra-libraries", 100) { plan -> extraLibraries(f, plan.childEnvironmentView()) },
        step("guest-container-env", 110) { plan -> containerEnvironment(f)?.let { plan.childEnvironmentView().putAll(it) } },
        step("guest-venus", 120) { plan -> venus(f, plan) },
        step(PROBE_STEP, 125) { plan -> venusProbe(f, plan.childEnvironmentView()) },
        step("guest-debug-env", 130) { plan -> debugEnvironment(f, plan.childEnvironmentView()) },
        step(GPU_STEP, 140) { plan -> gpuMemory(f, plan) },
        step("guest-frame-pipeline", 150) { plan -> framePipeline(f, plan.childEnvironmentView()) },
    )

    /** Only the guest environment as a plan (the environment of the program is its child environment): what another container's Steam game gets. */
    @JvmStatic
    fun plan(f: GuestEnvFacts): LaunchPlan =
        LaunchPlanBuilder().runContributions(GuestContext, contributions(f)).build()

    /**
     * The guest environment as it stands before the step of order [beforeOrder] runs (what that step would read), for the edge to decide what to
     * stage; pure, nothing is applied.
     */
    @JvmStatic
    fun environmentBefore(f: GuestEnvFacts, beforeOrder: Int): Map<String, String> {
        val builder = LaunchPlanBuilder()
        builder.runContributions(GuestContext, contributions(f).filter { it.extension.order < beforeOrder })
        return builder.childEnvironmentSnapshot()
    }

    /** Whether the Venus probe is wanted: Venus is on and Box64's build is named (the edge stages the probe's files only then). */
    @JvmStatic
    fun venusProbeWanted(f: GuestEnvFacts): Boolean {
        val env = environmentBefore(f, 125)
        return "1" == env["BL_VENUS"] && env.containsKey("SKY_X86_BOX64_BUILD")
    }

    /** The GPU memory layer's loader variant, as `LinuxGpuMemory.readFacts` picks it, from what the environment holds when the layer is prepared. */
    @JvmStatic
    fun gpuVariant(f: GuestEnvFacts): String =
        GpuMemoryLayer.variant(false, f.gpuFexWithoutThunks, f.gpuElfMachine, "1" == environmentBefore(f, 140)["SKY_FEX_GL32"])

    // ---- the steps ------------------------------------------------------------------------------------------------------

    private fun baseEnvironment(f: GuestEnvFacts, plan: LaunchPlanBuilder) {
        val e = plan.childEnvironmentView()
        e["HOME"] = "/root"
        e["USER"] = "root"
        e["PATH"] = "/usr/local/bin:/usr/bin:/bin"
        e["TERM"] = "xterm-256color"
        e["LANG"] = "C.UTF-8"
        e["TZ"] = f.timeZone
        val display = DisplayServers.linuxIntegration()
        display.contribute(GuestDisplayEnv(GuestDisplayEnv.Part.ENDPOINT, GuestDisplayEnv.Target.CHILD, displayNumber = f.displayNumber), plan)
        e["XDG_RUNTIME_DIR"] = "/tmp"
        display.contribute(GuestDisplayEnv(GuestDisplayEnv.Part.TOOLKITS, GuestDisplayEnv.Target.CHILD), plan)
    }

    private fun glDriver(f: GuestEnvFacts, e: MutableMap<String, String>) {
        if (f.glDriverZink) {
            e["MESA_LOADER_DRIVER_OVERRIDE"] = "zink"
            e["GALLIUM_DRIVER"] = "zink"
        } else {
            e["LIBGL_ALWAYS_SOFTWARE"] = "1"
            e["GALLIUM_DRIVER"] = "llvmpipe"
        }
    }

    private fun audioAndRenderer(f: GuestEnvFacts, e: MutableMap<String, String>) {
        e["PULSE_SERVER"] = "unix:" + f.pulseSocket
        // Feral games key their "hardware notice seen" preferences by the renderer's name (skynet-launcher.sh).
        val renderer = f.gpuRenderer
        if (renderer != null && renderer.javaTrim().isNotEmpty() && !renderer.contains("\n")) e["SKY_GPU_RENDERER"] = renderer.javaTrim()
    }

    private fun steamStartup(f: GuestEnvFacts, e: MutableMap<String, String>) {
        // The Steam client's web helper draws on the GPU through this taskset stand-in unless the container turns that off.
        f.steamTaskset?.let { e["SKY_STEAM_TASKSET"] = it }
        if (!f.directProgram) {
            val installer = f.steamInstaller
            val logExport = f.steamLogExport
            val compat = f.steamCompatInstaller
            if (installer == null || logExport == null || compat == null) throw IllegalStateException("Cannot prepare Steam startup scripts")
            e["SKY_STEAM_INSTALLER"] = installer
            e["SKY_STEAM_LOG_EXPORT"] = logExport
            e["SKY_STEAM_COMPAT_INSTALLER"] = compat
        }
        e["SKY_STEAM_GPU"] = if (f.steamGpuOff) "0" else "1"
    }

    /** Turnip: an imported Linux driver, or the one the runtime ships. */
    private fun vulkanDriver(f: GuestEnvFacts, plan: LaunchPlanBuilder) {
        val e = plan.childEnvironmentView()
        val d = f.driver
        if (d.driverId.isNotEmpty() && d.installed) {
            val icd = d.icdFile!!
            e["VK_DRIVER_FILES"] = icd
            e["VK_ICD_FILENAMES"] = icd
        } else {
            if (d.driverId.isNotEmpty()) plan.log("FW", "LinuxSession", "Linux driver " + d.driverId + " is not installed; using the runtime's")
            if (d.runtimeFreedrenoIcd) e["VK_ICD_FILENAMES"] = "/usr/share/vulkan/icd.d/freedreno_icd.json"
        }
    }

    private fun input(f: GuestEnvFacts, e: MutableMap<String, String>) {
        e["SKY_INPUT_DIR"] = f.inputDir
        e["SKY_INPUT_PROTOCOL"] = if (f.inputProtocolV2) "2" else "1"
        e["SDL_JOYSTICK_DEVICE"] = SDL_JOYSTICK_DEVICE
        // Turnip's tiled rendering (GMEM) switched off: sysmem renders straight into memory.
        if (f.tuSysmem) {
            val tuDebug = e["TU_DEBUG"]
            e["TU_DEBUG"] = if (tuDebug == null || tuDebug.isEmpty()) "sysmem" else "$tuDebug,sysmem"
        }
        e["SDL_JOYSTICK_DISABLE_UDEV"] = "1"
        e["SDL_HIDAPI_JOYSTICK_DISABLE_UDEV"] = "1"
        e["SDL_JOYSTICK_ALLOW_BACKGROUND_EVENTS"] = "1"
        e["SDL_TOUCH_MOUSE_EVENTS"] = "0"
        e["SDL_MOUSE_TOUCH_EVENTS"] = "0"
    }

    private fun putGl32Script(script: String?, e: MutableMap<String, String>) {
        if (script != null) e["SKY_FEX_GL32_SCRIPT"] = script
    }

    private fun box64(f: GuestEnvFacts, b: Box64GuestFacts, e: MutableMap<String, String>) {
        val emulator = f.emulator!!
        b.elfCacheDir?.let { e["SKY_ELF_IMAGE_CACHE_DIR"] = it }
        e["BOX64_LD_LIBRARY_PATH"] = b.libraryPath
        e["BOX64_NOBANNER"] = "1"
        e["SKY_X86_EMULATOR"] = emulator.binary
        e["SKY_X86_BOX64_BUILD"] = emulator.id + if (b.overrideStamp) "+override" else ""
        b.fex32?.let { x ->
            e["SKY_X86_32_EMULATOR"] = x.binary
            e["FEX_ROOTFS"] = x.rootfsDir
            e["FEX_SILENTLOG"] = "1"
            applyPairs(x.presetPairs, e)
            if (x.thunks32 != null) {
                e["SKY_FEX_THUNKCONFIG32"] = x.thunks32
                if (x.gl32Enabled) {
                    e["SKY_FEX_GL32"] = "1"
                    e["SKY_FEX_GL_VENDOR"] = x.glVendor
                    putGl32Script(x.gl32Script, e)
                }
            }
        }
        b.launcher?.let { e["SKY_LAUNCHER"] = it }
        b.mimallocStub?.let { e["SKY_MIMALLOC_STUB"] = it }
        b.sigsysShim?.let { e["SKY_BOX64_HOST_SIGSYS"] = it }
        val preload = StringBuilder()
        for (shim in b.shims) {
            if (preload.isNotEmpty()) preload.append(':')
            preload.append(shim)
        }
        val folder = f.program
        if (folder != null && folder.hasMimalloc) {
            b.programMimallocStub?.let {
                if (preload.isNotEmpty()) preload.append(':')
                preload.append(it)
            }
        }
        if (preload.isNotEmpty()) e["BOX64_LD_PRELOAD"] = preload.toString()
        if (folder != null && folder.hasLibcef && !folder.parentHasIcudata) {
            val path = f.programGuestPath!!
            e["SKY_RESOURCE_DIR"] = path.substring(0, path.lastIndexOf('/'))
        }
        e["BOX64_DYNAREC"] = "1"
        e["BOX64_SHOWBT"] = "1"
        if (b.logEnabled) e["BOX64_LOG"] = "1"
        applyPairs(b.presetPairs, e)
    }

    private fun fex(x: FexGuestFacts, plan: LaunchPlanBuilder) {
        val e = plan.childEnvironmentView()
        if (x.problem != null) {
            plan.log("FW", "LinuxSession", x.problem)
            return
        }
        e["FEX_SILENTLOG"] = "1"
        applyPairs(x.presetPairs, e)
        x.rootfsDir?.let { e["FEX_ROOTFS"] = it }
        e["SKY_X86_EMULATOR"] = x.binary
        e["SKY_X86_32_EMULATOR"] = x.binary
        x.launcher?.let { e["SKY_LAUNCHER"] = it }
        if (x.thunks32 != null) {
            e["SKY_FEX_THUNKCONFIG32"] = x.thunks32
            if (x.gl32Enabled) {
                e["SKY_FEX_GL32"] = "1"
                e["SKY_FEX_GL_VENDOR"] = x.glVendor
                putGl32Script(x.gl32Script, e)
            }
        }
    }

    /** `KEY=value` strings: an entry with a name is put, one without is skipped (as the old preset loops did). */
    private fun applyPairs(pairs: List<String>, e: MutableMap<String, String>) {
        for (pair in pairs) {
            val index = pair.indexOf('=')
            if (index > 0) e[pair.substring(0, index)] = pair.substring(index + 1)
        }
    }

    /** Native libraries the emulated program's wrapped libraries need that the runtime does not ship. */
    private fun extraLibraries(f: GuestEnvFacts, e: MutableMap<String, String>) {
        val libs = ArrayList<String>()
        if (f.hostlibsFolder) libs.add("/root/hostlibs")
        f.xssFolder?.let { libs.add(it) }
        if (f.emulator != null && f.emulator.hasHostLibs) libs.add(File(f.emulator.dir, "lib/host").path)
        if (libs.isNotEmpty()) e["LD_LIBRARY_PATH"] = libs.joinToString(":")
    }

    /** The container's own variables ("A=1 B=2"); the untouched Wine default means none, as for older Linux containers. */
    @JvmStatic
    fun containerEnvironment(f: GuestEnvFacts): Map<String, String>? {
        val value = f.containerEnvVars
        val out = LinkedHashMap<String, String>()
        if (value == null || value.javaTrim().isEmpty() || value == f.defaultEnvVars) return out
        for (token in value.javaTrim().split(Regex("\\s+")).dropLastWhile { it.isEmpty() }) {
            val index = token.indexOf('=')
            if (index > 0) out[token.substring(0, index)] = token.substring(index + 1)
        }
        return out
    }

    /** After the saved driver and GL choice: a known non-Adreno GPU uses Venus without rewriting those extras. */
    private fun venus(f: GuestEnvFacts, plan: LaunchPlanBuilder) {
        val v = f.venus ?: return
        val e = plan.childEnvironmentView()
        e["VK_ICD_FILENAMES"] = File(v.dir, "virtio_icd.json").path
        e.remove("VK_DRIVER_FILES")
        e["VN_DEBUG"] = "vtest"
        e["VTEST_SOCKET_NAME"] = v.socket
        e["MESA_VK_WSI_DEBUG"] = "sw"
        e["DROIDDECK_MALI_COMPAT"] = "1"
        e["BL_VENUS"] = "1"
        e["GAMESCOPE_NO_YCBCR_SAMPLERS"] = "1"
        e["VK_LAYER_PATH"] = v.dir
        e["VK_ADD_IMPLICIT_LAYER_PATH"] = v.dir
        e["VK_INSTANCE_LAYERS"] = VENUS_LAYER
        e["MESA_LOADER_DRIVER_OVERRIDE"] = "zink"
        e["GALLIUM_DRIVER"] = "zink"
        e.remove("LIBGL_ALWAYS_SOFTWARE")
        plan.log("I", "Venus", "Guest Vulkan is Venus on " + v.socket)
    }

    private fun venusProbe(f: GuestEnvFacts, e: MutableMap<String, String>) {
        if ("1" != e["BL_VENUS"] || !e.containsKey("SKY_X86_BOX64_BUILD")) return
        val probe = f.venusProbe ?: return
        if (probe.runner != null && probe.binary != null) {
            e["SKY_VENUS_PROBE_RUNNER"] = probe.runner
            e["SKY_VENUS_PROBE_BINARY"] = probe.binary
        }
    }

    /** Debug builds only: `Winlator/linux-env.txt` adds variables to every Linux session. */
    private fun debugEnvironment(f: GuestEnvFacts, e: MutableMap<String, String>) {
        val lines = f.debugEnvLines ?: return
        for (raw in lines) {
            val line = raw.javaTrim()
            val index = line.indexOf('=')
            if (line.startsWith("#") || index <= 0) continue
            e[line.substring(0, index)] = line.substring(index + 1)
        }
    }

    /** The GPU memory budget layer: its variables as `LinuxGpuMemory.apply` edits them, and its manifests. */
    private fun gpuMemory(f: GuestEnvFacts, plan: LaunchPlanBuilder) {
        val gpu = f.gpu ?: return
        val e = plan.childEnvironmentView()
        val facts = gpu.copy(variant = GpuMemoryLayer.variant(false, f.gpuFexWithoutThunks, f.gpuElfMachine, "1" == e["SKY_FEX_GL32"]))
        GpuMemoryLayer.applyEnvironment(facts, e)
        for (effect in GpuMemoryLayer.effects(facts)) plan.addEffect(effect)
        plan.addHook("gpu-memory-log", "budget_mib=${facts.megabytes} loader=${facts.variant} active=${facts.activate} (reported budget)")
    }

    /** Called after all environment overrides. Does not change ICDs, present modes, or other layers. */
    private fun framePipeline(f: GuestEnvFacts, e: MutableMap<String, String>) {
        val p = f.framePipeline ?: return
        append(e, "VK_ADD_LAYER_PATH", p.layerDir)
        append(e, "VK_INSTANCE_LAYERS", "VK_LAYER_SKYNET_frame_probe")
        e["SKY_FRAME_PROBE_DIR"] = p.reportsDir
    }

    private fun append(e: MutableMap<String, String>, key: String, value: String) {
        val old = e[key]
        if (old == null || old.isEmpty()) e[key] = value
        else if (!old.split(":").dropLastWhile { it.isEmpty() }.contains(value)) e[key] = "$old:$value"
    }
}

/** The context the guest environment steps run in (they close over their facts and need nothing else). */
internal object GuestContext : com.skynetemu.core.api.LaunchContext {
    override val settings = NoSettingsContext.settings
}
