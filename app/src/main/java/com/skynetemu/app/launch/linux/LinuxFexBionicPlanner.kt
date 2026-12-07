package com.skynetemu.app.launch.linux

import com.skynetemu.core.api.Contribution
import com.skynetemu.core.api.Extension
import com.skynetemu.core.api.LaunchPhase
import com.skynetemu.core.api.LaunchPlan
import com.skynetemu.core.api.LaunchPlanBuilder
import com.skynetemu.core.api.PluginId

/**
 * Plans a direct launch of an x86-64 program through FEX running on Android's own C library: composes the steps, runs them in the
 * order of their phase, and returns the [LaunchPlan] (command, environments, working directory, file effects and hooks, each with
 * the step that wrote it). Pure: nothing is read from the device and nothing is written; see `PlanExecutor` for the effects and
 * `com.winlator.cmod.linux.LinuxFexBionicDirect` for the edge that reads the facts and applies the result.
 *
 * Step ids are the writers recorded in the plan's provenance. Orders inside ENVIRONMENT: 0 the host base, 10..60 the program's
 * environment (they read the host base, so they run before the host steps change it), 100..140 the FEX host process's changes.
 */
object LinuxFexBionicPlanner {
    /** The session kind the launcher reads to start a FEX server. */
    const val EXECUTION_MODE = "fex_bionic"

    private fun step(id: String, phase: LaunchPhase, order: Int, step: FexStep) =
        Contribution(PluginId(id), Extension.LaunchContribution(phase, order, step, critical = true))

    /** The steps of the plan, in declaration order (the run order is by phase and order, see [Contribution.ORDER]). */
    @JvmStatic
    fun contributions(): List<Contribution> = listOf(
        step("fex-mode", LaunchPhase.RESOLVE, 0, ExecutionModeStep()),
        step("fex-working-directory", LaunchPhase.RESOLVE, 10, WorkingDirectoryStep()),

        step("fex-directories", LaunchPhase.PREPARE_FILES, 0, FexDirectoriesStep()),
        step("fex-thunks-database", LaunchPhase.PREPARE_FILES, 10, FexThunksDatabaseStep()),
        step("fex-platform-tls", LaunchPhase.PREPARE_FILES, 20, PlatformTlsLinksStep()),
        step("guest-audio-config", LaunchPhase.PREPARE_FILES, 30, GuestAudioConfigFileStep()),

        step("host-base-env", LaunchPhase.ENVIRONMENT, 0, HostBaseEnvironmentStep()),
        step("guest-input-env", LaunchPhase.ENVIRONMENT, 10, GuestInputEnvironmentStep()),
        step("guest-home-env", LaunchPhase.ENVIRONMENT, 20, GuestHomeEnvironmentStep()),
        step("guest-shim-preload", LaunchPhase.ENVIRONMENT, 30, GuestShimPreloadStep()),
        step("guest-steam-ids", LaunchPhase.ENVIRONMENT, 40, GuestSteamIdsStep()),
        step("guest-display-paths", LaunchPhase.ENVIRONMENT, 50, GuestDisplayAndPathsStep()),
        step("guest-audio-env", LaunchPhase.ENVIRONMENT, 60, GuestAudioEnvironmentStep()),
        step("host-preload", LaunchPhase.ENVIRONMENT, 100, HostPreloadStep()),
        step("host-library-path", LaunchPhase.ENVIRONMENT, 110, HostLibraryPathStep()),
        step("host-forwarded-env", LaunchPhase.ENVIRONMENT, 120, HostForwardedEnvironmentStep()),
        step("host-dev-env", LaunchPhase.ENVIRONMENT, 130, HostDevEnvironmentStep()),
        step("fex-host-env", LaunchPhase.ENVIRONMENT, 140, FexHostEnvironmentStep()),

        step("gpu-memory-layer", LaunchPhase.PRELOAD_AND_LAYERS, 0, GpuMemoryLayerStep()),

        step("fex-config-file", LaunchPhase.COMMAND, 0, FexConfigFileStep()),
        step("fex-thunk-config-file", LaunchPhase.COMMAND, 10, FexThunkConfigFileStep()),
        step("cpu-affinity", LaunchPhase.COMMAND, 20, CpuAffinityCommandStep()),
        step("program-command", LaunchPhase.COMMAND, 30, ProgramCommandStep()),

        step("fex-server", LaunchPhase.SESSION_START, 0, FexServerHookStep()),
    )

    /**
     * Runs the steps (and [extra] ones, for tests that add a writer) over [inputs]. Throws what a step throws (an invalid
     * configuration is an `IOException` or `JSONException`, as the old builder threw it).
     */
    @JvmStatic
    @JvmOverloads
    fun plan(inputs: FexBionicInputs, extra: List<Contribution> = emptyList()): LaunchPlan =
        LaunchPlanBuilder().runContributions(FexLaunchContext(inputs), contributions() + extra).build()
}
