package com.winlator.cmod.linux

import android.content.Context
import android.os.Environment
import android.system.Os
import android.util.Log
import androidx.preference.PreferenceManager
import com.skynetemu.app.launch.PlanExecutor
import com.skynetemu.app.launch.linux.Box64GuestFacts
import com.skynetemu.app.launch.linux.EmulatorBuildFacts
import com.skynetemu.app.launch.linux.Fex32Facts
import com.skynetemu.app.launch.linux.FexGuestFacts
import com.skynetemu.app.launch.linux.FramePipelineFacts
import com.skynetemu.app.launch.linux.GuestDriverFacts
import com.skynetemu.app.launch.linux.GuestEnvFacts
import com.skynetemu.app.launch.linux.GuestEnvironment
import com.skynetemu.app.features.ProotFrameGenIntegration
import com.skynetemu.app.launch.linux.ProgramFolderFacts
import com.skynetemu.app.launch.linux.VenusFacts
import com.skynetemu.app.launch.linux.VenusProbeFacts
import com.skynetemu.core.api.LaunchPlan
import com.winlator.cmod.box64.Box64Preset
import com.winlator.cmod.box64.Box64PresetManager
import com.winlator.cmod.container.Container
import com.winlator.cmod.core.AppUtils
import com.winlator.cmod.core.FileUtils
import com.winlator.cmod.core.GPUInformation
import com.winlator.cmod.core.GpuDriverType
import com.winlator.cmod.fexcore.FEXCorePresetManager
import com.winlator.cmod.inputcontrols.NativeInputTransport
import com.winlator.cmod.xconnector.UnixSocketConfig
import java.io.File
import java.io.IOException
import java.util.TimeZone

/**
 * The edge of the guest environment of the glibc Linux sessions (what `LinuxSession.guestEnv` was): reads the device, the container and the
 * emulator packages into [GuestEnvFacts] and runs the impure helpers that the old function ran, in its order (staging files out of the APK,
 * the FEX configuration files, the debug Box64 copy, the ELF cache folder, the Venus manifests, the frame probe manifest), then asks
 * [GuestEnvironment] for the plan. The planned file effects and the arming of frame generation are applied by [LinuxPlanEdge].
 */
object LinuxGuestEnvironment {
    private const val TAG = "LinuxSession"

    /** The guest environment of a session, as `KEY=value` entries, with its effects applied (what another container's Steam game gets). */
    @JvmStatic
    fun build(
        context: Context, rt: File, imageFsRoot: File, container: Container, program: File?, programGuestPath: String?, directProgram: Boolean,
    ): List<String> {
        val facts = readFacts(context, rt, imageFsRoot, container, program, programGuestPath, directProgram)
        val plan = GuestEnvironment.plan(facts)
        LinuxPlanEdge.apply(context, container, plan, facts.lsfg)
        return LinuxPlanEdge.guestEnvironment(plan)
    }

    @JvmStatic
    fun readFacts(
        context: Context, rt: File, imageFsRoot: File, container: Container, program: File?, programGuestPath: String?, directProgram: Boolean,
    ): GuestEnvFacts {
        val programFolder = program?.parentFile
        val renderer: String? = try {
            GPUInformation.getRenderer(null, context)
        } catch (ignored: Throwable) {
            null
        }
        // The Steam client's web helper draws on the GPU through this taskset stand-in unless the container turns that off.
        val taskset = LinuxSession.stageAsset(context, "linux-shim", "steam-taskset.sh")
        var installer: File? = null
        var logExport: File? = null
        var compat: File? = null
        if (!directProgram) {
            installer = LinuxSession.stageAsset(context, "linux-shim", "steam-install.sh")
            logExport = LinuxSession.stageAsset(context, "linux-shim", "steam-log-export.sh")
            compat = LinuxSession.stageAsset(context, "linux-shim", "steam-compat-install.sh")
        }
        val driverId = LinuxDriverManager.resolve(context, container.getExtra(LinuxDriverManager.EXTRA_DRIVER))
        val driverInstalled = driverId.isNotEmpty() && LinuxDriverManager.isInstalled(context, driverId)
        val driver = GuestDriverFacts(
            driverId, driverInstalled, if (driverInstalled) LinuxDriverManager.icdFile(context, driverId).path else null,
            File(rt, "usr/share/vulkan/icd.d/freedreno_icd.json").exists(),
        )
        val inputDir = LinuxSession.inputDir(context)
        val vulkanPresent = GpuDriverType.linuxVulkanPresent(context, container.getExtra(LinuxSession.EXTRA_VULKAN_PRESENT))

        // Frame generation (Lossless Scaling through lsfg-vk): the host compositor arms it, the plan only declares it.
        val lsfg = ProotFrameGenIntegration.readFacts(context, container)

        val emulator = LinuxEmulator.resolve(context, container)
        var box64: Box64GuestFacts? = null
        var fex: FexGuestFacts? = null
        if (emulator != null && emulator.emulator == LinuxEmulator.BOX64) box64 = readBox64(context, container, emulator, programFolder)
        else if (emulator != null && emulator.emulator == LinuxEmulator.FEX) fex = readFex(context, container, emulator)

        // Native libraries the emulated program's wrapped libraries need that the runtime does not ship.
        val containerLibs = File(container.linuxHomeDir, "hostlibs")
        // libXss (X screensaver): Box64 wraps it, the runtime does not ship it, and a game with an embedded Chromium (CEF) needs it to start.
        val xss = if (emulator != null && (emulator.emulator == LinuxEmulator.FEX || emulator.emulator == LinuxEmulator.CROSS86)) null else LinuxSession.stageAsset(context, "linux-shim", "libXss.so.1")

        val venus = if (LinuxVenus.selected(context)) {
            LinuxVenus.stage(context)
            val dir = File(context.filesDir, "venus")
            VenusFacts(dir.path, File(dir, "vtest.sock").path)
        } else null

        val debugLines = debugEnvironmentLines(context)
        val bionicEnabled = LinuxBionicSession.enabled(container)
        val elfMachine = if (program == null) 0 else LinuxSession.elfMachine(program)
        val fexWithoutThunks = emulator != null && LinuxEmulator.FEX == emulator.emulator && !LinuxFex.thunksEnabled(container, emulator)

        var facts = GuestEnvFacts(
            directProgram = directProgram,
            timeZone = TimeZone.getDefault().id,
            displayNumber = LinuxSession.displayNumber(),
            glDriverZink = "zink" == container.getExtra(LinuxSession.EXTRA_GL_DRIVER),
            pulseSocket = File(imageFsRoot, UnixSocketConfig.PULSE_SERVER_PATH).path,
            gpuRenderer = renderer,
            steamTaskset = taskset?.path,
            steamInstaller = installer?.path,
            steamLogExport = logExport?.path,
            steamCompatInstaller = compat?.path,
            steamGpuOff = "0" == container.getExtra(LinuxSession.EXTRA_STEAM_GPU),
            driver = driver,
            inputDir = inputDir.path,
            inputProtocolV2 = NativeInputTransport.isEnabled(),
            tuSysmem = "1" == container.getExtra(LinuxEmulatorSetup.EXTRA_TU_SYSMEM),
            vulkanPresent = vulkanPresent,
            lsfg = lsfg,
            emulator = emulator?.let {
                EmulatorBuildFacts(it.emulator, it.id, it.dir.path, LinuxEmulator.binary(it).path, File(it.dir, "lib/host").isDirectory)
            },
            program = programFolder?.let {
                ProgramFolderFacts(
                    File(it, "libmimalloc.so.3").isFile, File(it, "libcef.so").isFile,
                    it.parentFile?.let { parent -> File(parent, "icudtl.dat").exists() } ?: false,
                )
            },
            programGuestPath = programGuestPath,
            box64 = box64,
            fex = fex,
            hostlibsFolder = containerLibs.isDirectory,
            xssFolder = xss?.parent,
            containerEnvVars = container.envVars,
            defaultEnvVars = Container.DEFAULT_ENV_VARS,
            venus = venus,
            venusProbe = null,
            debugEnvLines = debugLines,
            gpu = null,
            gpuFexWithoutThunks = fexWithoutThunks,
            gpuElfMachine = elfMachine,
            framePipeline = null,
            crossLauncher = if (emulator != null && emulator.emulator == LinuxEmulator.CROSS86 && !directProgram)
                LinuxSession.stageAsset(context, "linux-shim", "skynet-launcher.sh")?.path else null,
        )

        // The Venus probe's files are staged only when the environment says Venus is on and Box64's build is named.
        if (GuestEnvironment.venusProbeWanted(facts)) {
            val runner = LinuxSession.stageAsset(context, "venus-probe", "venus-probe.sh")
            val probe = LinuxSession.stageAsset(context, "venus-probe", "venus-probe-x86_64")
            facts = facts.copy(venusProbe = VenusProbeFacts(runner?.path, probe?.path))
        }
        // Bionic reconstructs the environment with its own loader ABI (the Android-libc builders): the layer is prepared for the glibc loader here.
        val gpuEnv = GuestEnvironment.environmentBefore(facts, 140)
        val gpu = LinuxGpuMemory.readFacts(context, container, gpuEnv, false, directProgram && !bionicEnabled, elfMachine)
        facts = facts.copy(gpu = gpu)
        if (emulator != null && LinuxEmulator.BOX64 == emulator.emulator && !bionicEnabled) {
            val generatesFrames = ProotFrameGenIntegration.generatesFrames(context, container)
            val scratch = LinkedHashMap<String, String>()
            FramePipelineDiagnostics.prepare(context, scratch, generatesFrames)
            val layerDir = scratch["VK_ADD_LAYER_PATH"]
            val reports = scratch["SKY_FRAME_PROBE_DIR"]
            if (layerDir != null && reports != null) facts = facts.copy(framePipeline = FramePipelineFacts(layerDir, reports))
        }
        return facts
    }

    private fun readBox64(context: Context, container: Container, emulator: LinuxEmulator.Installed, programFolder: File?): Box64GuestFacts {
        LinuxSession.installDebugBox64(context, emulator)
        // Patched Box64 can share read-only ELF segments that its normal loader would copy into every process. Keep backing private to the
        // app; failure leaves Box64's loader intact.
        val elfCache = File(context.cacheDir, "elf-images-v1")
        var elfCacheDir: String? = null
        try {
            if (!java.nio.file.Files.isSymbolicLink(elfCache.toPath()) && (elfCache.isDirectory || elfCache.mkdirs())) {
                Os.chmod(elfCache.path, 448)
                elfCacheDir = elfCache.path
            }
        } catch (e: Exception) {
            Log.w(TAG, "Shared ELF backing unavailable", e)
        }
        val binary = LinuxEmulator.binary(emulator)
        val overrideStamp = File(binary.parentFile, ".override-stamp").isFile
        // Box64 runs 64-bit programs only. A 32-bit one goes to FEX when one is installed with a root filesystem that has the 32-bit libraries.
        val fexBuilds = LinuxEmulator.list(context, LinuxEmulator.FEX)
        val rootfsList = LinuxRootfs.list(context)
        var fex32: Fex32Facts? = null
        if (fexBuilds.isNotEmpty() && rootfsList.isNotEmpty()) {
            FexComponents.ensureThunks32(context, fexBuilds[0])
            val pairs = FEXCorePresetManager.getEnvVars(context, LinuxFex.presetId(container)).toStringArray().toList()
            val thunks32 = LinuxFex.prepareFor32Bit(context, container, fexBuilds[0], rootfsList[0])
            val gl32 = thunks32 != null && LinuxFex.gl32Enabled(container, fexBuilds[0])
            val script = if (gl32) LinuxSession.stageAsset(context, "linux-shim", "skynet-gl32.sh") else null
            fex32 = Fex32Facts(
                LinuxEmulator.binary(fexBuilds[0]).path, rootfsList[0].dir.path, pairs, thunks32, gl32,
                if (gl32) LinuxFex.glVendor(container) else "", script?.path,
            )
        }
        // Steam starts a game through Valve's FEX tool, which needs what proot cannot give; this stands in for it.
        val launcher = LinuxSession.stageAsset(context, "linux-shim", "skynet-launcher.sh")
        val mimallocStub = LinuxSession.stageAsset(context, "linux-shim", "libmimalloc.so.3")
        val shims = ArrayList<String>()
        for (name in arrayOf("libskyshim_x64.so", "libcefnosb_x64.so")) {
            val shim = LinuxSession.stageAsset(context, "linux-shim", name) ?: continue
            shims.add(shim.path)
        }
        var programStub: String? = null
        if (programFolder != null && File(programFolder, "libmimalloc.so.3").isFile) programStub = LinuxSession.stageAsset(context, "linux-shim", "libmimalloc.so.3")?.path
        val logEnabled = PreferenceManager.getDefaultSharedPreferences(context).getBoolean("enable_box64_logs", AppUtils.isDebugBuild(context))
        var preset = container.getExtra(LinuxEmulator.EXTRA_PRESET)
        if (preset.isEmpty()) preset = Box64Preset.COMPATIBILITY
        val presetPairs = Box64PresetManager.getEnvVars("box64", context, preset).toStringArray().toList()
        return Box64GuestFacts(
            File(emulator.dir, "lib/box64-x86_64-linux-gnu").path, overrideStamp, elfCacheDir, fex32, launcher?.path, mimallocStub?.path,
            shims, programStub, logEnabled, presetPairs,
            LinuxSession.stageAsset(context, "linux-shim", "libskysigsys.so")?.path,
        )
    }

    private fun readFex(context: Context, container: Container, emulator: LinuxEmulator.Installed): FexGuestFacts {
        // FEX runs the program in an x86-64 root filesystem of its own, so nothing of Box64's applies.
        FexComponents.ensureThunks32(context, emulator)
        val scratch = LinkedHashMap<String, String>()
        val problem = LinuxFex.prepare(context, container, emulator, scratch)
        if (problem != null) return FexGuestFacts(problem, emptyList(), null, "", null, null, false, "", null)
        val pairs = FEXCorePresetManager.getEnvVars(context, LinuxFex.presetId(container)).toStringArray().toList()
        val binary = LinuxEmulator.binary(emulator).path
        // The launcher looks in the root filesystem for the libraries a 32-bit game's runtime would add (see skynet-launcher.sh).
        val rootfs = LinuxRootfs.resolve(context, container)
        val launcher = LinuxSession.stageAsset(context, "linux-shim", "skynet-launcher.sh")
        val thunks32 = LinuxFex.writeThunkConfig32(container, emulator)
        val gl32 = thunks32 != null && LinuxFex.gl32Enabled(container, emulator)
        val script = if (gl32) LinuxSession.stageAsset(context, "linux-shim", "skynet-gl32.sh") else null
        return FexGuestFacts(
            null, pairs, rootfs?.dir?.path, binary, launcher?.path, thunks32, gl32, if (gl32) LinuxFex.glVendor(container) else "", script?.path,
        )
    }

    /** Debug builds only: the lines of `Winlator/linux-env.txt`, null when there is no such file. */
    private fun debugEnvironmentLines(context: Context): List<String>? {
        if (!AppUtils.isDebugBuild(context)) return null
        val file = File(Environment.getExternalStorageDirectory(), "Winlator/linux-env.txt")
        if (!file.isFile) return null
        return FileUtils.readLines(file)
    }
}

/**
 * Carries out what a Linux session plan asks of the device: the file effects (through [PlanExecutor], with the failure texts the old code
 * gave), the log lines the plan's steps want written, and the arming of frame generation on the host compositor.
 */
object LinuxPlanEdge {
    private const val TAG = "LinuxSession"

    /** The guest environment of a plan as `KEY=value` entries, in order. */
    @JvmStatic
    fun guestEnvironment(plan: LaunchPlan): List<String> = plan.childEnvironment.map { it.key + "=" + it.value }

    @JvmStatic
    @Throws(IOException::class)
    fun apply(context: Context, container: Container, plan: LaunchPlan, lsfg: com.skynetemu.app.launch.linux.LsfgHostFacts) {
        val warnings = ArrayList<String>()
        val reporter = PlanExecutor.FailureReporter { message -> warnings.add(message) }
        for (planned in plan.effects) {
            try {
                PlanExecutor.apply(planned.effect, reporter)
            } catch (e: IOException) {
                when (planned.writer.plugin.value) {
                    com.skynetemu.app.launch.linux.ProotSessionPlanner.SESSION_CLEAR_STEP -> throw IllegalStateException("Cannot clear Linux session temporary files")
                    GuestEnvironment.GPU_STEP -> throw IllegalStateException("Cannot prepare GPU memory budget", e)
                    else -> throw e
                }
            }
        }
        // The arming of frame generation the plan declares as a hook (conf.toml, the compositor's multiplier), by the applier of LsfgManager.
        ProotFrameGenIntegration.apply(context, container, lsfg)
        for (hook in plan.hooks) {
            if (hook.name == "gpu-memory-log") Log.i("LinuxGpuMemory", hook.detail)
        }
        for (message in warnings) LinuxFail.w(TAG, message)
        logs(plan)
    }

    /** Writes the log lines the plan's steps asked for ("log" hooks: level, tag and message). */
    @JvmStatic
    fun logs(plan: LaunchPlan) {
        for (hook in plan.hooks) {
            if (hook.name != "log") continue
            val level = hook.detail.substringBefore(':')
            val rest = hook.detail.substringAfter(':')
            val tag = rest.substringBefore(':')
            val message = rest.substringAfter(':')
            when (level) {
                "FW" -> LinuxFail.w(tag, message)
                "W" -> Log.w(tag, message)
                else -> Log.i(tag, message)
            }
        }
    }
}
