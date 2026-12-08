package com.skynetemu.app.launch.linux

import com.skynetemu.core.api.NoSettingsContext
import com.skynetemu.app.display.DisplayServers
import com.skynetemu.app.display.GuestDisplayEnv
import com.skynetemu.app.games.GameAdapters
import com.skynetemu.app.games.LiftedFacts
import com.skynetemu.app.games.LinuxGameAdapter
import com.skynetemu.core.api.Contribution
import com.skynetemu.core.api.Extension
import com.skynetemu.core.api.LaunchContext
import com.skynetemu.core.api.LaunchPhase
import com.skynetemu.core.api.LaunchPlan
import com.skynetemu.core.api.LaunchPlanBuilder
import com.skynetemu.core.api.LaunchStep
import com.skynetemu.core.api.PluginId
import com.skynetemu.core.api.games.GameAdapter
import com.skynetemu.core.api.games.GameRef
import java.io.File

/**
 * Everything the plan of a lifted (statically translated) program on Android's C library (L6) reads, as plain data, built once at the
 * edge (`com.winlator.cmod.linux.LinuxLiftedBionicDirect`). Entries of the guest environment and of the command are the text the old
 * builder got; the `/root` rewriting and the filters are the planner's.
 */
data class LiftedBionicInputs(
    /** The AArch64 program (built for Android's C library) on the host. */
    val program: String,
    val arguments: List<String>,
    val guestEnv: List<String>,
    val commandEnv: List<String>,
    val home: String,
    val launchParent: String,
    val native: NativeEnvironmentFacts,
    /** See [Box64BionicInputs.platformTls]. */
    val platformTls: String?,
    val gpuMemory: GpuMemoryLayerFacts,
    val lsfg: LsfgHostFacts,
    val debugEnvironment: String?,
    /** The staged gamepad shim for bionic, or null when it could not be staged. */
    val bionicShim: String?,
    val inputDir: String,
    /** `NativeInputTransport.isEnabled()` (protocol 2 instead of 1). */
    val nativeInputTransport: Boolean,
    val sessionShmDir: String,
    val externalStorage: String,
    /** BeamNG's `BinLinuxArm64` build only: the game's x86-64 `BinLinux` folder exists / holds the same executable. */
    val binLinuxFolderExists: Boolean,
    val binLinuxExecutableExists: Boolean,
    /** Whether the BeamNG UI extension (`skynetwebui`) is in the game's `lua/ge/extensions` now: the edge installed it, or null when not attempted. */
    val webUiExtensionInstalled: Boolean?,
)

/**
 * Plans a launch of a lifted program: an AArch64 executable that links the translated x86-64 program with a runtime built for Android's C
 * library, started straight from the app (inventory variant L6). Pure, like [Box64BionicPlanner]; the BeamNG special cases (the working
 * folder, the extra variables, the extra arguments, `SKY_EXE_PATH`) are steps of their own.
 */
object LiftedBionicPlanner {
    const val EXECUTION_MODE = "bionic"

    private fun step(id: String, phase: LaunchPhase, order: Int, step: LaunchStep) =
        Contribution(PluginId(id), Extension.LaunchContribution(phase, order, step, critical = true))

    private fun lifted(block: (LiftedBionicInputs, LaunchPlanBuilder) -> Unit) = LaunchStep { context, plan ->
        block((context as LiftedContext).inputs, plan)
    }

    /**
     * What the program's game adapter asks for when the program is a known game: its environment (step id `<adapter id>-environment`) and its
     * arguments (`<adapter id>-arguments`).
     */
    private fun gameSteps(i: LiftedBionicInputs): List<Contribution> {
        val context = LiftedContext(i)
        val adapter = GameAdapters.registry.find(context.game) ?: return emptyList()
        val steps = mutableListOf(step(adapter.id.value + "-environment", LaunchPhase.ENVIRONMENT, 30, GameEnvironmentStep(adapter)))
        if (adapter is LinuxGameAdapter)
            steps += step(adapter.id.value + "-arguments", LaunchPhase.COMMAND, 10, GameArgumentsStep(adapter))
        return steps
    }

    @JvmStatic
    fun contributions(i: LiftedBionicInputs): List<Contribution> = gameSteps(i) + listOf(
        step("lifted-mode", LaunchPhase.RESOLVE, 0, lifted { _, plan -> plan.setMode(EXECUTION_MODE) }),
        step("lifted-working-directory", LaunchPhase.RESOLVE, 10, lifted { inputs, plan -> LiftedWorkingDirectoryStep.plan(inputs, plan) }),

        step(NativeEnvironment.STEP_ID, LaunchPhase.ENVIRONMENT, 0, NativeEnvironmentStep(i.native)),
        step("platform-tls-library-path", LaunchPhase.ENVIRONMENT, 10, lifted { inputs, plan -> PlatformTlsLibraryPathStep.plan(inputs.platformTls, plan) }),
        step("lifted-session-env", LaunchPhase.ENVIRONMENT, 20, lifted { inputs, plan -> LiftedSessionEnvironmentStep.plan(inputs, plan) }),
        step("gpu-memory-layer", LaunchPhase.ENVIRONMENT, 40, GpuMemoryReconcileStep(i.gpuMemory)),
        step("debug-environment-file", LaunchPhase.ENVIRONMENT, 50, lifted { inputs, plan -> DebugEnvironmentStep.plan(inputs.debugEnvironment, plan) }),
        step("lsfg-host-renderer", LaunchPhase.ENVIRONMENT, 60, com.skynetemu.app.features.FrameGenerationFeatures.hostStep(com.skynetemu.app.features.LinuxFrameGenRuntime.LIFTED, i.lsfg)),
        step("gamepad-shim-env", LaunchPhase.ENVIRONMENT, 70, lifted { inputs, plan -> GamepadShimStep.plan(inputs, plan) }),
        step("lifted-paths-env", LaunchPhase.ENVIRONMENT, 80, lifted { inputs, plan -> LiftedPathsStep.plan(inputs, plan) }),

        step("lifted-command", LaunchPhase.COMMAND, 0, lifted { inputs, plan -> LiftedCommandStep.plan(inputs, plan) }),
        step("launch-dump", LaunchPhase.COMMAND, 20, lifted { inputs, plan ->
            LaunchDumpStep.plan(File(inputs.externalStorage, "Winlator/logs/linux-lifted-bionic-launch.txt").path, plan)
        }),
    )

    @JvmStatic
    @JvmOverloads
    fun plan(inputs: LiftedBionicInputs, extra: List<Contribution> = emptyList()): LaunchPlan =
        LaunchPlanBuilder().runContributions(LiftedContext(inputs), contributions(inputs) + extra).build()
}

/** The context the L6 steps run in: the one input object. */
class LiftedContext(val inputs: LiftedBionicInputs) : LaunchContext {
    override val settings = NoSettingsContext.settings
    override val game: GameRef = GameAdapters.linuxProgram(inputs.program)
}

/** Writes the variables a game adapter asks for, each unless the plan already has the name (the shortcut's and the session's values win). */
internal class GameEnvironmentStep(private val adapter: GameAdapter) : LaunchStep {
    override fun apply(context: LaunchContext, plan: LaunchPlanBuilder) {
        for ((name, value) in adapter.environment(context)) if (plan.env(name) == null) plan.overrideEnv(name, value)
    }
}

// ---- RESOLVE -----------------------------------------------------------------------------------------------------------

/**
 * Where the program starts: its own folder, or the folder its game adapter names (BeamNG's translated build starts in the game's `BinLinux` folder
 * when it exists); the shortcut's `SKY_LIFTED_CWD` wins, the shortcut command's over the session's (the last one in each).
 */
internal object LiftedWorkingDirectoryStep {
    fun plan(i: LiftedBionicInputs, plan: LaunchPlanBuilder) {
        val program = File(i.program)
        var directory = program.parentFile
        val adapter = GameAdapters.forLinuxProgram(i.program)
        val own = adapter?.liftedWorkingFolder(i.program, LiftedFacts(i.binLinuxFolderExists, i.binLinuxExecutableExists))
        if (own != null) directory = File(own)
        for (entry in i.guestEnv) {
            val (key, raw) = splitEntry(entry) ?: continue
            if (key == "SKY_LIFTED_CWD") directory = File(raw.replace("/root", i.home))
        }
        for (entry in i.commandEnv) {
            val (key, raw) = splitEntry(entry) ?: continue
            if (key == "SKY_LIFTED_CWD") directory = File(raw.replace("/root", i.home))
        }
        plan.setWorkingDirectory(directory.path)
    }
}

// ---- ENVIRONMENT ---------------------------------------------------------------------------------------------------------

/**
 * What the glibc session decided that reaches the program: the SKY_ settings (not the emulator's own), TZ, SDL_, TU_, MESA_, WRAPPER_ and
 * FEX_NOT variables; then the shortcut command's own variables (all of them), which override. `SKY_LIFTED_CWD` is the working folder, not a variable.
 */
internal object LiftedSessionEnvironmentStep {
    private fun passes(key: String): Boolean =
        key.startsWith("SKY_") && key != "SKY_ROOT" && key != "SKY_PATHMAP" && key != "SKY_LIBPATH" && key != "SKY_LOADER" && key != "SKY_SELF" &&
            !key.startsWith("SKY_FEX") && key != "SKY_X86_EMULATOR" && key != "SKY_X86_32_EMULATOR" ||
            key == "TZ" || key.startsWith("SDL_") || key.startsWith("TU_") || key.startsWith("MESA_") || key.startsWith("WRAPPER_") || key.startsWith("FEX_NOT")

    fun plan(i: LiftedBionicInputs, plan: LaunchPlanBuilder) {
        for (entry in i.guestEnv) {
            val (key, raw) = splitEntry(entry) ?: continue
            if (key == "SKY_LIFTED_CWD") continue
            if (passes(key)) plan.overrideEnv(key, raw.replace("/root", i.home))
        }
        for (entry in i.commandEnv) {
            val (key, raw) = splitEntry(entry) ?: continue
            if (key != "SKY_LIFTED_CWD") plan.overrideEnv(key, raw.replace("/root", i.home))
        }
    }
}

/**
 * Gamepads: the shim built for bionic goes first in LD_PRELOAD; it hands the app's controller files out as evdev devices, which SDL (without
 * udev) opens through SDL_JOYSTICK_DEVICE.
 */
internal object GamepadShimStep {
    fun plan(i: LiftedBionicInputs, plan: LaunchPlanBuilder) {
        val shim = i.bionicShim ?: return
        val preload = plan.env("LD_PRELOAD")
        plan.overrideEnv("LD_PRELOAD", if (preload == null || preload.isEmpty()) shim else "$shim:$preload")
        plan.overrideEnv("SKY_INPUT_DIR", i.inputDir)
        plan.overrideEnv("SKY_INPUT_PROTOCOL", if (i.nativeInputTransport) "2" else "1")
        plan.overrideEnv("SDL_JOYSTICK_DEVICE", "/dev/input/event0:/dev/input/event1:/dev/input/event2:/dev/input/event3")
        plan.overrideEnv("SDL_JOYSTICK_DISABLE_UDEV", "1")
        plan.overrideEnv("SDL_HIDAPI_JOYSTICK_DISABLE_UDEV", "1")
        plan.overrideEnv("SDL_JOYSTICK_ALLOW_BACKGROUND_EVENTS", "1")
    }
}

/**
 * The folders the runtime maps: shared memory, the X socket folder (libxcb connects to /tmp/.X11-unix) and the path the program answers for
 * /proc/self/exe (the program's game adapter may name another one: BeamNG finds its game folder from it and knows only `BinLinux`).
 */
internal object LiftedPathsStep {
    fun plan(i: LiftedBionicInputs, plan: LaunchPlanBuilder) {
        plan.overrideEnv("SKY_SHM_DIR", i.sessionShmDir)
        DisplayServers.linuxIntegration().contribute(
            GuestDisplayEnv(GuestDisplayEnv.Part.SOCKET_DIR, GuestDisplayEnv.Target.PROCESS, socketDirectory = File(i.native.imageFsRoot, "usr/tmp/.X11-unix").path), plan,
        )
        if (plan.env("SKY_EXE_PATH") == null) {
            val adapter = GameAdapters.forLinuxProgram(i.program)
            val own = adapter?.liftedExecutablePath(i.program, LiftedFacts(i.binLinuxFolderExists, i.binLinuxExecutableExists))
            plan.overrideEnv("SKY_EXE_PATH", own ?: i.program)
        }
    }
}

// ---- COMMAND ---------------------------------------------------------------------------------------------------------------

/** The command: the launch parent, the program and its arguments (no emulator process). */
internal object LiftedCommandStep {
    fun plan(i: LiftedBionicInputs, plan: LaunchPlanBuilder) {
        plan.addArgument(i.launchParent)
        plan.addArgument(i.program)
        for (argument in i.arguments) plan.addArgument(argument.replace("/root", i.home))
    }
}

/**
 * The arguments the program's game adapter adds to a lifted launch that the shortcut did not give (BeamNG: no Steam, no bindless graphics, and the
 * extension that serves its own UI to the app's WebView, which the edge installed and says whether it is there).
 */
internal class GameArgumentsStep(private val adapter: LinuxGameAdapter) : LaunchStep {
    override fun apply(context: LaunchContext, plan: LaunchPlanBuilder) {
        val inputs = (context as LiftedContext).inputs
        for (argument in adapter.liftedArguments(plan.argumentsSnapshot(), inputs.webUiExtensionInstalled)) plan.addArgument(argument)
    }
}
