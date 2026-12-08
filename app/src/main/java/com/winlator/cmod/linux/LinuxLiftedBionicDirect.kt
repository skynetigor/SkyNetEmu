package com.winlator.cmod.linux

import android.content.Context
import android.os.Environment
import android.util.Log
import com.skynetemu.app.games.GameAdapters
import com.skynetemu.app.games.LiftedFacts
import com.skynetemu.app.launch.linux.LiftedBionicInputs
import com.skynetemu.app.launch.linux.LiftedBionicPlanner
import com.skynetemu.app.launch.linux.LsfgHostRenderer
import com.winlator.cmod.container.Container
import com.winlator.cmod.core.FileUtils
import com.winlator.cmod.inputcontrols.NativeInputTransport
import com.winlator.cmod.lsfg.LsfgManager
import com.winlator.cmod.xenvironment.ImageFs
import java.io.File
import java.io.IOException

/**
 * The edge of the lifted-program launch on Android's C library (inventory variant L6): reads the device and the container once into
 * [LiftedBionicInputs], asks [LiftedBionicPlanner] for the plan (pure), lets `PlanExecutor` perform its file effects, applies the
 * frame-generation arming the plan declares, and returns the [LinuxSession.Launch] the plan describes. Replaces
 * `LinuxLiftedBionicSession.build` for `LinuxSession`.
 *
 * KEPT AT THE EDGE (impure, named): the process-wide `active` flag of [LinuxLiftedBionicSession] (the old builder clears it first thing, even
 * when it then returns null, and sets it only after a launch was built), the staging of the app's binaries, the base environment's installs,
 * the wrapper ICD write, the platform TLS links, the GPU layer libraries, the session's shared-memory folder, and the installation of the
 * BeamNG UI extension (the old builder adds the `-lua` arguments only when the install worked, so the result is a fact).
 */
object LinuxLiftedBionicDirect {
    private const val TAG = "LinuxLiftedBionic"

    /** Returns null when this session cannot run the command (it then runs the usual way), as the old builder did. */
    @JvmStatic
    fun build(
        context: Context, imageFs: ImageFs, container: Container,
        guestCommand: Array<String>, guestEnv: List<String>, home: File,
    ): LinuxSession.Launch? {
        LinuxLiftedBionicSession.markActive(false)
        val inputs = readInputs(context, imageFs, container, guestCommand, guestEnv, home) ?: return null
        val plan = LiftedBionicPlanner.plan(inputs)
        LinuxBox64BionicDirect.applyEffects(plan, inputs.gpuMemory)
        LsfgManager.applyHostRenderer(context, container, LsfgHostRenderer.plan(inputs.lsfg))
        Log.i(TAG, "Session on Android's C library: " + inputs.program + " in " + plan.workingDirectory)
        LinuxLiftedBionicSession.markActive(true)
        return LinuxSession.Launch(
            plan.arguments.toTypedArray(), plan.environment.map { it.key + "=" + it.value }.toTypedArray(),
            plan.workingDirectory?.let { File(it) }, plan.mode!!,
        )
    }

    /** Reads the device and the container into the planner's inputs (the edge; public so tests can build inputs the same way). */
    @JvmStatic
    fun readInputs(
        context: Context, imageFs: ImageFs, container: Container,
        guestCommand: Array<String>, guestEnv: List<String>, home: File,
    ): LiftedBionicInputs? {
        var at = -1
        for (i in guestCommand.indices) if ("bannerlator-run" == guestCommand[i]) at = i
        if (at < 0 || at + 4 >= guestCommand.size) return null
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
        val program = LinuxSession.hostFile(context, container, guestCommand[at + 1])
        if (program == null || !program.isFile) {
            Log.w(TAG, "The translated program is missing: " + guestCommand[at + 1])
            return null
        }
        if (!LinuxLiftedBionicSession.isBionicProgram(program)) {   // a glibc AArch64 program needs the runtime's loader: the usual session
            Log.d(TAG, "Not an AArch64 program built for Android's C library: $program")
            return null
        }
        val parent = LinuxSession.stageAsset(context, "linux-bionic", "bionic-launch-parent")
        if (parent == null) {
            Log.w(TAG, "The launch parent is unavailable")
            return null
        }
        val native = LinuxNativeEnvironment.readFacts(context, imageFs, container, home)
        val platformTls = LinuxBionicSession.platformTlsOrNull(context, TAG, false)
        val adapter = GameAdapters.forLinuxProgram(program.path)
        val arguments = commandWords(guestCommand, first + nenv + nwrap, guestCommand.size)
        val gpu = LinuxGpuMemory.readFacts(context, container, HashMap(), true, true, 0)
        val external = Environment.getExternalStorageDirectory()
        val debugFile = File(external, "Winlator/linux-bionic.env")
        val debugText = if (debugFile.isFile) FileUtils.readString(debugFile) else null
        // Frame generation: the Android layer, armed on the host compositor (the plan declares it, the applier performs it).
        LsfgManager.useHostRenderer(true)
        val lsfg = LsfgManager.hostRendererFacts(context, container)
        val shim = LinuxSession.stageAsset(context, "linux-bionic", "libskyshim_bionic.so")
        val shm = LinuxSession.sessionDirectory(context, "shm")
        val facts = adapter?.liftedFacts(program) ?: LiftedFacts.NONE
        val webUi = adapter?.prepareLifted(context, program, arguments)
        return LiftedBionicInputs(
            program = program.path,
            arguments = arguments,
            guestEnv = guestEnv,
            commandEnv = commandWords(guestCommand, first, first + nenv),
            home = home.path,
            launchParent = parent.path,
            native = native,
            platformTls = platformTls,
            gpuMemory = gpu,
            lsfg = lsfg,
            debugEnvironment = debugText,
            bionicShim = shim?.path,
            inputDir = LinuxSession.inputDir(context).path,
            nativeInputTransport = NativeInputTransport.isEnabled(),
            sessionShmDir = shm.path,
            externalStorage = external.path,
            binLinuxFolderExists = facts.twinFolderExists,
            binLinuxExecutableExists = facts.twinExecutableExists,
            webUiExtensionInstalled = webUi,
        )
    }
}
