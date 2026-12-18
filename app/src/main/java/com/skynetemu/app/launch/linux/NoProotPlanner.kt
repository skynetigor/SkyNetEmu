package com.skynetemu.app.launch.linux

import com.skynetemu.core.api.NoSettingsContext
import com.skynetemu.core.api.Contribution
import com.skynetemu.core.api.Extension
import com.skynetemu.core.api.LaunchContext
import com.skynetemu.core.api.LaunchPhase
import com.skynetemu.core.api.LaunchPlan
import com.skynetemu.core.api.LaunchPlanBuilder
import com.skynetemu.core.api.LaunchStep
import com.skynetemu.core.api.PluginId
import java.io.File

/**
 * What the session without proot (inventory variant L3) reads, as plain data (`com.winlator.cmod.linux.LinuxNoProotDirect` reads it and
 * stages the files): the glibc runtime started through its own loader with libskypath translating paths inside the process.
 */
data class NoProotInputs(
    val rt: String,
    val home: String,
    /** The arguments the proot session would have given proot: its `-b` options are the path table. */
    val prootArguments: List<String>,
    /** The guest environment of the session (`KEY=value`). */
    val guestEnv: List<String>,
    /** The program and its arguments as the guest names them (never empty). */
    val guestCommand: List<String>,
    /** The staged `libskypath.so`. */
    val skypath: String,
    /** The folder holding the patched libc and loader (see `LinuxNoProotDirect.sigsysFreeLibc`). */
    val patchedLibcFolder: String,
    /** `usr/local/lib/libblsession.so` exists in the runtime. */
    val sessionLibraryExists: Boolean,
    /** The staged `libskyshim.so`. */
    val shim: String?,
    /**
     * The session library comes before libskypath in LD_PRELOAD (the Steam client): it recognises `lsof` in the arguments of an exec call and answers it itself
     * (how the client learns which process connects to its web socket); libskypath's exec hook would have turned the call into a loader command by then.
     */
    val sessionLibraryFirst: Boolean = false,
)

/**
 * Plans the session without proot: argument words only (`/system/bin/env -i <environment> <loader> --library-path ... --argv0 ... <program>`),
 * the environment as the child environment (the process itself is started with an empty one). Pure.
 */
object NoProotPlanner {
    const val EXECUTION_MODE = "direct"

    private fun step(id: String, phase: LaunchPhase, order: Int, step: LaunchStep) =
        Contribution(PluginId(id), Extension.LaunchContribution(phase, order, step, critical = true))

    private fun boxed(block: (NoProotInputs, LaunchPlanBuilder) -> Unit) = LaunchStep { context, plan -> block((context as NoProotContext).inputs, plan) }

    /** Where the loader is: the patched libc folder's `ld-linux-aarch64.so.1`. */
    private fun loader(i: NoProotInputs): String = File(i.patchedLibcFolder, "ld-linux-aarch64.so.1").path

    /** The loader's library path: the patched libc, then the runtime's, with the guest's own folders first. */
    @JvmStatic
    fun libraryPath(i: NoProotInputs): String {
        var libpath = File(i.rt, "usr/lib").path
        libpath = i.patchedLibcFolder + ":" + libpath + ":" + File(i.rt, "usr/lib/pulseaudio").path // libpulse finds libpulsecommon through an absolute RUNPATH
        // The loader's --library-path replaces $LD_LIBRARY_PATH: the guest's own folders come first, then the runtime's.
        for (entry in i.guestEnv) {
            if (entry.startsWith("LD_LIBRARY_PATH=") && entry.length > 16) libpath = entry.substring(16) + ":" + libpath
        }
        return libpath
    }

    /** The `-b` options of the proot arguments as (guest path, host path) pairs. */
    private fun binds(arguments: List<String>): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        var i = 0
        while (i + 1 < arguments.size) {
            if ("-b" == arguments[i]) {
                val spec = arguments[i + 1]
                val colon = spec.indexOf(':')
                val host = if (colon < 0) spec else spec.substring(0, colon)
                val guest = if (colon < 0) spec else spec.substring(colon + 1)
                out.add(guest to host)
            }
            i++
        }
        return out
    }

    /** Where a guest path is on the phone: a bound place, or under the runtime. */
    @JvmStatic
    fun hostOf(guest: String, binds: List<Pair<String, String>>, rt: String): String {
        var best: String? = null
        var bestLength = -1
        for ((g, host) in binds) {
            if ((guest == g || guest.startsWith(if (g.endsWith("/")) g else "$g/")) && g.length > bestLength) {
                best = host + guest.substring(g.length)
                bestLength = g.length
            }
        }
        return best ?: (rt + guest)
    }

    private fun table(binds: List<Pair<String, String>>): String {
        val table = StringBuilder()
        for ((guest, host) in binds) {
            if (table.isNotEmpty()) table.append('|')
            table.append(guest).append('=').append(host)
        }
        return table.toString()
    }

    @JvmStatic
    fun contributions(i: NoProotInputs): List<Contribution> = listOf(
        step("direct-mode", LaunchPhase.RESOLVE, 0, boxed { inputs, plan ->
            plan.setMode(EXECUTION_MODE)
            plan.setWorkingDirectory(inputs.home)
        }),
        step("direct-guest-environment", LaunchPhase.ENVIRONMENT, 0, boxed { inputs, plan ->
            val e = plan.childEnvironmentView()
            for (entry in inputs.guestEnv) {
                val eq = entry.indexOf('=')
                if (eq > 0) e[entry.substring(0, eq)] = entry.substring(eq + 1)
            }
        }),
        step("direct-path-environment", LaunchPhase.ENVIRONMENT, 10, boxed { inputs, plan ->
            val e = plan.childEnvironmentView()
            val binds = binds(inputs.prootArguments)
            e["SKY_ROOT"] = inputs.rt
            e["SKY_PATHMAP"] = table(binds)
            e["SKY_LIBPATH"] = libraryPath(inputs)
            e["SKY_LOADER"] = loader(inputs)
            e["SKY_SELF"] = hostOf(inputs.guestCommand[0], binds, inputs.rt)
        }),
        step("direct-preload", LaunchPhase.PRELOAD_AND_LAYERS, 0, boxed { inputs, plan ->
            // What /etc/ld.so.preload does under proot: that file is looked for on the phone's own file system here.
            val session = File(inputs.rt, ProotSessionPlanner.PRELOAD_LIBRARY.substring(1)).path
            val preload = StringBuilder()
            if (inputs.sessionLibraryExists && inputs.sessionLibraryFirst) preload.append(session).append(':')
            preload.append(inputs.skypath)
            if (inputs.sessionLibraryExists && !inputs.sessionLibraryFirst) preload.append(':').append(session)
            inputs.shim?.let { preload.append(':').append(it) }
            plan.childEnvironmentView()["LD_PRELOAD"] = preload.toString()
        }),
        step("direct-command", LaunchPhase.COMMAND, 0, boxed { inputs, plan ->
            // The app's own environment (Android's) is merged into whatever the process is given: env -i clears it, as proot's did.
            val program = hostOf(inputs.guestCommand[0], binds(inputs.prootArguments), inputs.rt)
            plan.addArgument("/system/bin/env")
            plan.addArgument("-i")
            for ((key, value) in plan.childEnvironmentSnapshot()) plan.addArgument("$key=$value")
            plan.addArgument(loader(inputs))
            plan.addArgument("--library-path")
            plan.addArgument(libraryPath(inputs))
            plan.addArgument("--argv0")
            plan.addArgument(inputs.guestCommand[0])
            plan.addArgument(program)
            for (k in 1 until inputs.guestCommand.size) plan.addArgument(inputs.guestCommand[k])
        }),
        step("direct-diagnostics", LaunchPhase.COMMAND, 10, boxed { inputs, plan ->
            plan.log("I", "LinuxSession", "Session without proot: " + hostOf(inputs.guestCommand[0], binds(inputs.prootArguments), inputs.rt))
        }),
    )

    @JvmStatic
    fun plan(inputs: NoProotInputs): LaunchPlan = LaunchPlanBuilder().runContributions(NoProotContext(inputs), contributions(inputs)).build()
}

class NoProotContext(val inputs: NoProotInputs) : LaunchContext {
    override val settings = NoSettingsContext.settings
}
