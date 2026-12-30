package com.skynetemu.app.launch.linux

import com.skynetemu.core.api.CpuAffinity
import com.skynetemu.core.api.NoSettingsContext
import com.skynetemu.core.api.Contribution
import com.skynetemu.core.api.LaunchContext
import com.skynetemu.core.api.LaunchPhase
import com.skynetemu.core.api.LaunchPlan
import com.skynetemu.core.api.LaunchPlanBuilder
import com.skynetemu.core.api.PluginId
import com.skynetemu.core.api.Extension
import com.skynetemu.core.api.LaunchStep
import java.io.File
import java.io.IOException

/** The launch a variant's own builder returned, with what the bridge adds to it, as plain data. */
data class SteamBridgeLaunchFacts(
    val variant: SteamBridgeVariant,
    val game: SteamBridgeGame,
    val gameRoot: String,
    /** The command of the variant's launch. */
    val arguments: List<String>,
    /** The host process's environment of the variant's launch, as `KEY=value` entries in order. */
    val hostEnvironment: List<String>,
    /** The working directory of the variant's launch, or null. */
    val stageWorkingDirectory: String?,
    val stageMode: String,
    val cpuList: String?,
)

class SteamBridgeFinishContext(val facts: SteamBridgeLaunchFacts) : LaunchContext {
    override val settings = NoSettingsContext.settings
}

/**
 * Plans what the bridge adds to the launch of the variant it chose (stage 3): the mode, the game's working directory, the CPU affinity
 * (Box64; FEX and Cross86 pin their CPUs themselves), the host environment carried over, and
 * the hook that tells the bridge's supervisor to start the Android FEX server (bionic FEX).
 */
object SteamBridgeFinishPlanner {
    const val FEX_SERVER_HOOK = "fex-server"

    private fun step(id: String, phase: LaunchPhase, order: Int, step: (SteamBridgeLaunchFacts, LaunchPlanBuilder) -> Unit) =
        Contribution(
            PluginId(id),
            Extension.LaunchContribution(phase, order, LaunchStep { context, plan -> step((context as SteamBridgeFinishContext).facts, plan) }, critical = true),
        )

    @JvmStatic
    fun contributions(): List<Contribution> = listOf(
        step("bridge-finish-mode", LaunchPhase.RESOLVE, 0) { f, plan ->
            plan.setMode(f.stageMode)
        },
        step("bridge-finish-working-directory", LaunchPhase.RESOLVE, 10) { f, plan ->
            val directory = if (f.game.workingDir != null) File(f.gameRoot, f.game.workingDir).path else f.stageWorkingDirectory
            directory?.let { plan.setWorkingDirectory(it) }
        },
        step("bridge-finish-environment", LaunchPhase.ENVIRONMENT, 0) { f, plan ->
            for (entry in f.hostEnvironment) {
                val separator = entry.indexOf('=')
                plan.setEnv(entry.substring(0, separator), entry.substring(separator + 1))
            }
        },
        step("bridge-finish-cpu-affinity", LaunchPhase.COMMAND, 0) { f, plan ->
            if (f.variant == SteamBridgeVariant.FEX_BIONIC || f.variant == SteamBridgeVariant.CROSS86_BIONIC) return@step   // these pin their CPUs themselves
            val cores = f.cpuList
            if (cores == null || cores.isEmpty()) return@step
            val mask = CpuAffinity.mask(cores)
            if (mask == 0) throw IOException("Bionic CPU affinity selects no cores")
            plan.addArgument("/system/bin/taskset")
            plan.addArgument(Integer.toHexString(mask))
        },
        step("bridge-finish-arguments", LaunchPhase.COMMAND, 10) { f, plan ->
            for (word in f.arguments) plan.addArgument(word)
        },
        step("bridge-fex-server", LaunchPhase.SESSION_START, 0) { f, plan ->
            if (f.variant == SteamBridgeVariant.FEX_BIONIC) plan.addHook(FEX_SERVER_HOOK, "the Android FEXServer is started by the bridge's supervisor before the game, and stopped after it")
        },
    )

    @JvmStatic
    fun plan(facts: SteamBridgeLaunchFacts): LaunchPlan =
        LaunchPlanBuilder().runContributions(SteamBridgeFinishContext(facts), contributions()).build()
}
