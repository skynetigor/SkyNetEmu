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
    /** The folder of the game's executable (the working directory without proot when the game names none). */
    val executableFolder: String?,
    val cpuList: String?,
    /** The staged `libskyaccept.so` (without proot only). */
    val acceptLibrary: String?,
)

class SteamBridgeFinishContext(val facts: SteamBridgeLaunchFacts) : LaunchContext {
    override val settings = NoSettingsContext.settings
}

/**
 * Plans what the bridge adds to the launch of the variant it chose (stage 3): the mode, the game's working directory, the CPU affinity
 * and the accept shim (Box64 on bionic and FEX without proot; bionic FEX pins its CPUs itself), the host environment carried over, and
 * the hook that tells the bridge's supervisor to start the Android FEX server (bionic FEX).
 */
object SteamBridgeFinishPlanner {
    /** The mode of a launch without proot made by the bridge (the launcher reads it; the variant's own mode is `direct`). */
    const val DIRECT_MODE = "direct_fex"
    const val FEX_SERVER_HOOK = "fex-server"

    private fun step(id: String, phase: LaunchPhase, order: Int, step: (SteamBridgeLaunchFacts, LaunchPlanBuilder) -> Unit) =
        Contribution(
            PluginId(id),
            Extension.LaunchContribution(phase, order, LaunchStep { context, plan -> step((context as SteamBridgeFinishContext).facts, plan) }, critical = true),
        )

    @JvmStatic
    fun contributions(): List<Contribution> = listOf(
        step("bridge-finish-mode", LaunchPhase.RESOLVE, 0) { f, plan ->
            plan.setMode(if (f.variant == SteamBridgeVariant.FEX_GUEST) DIRECT_MODE else f.stageMode)
        },
        step("bridge-finish-working-directory", LaunchPhase.RESOLVE, 10) { f, plan ->
            val directory = when {
                f.game.workingDir != null -> File(f.gameRoot, f.game.workingDir).path
                f.variant == SteamBridgeVariant.FEX_GUEST -> f.executableFolder
                else -> f.stageWorkingDirectory
            }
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
            if (mask == 0) {
                throw IOException(if (f.variant == SteamBridgeVariant.BOX64_BIONIC) "Bionic CPU affinity selects no cores" else "Direct FEX CPU affinity selects no cores")
            }
            plan.addArgument("/system/bin/taskset")
            plan.addArgument(Integer.toHexString(mask))
        },
        step("bridge-finish-arguments", LaunchPhase.COMMAND, 10) { f, plan ->
            for (word in f.arguments) {
                // the accept shim goes first in the LD_PRELOAD the session without proot gives its process
                if (f.variant == SteamBridgeVariant.FEX_GUEST && word.startsWith("LD_PRELOAD=")) {
                    plan.addArgument("LD_PRELOAD=" + (f.acceptLibrary ?: throw IOException("Cannot stage direct FEX platform library libskyaccept.so")) + ":" + word.substring(11))
                } else {
                    plan.addArgument(word)
                }
            }
        },
        step("bridge-fex-server", LaunchPhase.SESSION_START, 0) { f, plan ->
            if (f.variant == SteamBridgeVariant.FEX_BIONIC) plan.addHook(FEX_SERVER_HOOK, "the Android FEXServer is started by the bridge's supervisor before the game, and stopped after it")
        },
    )

    @JvmStatic
    fun plan(facts: SteamBridgeLaunchFacts): LaunchPlan =
        LaunchPlanBuilder().runContributions(SteamBridgeFinishContext(facts), contributions()).build()
}

/** What the bridge changes in the Steam client's proot session (L8): the arguments the session was given, as plain data. */
data class SteamBridgeAttachInputs(
    /** The session's proot command: the proot options, `/usr/bin/env -i <environment> <client command>`. */
    val arguments: List<String>,
    /** How many words at the end are the client's own command. */
    val commandSize: Int,
    val socketName: String,
    /** The path of `libdirect_fex_client.so`. */
    val clientLibrary: String,
    /** The optional Android folders (`/apex`, `/linkerconfig`) that exist on the device. */
    val optionalFolders: List<String>,
    /** The app's native library folder, bound into the session so the client library can be loaded. */
    val nativeLibraryDir: String,
)

class SteamBridgeAttachContext(val inputs: SteamBridgeAttachInputs) : LaunchContext {
    override val settings = NoSettingsContext.settings
}

/**
 * Plans the bridge's change to the Steam client's own session: its socket and client library as two more environment entries, and the
 * Android folders the client library needs as proot binds. Output: `arguments` (the new command) and `childEnvironment` (the isolated
 * environment the session already had, which the bridge hands to the games). The proot options the session had are [bindings].
 */
object SteamBridgeAttachPlanner {
    private const val ENV = "/usr/bin/env"

    private fun start(arguments: List<String>) = arguments.indexOf(ENV)

    /** The proot options of the session (everything before `/usr/bin/env`). */
    @JvmStatic
    fun bindings(arguments: List<String>): List<String> = arguments.subList(0, start(arguments))

    private fun step(id: String, phase: LaunchPhase, order: Int, step: (SteamBridgeAttachInputs, LaunchPlanBuilder) -> Unit) =
        Contribution(
            PluginId(id),
            Extension.LaunchContribution(phase, order, LaunchStep { context, plan -> step((context as SteamBridgeAttachContext).inputs, plan) }, critical = true),
        )

    private fun end(i: SteamBridgeAttachInputs) = i.arguments.size - i.commandSize

    private fun checked(i: SteamBridgeAttachInputs): Int {
        val start = start(i.arguments)
        if (start < 0 || "-i" != i.arguments[start + 1] || end(i) <= start + 2) throw IllegalArgumentException("Missing isolated Steam environment")
        return start
    }

    @JvmStatic
    fun contributions(): List<Contribution> = listOf(
        step("bridge-attach-session-env", LaunchPhase.ENVIRONMENT, 0) { i, plan ->
            val start = checked(i)
            for (index in start + 2 until end(i)) {
                val entry = i.arguments[index]
                val separator = entry.indexOf('=')
                if (separator <= 0) throw IllegalArgumentException("Invalid Steam environment entry")
                plan.setChildEnv(entry.substring(0, separator), entry.substring(separator + 1))
            }
        },
        step("bridge-attach-arguments", LaunchPhase.COMMAND, 0) { i, plan ->
            checked(i)
            val end = end(i)
            val argv = ArrayList(i.arguments)
            argv.add(end, "SKY_DIRECT_FEX_SOCKET=" + i.socketName)
            argv.add(end + 1, "SKY_DIRECT_FEX_CLIENT=" + i.clientLibrary)
            val android = ArrayList<String>()
            android.addAll(listOf("-b", "/system"))
            for (optional in i.optionalFolders) android.addAll(listOf("-b", optional))
            android.addAll(listOf("-b", i.nativeLibraryDir))
            argv.addAll(1, android)
            for (word in argv) plan.addArgument(word)
        },
    )

    @JvmStatic
    fun plan(inputs: SteamBridgeAttachInputs): LaunchPlan =
        LaunchPlanBuilder().runContributions(SteamBridgeAttachContext(inputs), contributions()).build()
}
