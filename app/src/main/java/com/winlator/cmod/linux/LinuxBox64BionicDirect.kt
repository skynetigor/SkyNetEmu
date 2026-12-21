package com.winlator.cmod.linux

import android.content.Context
import android.os.Environment
import android.util.Log
import com.skynetemu.app.launch.PlanExecutor
import com.skynetemu.app.launch.linux.AlsaPulseFacts
import com.skynetemu.app.launch.linux.Box64BionicInputs
import com.skynetemu.app.launch.linux.Box64BionicPlanner
import com.skynetemu.app.launch.linux.CefLinksStep
import com.skynetemu.app.launch.linux.GpuMemoryLayerFacts
import com.skynetemu.app.features.Box64BionicFrameGenIntegration
import com.skynetemu.app.launch.linux.NoOpenGlLinksStep
import com.skynetemu.app.launch.linux.X86LibsFacts
import com.skynetemu.core.api.LaunchPlan
import com.winlator.cmod.container.Container
import com.winlator.cmod.core.AppUtils
import com.winlator.cmod.core.FileUtils
import com.winlator.cmod.xenvironment.ImageFs
import java.io.File
import java.io.IOException

/**
 * The edge of the direct Box64-on-Android-libc launch (inventory variant L4): reads the device and the container once into
 * [Box64BionicInputs], asks [Box64BionicPlanner] for the plan (pure), lets `PlanExecutor` perform its file effects, applies the
 * frame-generation arming the plan declares, and returns the [LinuxSession.Launch] the plan describes. Replaces
 * `LinuxBionicSession.build` for `LinuxSession` and for the Steam bridge (L7).
 *
 * IMPURE STEPS KEPT AT THE EDGE, in the old order, because the old builder tolerates their failure and what it does next depends on the
 * result, or because they learn a fact by touching the device: staging the app's binaries out of the APK (and the debug Box64 override's
 * copy), the base environment's installs, the wrapper ICD write, the platform TLS links, the ALSA Pulse configuration write, the GPU
 * layer libraries, and the session's shared-memory folder.
 */
object LinuxBox64BionicDirect {
    private const val TAG = "LinuxBionicSession"

    /** Returns null when this session cannot run the command (it then runs the usual way), as the old builder did. */
    @JvmStatic
    @JvmOverloads
    fun build(
        context: Context, imageFs: ImageFs, container: Container,
        guestCommand: Array<String>, guestEnv: List<String>, home: File,
        box64Asset: String? = null,
    ): LinuxSession.Launch? {
        val inputs = readInputs(context, imageFs, container, guestCommand, guestEnv, home, box64Asset) ?: return null
        val plan = Box64BionicPlanner.plan(inputs)
        applyEffects(plan, inputs.gpuMemory)
        // The arming the plan declares as a hook (conf.toml, the compositor's multiplier), by the applier of LsfgManager.
        Box64BionicFrameGenIntegration.apply(context, container, inputs.lsfg)
        Log.i(TAG, "Session on the Android Box64: " + inputs.hostProgram)
        return LinuxSession.Launch(
            plan.arguments.toTypedArray(), plan.environment.map { it.key + "=" + it.value }.toTypedArray(),
            plan.workingDirectory?.let { File(it) }, plan.mode!!,
        )
    }

    /**
     * Performs the plan's file effects in order; a GPU memory layer failure is reported as the old `prepare` reported it. Diagnostics, as the
     * old builders wrote them: the `LinuxGpuMemory ... (reported budget)` line when the budget layer was prepared, then a warning "Cannot link
     * <link>: <errno text>" for each link that could not be made (the old builder prepared the layer before it made those links, and
     * never reached them when the layer failed, so the warnings wait until every effect has succeeded).
     */
    @JvmStatic
    fun applyEffects(plan: LaunchPlan, gpu: GpuMemoryLayerFacts) {
        val warnings = ArrayList<String>()
        val reporter = PlanExecutor.FailureReporter { message -> warnings.add(message) }
        for (planned in plan.effects) {
            try {
                PlanExecutor.apply(planned.effect, reporter)
            } catch (e: IOException) {
                if (planned.writer.plugin.value == "gpu-memory-layer") throw IllegalStateException("Cannot prepare GPU memory budget", e)
                throw e
            }
        }
        LinuxGpuMemory.logPrepared(gpu)
        for (message in warnings) LinuxFail.w(TAG, message)
    }

    /** Reads the device and the container into the planner's inputs (the edge; public so tests can build inputs the same way). */
    @JvmStatic
    @JvmOverloads
    fun readInputs(
        context: Context, imageFs: ImageFs, container: Container,
        guestCommand: Array<String>, guestEnv: List<String>, home: File,
        box64Asset: String? = null,
    ): Box64BionicInputs? {
        var at = -1
        for (i in guestCommand.indices) if ("bannerlator-run" == guestCommand[i]) at = i
        if (at < 0 || at + 4 >= guestCommand.size) return null
        val program = guestCommand[at + 1]
        val nenv: Int
        val nwrap: Int
        try {
            nenv = guestCommand[at + 3].toInt()
            nwrap = guestCommand[at + 4].toInt()
        } catch (e: NumberFormatException) {
            return null
        }
        val first = at + 5
        if (first + nenv + nwrap > guestCommand.size) return null
        val hostProgram = LinuxSession.hostFile(context, container, program)
        if (hostProgram == null || LinuxSession.elfMachine(hostProgram) != 62) return null

        // A game may need another Box64 build than the shipped one (the Steam bridge names it): that build is a requirement of the game, so the
        // debug override below, which stands in for the default build, does not replace it.
        var box64 = LinuxSession.stageAsset(context, "linux-bionic", box64Asset ?: "box64-bionic") ?: return null
        // Debug builds only: Winlator/box64-bionic-override on shared storage (which cannot run programs, hence the copy) replaces the shipped Box64.
        val external = Environment.getExternalStorageDirectory()
        val override = File(external, "Winlator/box64-bionic-override")
        if (box64Asset == null && override.isFile && AppUtils.isDebugBuild(context)) {
            val copy = File(File(context.filesDir, "linux-bionic"), "box64-bionic-override")
            val stamp = File(copy.path + ".stamp")
            val id = override.length().toString() + ":" + override.lastModified()
            if (!copy.isFile || !stamp.isFile || id != FileUtils.readString(stamp)) {
                if (FileUtils.copy(override, copy)) {
                    FileUtils.chmod(copy, 493)
                    FileUtils.writeString(stamp, id)
                }
            }
            if (copy.isFile) box64 = copy
        }
        val parent = LinuxSession.stageAsset(context, "linux-bionic", "bionic-launch-parent")
        if (parent == null) {
            LinuxFail.w(TAG, "Android Box64 launch parent is unavailable")
            return null
        }
        val native = LinuxNativeEnvironment.readFacts(context, imageFs, container, home)
        // Frame generation: the layer is the Android build, armed on the host compositor (the plan declares it, the applier performs it).
        val lsfg = Box64BionicFrameGenIntegration.readFacts(context, container)
        val platformTls = LinuxBionicSession.platformTlsOrNull(context, TAG, true)
        // The layer's queue count (SKY_VK_GRAPHICS_QUEUES) comes from the session's or the command's own variables, as a game profile sets it.
        val requested = HashMap<String, String>()
        for (entry in guestEnv + commandWords(guestCommand, first, first + nenv)) {
            val separator = entry.indexOf('=')
            if (separator > 0) requested[entry.substring(0, separator)] = entry.substring(separator + 1)
        }
        val gpu = LinuxGpuMemory.readFacts(context, container, requested, true, true, 0)

        var x86 = LinuxRootfs.resolve(context, container)
        if (x86 == null) {
            val all = LinuxRootfs.list(context)
            if (all.isNotEmpty()) x86 = all[0]
        }
        var alsa: AlsaPulseFacts? = null
        var x86Libs: X86LibsFacts? = null
        val linuxBionic = File(context.filesDir, "linux-bionic")
        if (x86 != null) {
            val plugins = File(x86.dir, "usr/lib/x86_64-linux-gnu/alsa-lib")
            if (File(plugins, "libasound_module_pcm_pulse.so").isFile && File(plugins, "libasound_module_ctl_pulse.so").isFile) {
                val audioConfig = File(linuxBionic, "alsa-pulse.conf")
                if (FileUtils.writeString(audioConfig, "pcm.!default { type pulse }\nctl.!default { type pulse }\n"))
                    alsa = AlsaPulseFacts(audioConfig.path, plugins.path)
            }
        }
        val noGlLibrary = LinuxSession.stageAsset(context, "linux-bionic", "libskynogl_x64.so")
        val noGlFolder = File(linuxBionic, "nogl")
        val noGlExisting = HashSet<String>()
        for (name in NoOpenGlLinksStep.NAMES) if (File(noGlFolder, name).exists()) noGlExisting.add(name)
        if (x86 != null) {
            val libDir = File(x86.dir, "usr/lib/x86_64-linux-gnu")
            val files = libDir.listFiles()
            val existing = HashSet<String>()
            File(linuxBionic, "x86libs").list()?.let { existing.addAll(it) }
            x86Libs = X86LibsFacts(libDir.path, files?.map { it.name }, libDir.lastModified(), existing)
        }
        val shm = LinuxSession.sessionDirectory(context, "shm")
        val programDir = hostProgram.parentFile
        val gameDir = programDir?.parentFile
        val cefProgram = HashSet<String>()
        val cefGame = HashSet<String>()
        if (programDir != null && gameDir != null) {
            for (name in CefLinksStep.NAMES) {
                if (File(programDir, name).isFile) cefProgram.add(name)
                if (File(gameDir, name).exists()) cefGame.add(name)
            }
        }
        val debugFile = File(external, "Winlator/linux-bionic.env")
        val debugText = if (debugFile.isFile) FileUtils.readString(debugFile) else null

        return Box64BionicInputs(
            hostProgram = hostProgram.path,
            arguments = commandWords(guestCommand, first + nenv + nwrap, guestCommand.size),
            guestEnv = guestEnv,
            commandEnv = commandWords(guestCommand, first, first + nenv),
            home = home.path,
            filesDir = context.filesDir.path,
            box64 = box64.path,
            launchParent = parent.path,
            native = native,
            lsfg = lsfg,
            platformTls = platformTls,
            gpuMemory = gpu,
            alsa = alsa,
            x86Libs = x86Libs,
            noGlLibrary = noGlLibrary?.path,
            noGlExisting = noGlExisting,
            sessionShmDir = shm.path,
            cefProgramFiles = cefProgram,
            cefGameFolderExisting = cefGame,
            programHasLibcef = programDir != null && File(programDir, "libcef.so").isFile,
            debugEnvironment = debugText,
            externalStorage = external.path,
        )
    }
}

/**
 * The words [from] until [until] of a command, read one by one as the old builders read them (a count the command does not hold fails with the
 * same out-of-bounds exception, and a negative count gives no words).
 */
internal fun commandWords(command: Array<String>, from: Int, until: Int): List<String> {
    val out = ArrayList<String>()
    for (i in from until until) out.add(command[i])
    return out
}
