package com.skynetemu.app.launch.linux

import com.skynetemu.core.api.NoSettingsContext
import com.skynetemu.core.api.Contribution
import com.skynetemu.core.api.Extension
import com.skynetemu.core.api.LaunchContext
import com.skynetemu.core.api.LaunchPhase
import com.skynetemu.core.api.LaunchPlan
import com.skynetemu.core.api.LaunchPlanBuilder
import com.skynetemu.core.api.LaunchStep
import com.skynetemu.core.api.PlanEffect
import com.skynetemu.core.api.PluginId
import java.io.File

/** A fake /proc (or /sys) file the runtime keeps for the guest: it is bound over the real one when the phone's is unreadable. */
data class FakeProcFile(val name: String, val path: String, val existsAfterPreparing: Boolean, val procReadable: Boolean)

/** One data folder listed in a game's `.binds` file: the host path, where the guest sees it, and whether it exists. */
data class DataBind(val host: String, val guest: String, val hostExists: Boolean)

/**
 * Everything the proot session of the glibc runtime (L1 Box64, L2 FEX, the Steam client) reads, as plain data, read once at the edge
 * (`com.winlator.cmod.linux.LinuxProotSession`). The command words, the binds and the environments are the planner's.
 */
data class ProotInputs(
    val rt: String,
    val hostDir: String,
    val uid: Int,
    val filesDir: String,
    val cacheDir: String,
    val shmDir: String,
    val prootTmpDir: String,
    val home: String,
    val imageFsRoot: String,
    val sharedStorage: String,
    val powerSupplyDir: String,
    val inputDir: String,
    val displayNumber: Int,
    val emptyDirExists: Boolean,
    /** The experimental fast path of the matched proot pair. */
    val fastpath: Boolean,
    val venusSelected: Boolean,
    /** The staged `libskyvenus.so` (staged only for a Venus session). */
    val venusLibrary: String?,
    /** The staged `libskyshim.so`. */
    val shim: String?,
    /** `usr/local/lib/libblsession.so` exists in the runtime. */
    val sessionLibraryExists: Boolean,
    val fakeProc: List<FakeProcFile>,
    /** True when the emulator is FEX or the session runs the Steam client: the x86-64 root filesystem gets /proc, /sys and /dev over it. */
    val bindX86Root: Boolean,
    val x86RootDir: String?,
    val dataBinds: List<DataBind>,
    val guestCommand: List<String>,
    /** The container asks for the fast path but this session cannot use it. */
    val warnFastpathUnavailable: Boolean,
    val guest: GuestEnvFacts,
)

/** The `-b` options of the proot session, as (host, guest) pairs in the order the old builder added them. */
object ProotBinds {
    @JvmStatic
    fun specs(i: ProotInputs): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        fun bind(path: String) = out.add(path to path)
        fun bind(host: String, guest: String) = out.add(host to guest)
        val empty = File(i.rt, "etc/bannerlator/empty").path
        bind("/dev")
        bind("/proc")
        bind("/sys")
        // Android denies desktop battery probes with EACCES; expose no guest power supplies instead.
        bind(i.powerSupplyDir, "/sys/class/power_supply")
        bind("/dev/urandom", "/dev/random")
        bind(i.shmDir, "/dev/shm")
        bind(i.inputDir, "/dev/input")
        if (i.emptyDirExists) bind(empty, "/sys/fs/selinux")
        if (i.emptyDirExists) bind(empty, "/sys/bus/pci/devices")
        for (fake in i.fakeProc) if (fake.existsAfterPreparing && !fake.procReadable) bind(fake.path, "/proc/" + fake.name)
        // The app's own directories at their own paths: the audio socket lives under the image fs.
        bind(i.filesDir)
        bind(i.cacheDir)
        bind(i.imageFsRoot)
        bind(i.sharedStorage)
        bind(i.sharedStorage, "/sdcard")
        bind(i.sharedStorage, "/storage/self/primary")
        if (i.bindX86Root && i.x86RootDir != null) {
            val root = i.x86RootDir
            bind("/proc", "$root/proc")
            bind("/sys", "$root/sys")
            bind(i.powerSupplyDir, "$root/sys/class/power_supply")
            if (i.emptyDirExists) bind(empty, "$root/sys/bus/pci/devices")
            bind("/dev", "$root/dev")
            bind(i.shmDir, "$root/dev/shm")
            bind(i.inputDir, "$root/dev/input")
        }
        bind(i.home, "/root")
        for (data in i.dataBinds) if (data.hostExists) bind(data.host, data.guest)
        bind(File(i.imageFsRoot, "usr/tmp/.X11-unix").path, "/tmp/.X11-unix")
        return out
    }

    /** The text of one `-b` option: `host` when the guest path is the same, else `host:guest`. */
    @JvmStatic
    fun option(host: String, guest: String): String = if (host == guest) host else "$host:$guest"

    /** The table the proot fast path reads (SKY_FASTPATH_MAP): the root and every bind. Fails on a bind it cannot express, as the old builder did. */
    @JvmStatic
    fun fastPathMap(options: List<String>, root: String): String {
        val table = StringBuilder("/\t").append(root).append('\n')
        var i = 0
        while (i + 1 < options.size) {
            if ("-b" != options[i]) {
                i++
                continue
            }
            val specification = options[++i]
            val colon = specification.indexOf(':')
            val host = if (colon < 0) specification else specification.substring(0, colon)
            val guest = if (colon < 0) specification else specification.substring(colon + 1)
            if (!host.startsWith("/") || !guest.startsWith("/") || host.contains("\n") || guest.contains("\n") || host.contains("\t") ||
                guest.contains("\t") || guest.contains(":") || host.contains(":")
            ) throw IllegalStateException("Unsupported fast-path bind specification: $specification")
            table.append(guest).append('\t').append(host).append('\n')
            i++
        }
        return table.toString()
    }

    /** The binds as the argument list `-b`, spec, `-b`, spec, ... */
    @JvmStatic
    fun arguments(i: ProotInputs): List<String> {
        val out = ArrayList<String>()
        for ((host, guest) in specs(i)) {
            out.add("-b")
            out.add(option(host, guest))
        }
        return out
    }
}

/**
 * Plans the session of the glibc runtime under proot (inventory variants L1 and L2, and what the Steam client and the no-proot direct
 * session start from): the preparation of the session's folders and files as effects, the guest environment as the child environment, the
 * proot command with its binds, and the environment of the proot process. Pure: reads nothing, writes nothing.
 */
object ProotSessionPlanner {
    const val EXECUTION_MODE = "proot"
    const val PRELOAD_LIBRARY = "/usr/local/lib/libblsession.so"
    const val SESSION_CLEAR_STEP = "session-clear"

    private fun step(id: String, phase: LaunchPhase, order: Int, step: LaunchStep) =
        Contribution(PluginId(id), Extension.LaunchContribution(phase, order, step, critical = true))

    private fun boxed(block: (ProotInputs, LaunchPlanBuilder) -> Unit) = LaunchStep { context, plan -> block((context as ProotContext).inputs, plan) }

    @JvmStatic
    fun contributions(i: ProotInputs): List<Contribution> = listOf(
        step("proot-mode", LaunchPhase.RESOLVE, 0, boxed { inputs, plan ->
            plan.setMode(EXECUTION_MODE)
            plan.setWorkingDirectory(inputs.rt)
        }),

        step(SESSION_CLEAR_STEP, LaunchPhase.PREPARE_FILES, 0, boxed { inputs, plan ->
            plan.addEffect(PlanEffect.ClearDirectory(inputs.shmDir))
            plan.addEffect(PlanEffect.ClearDirectory(inputs.prootTmpDir))
        }),
        step("session-folders", LaunchPhase.PREPARE_FILES, 10, boxed { inputs, plan ->
            plan.addEffect(PlanEffect.BestEffort(PlanEffect.CreateDirectory(inputs.home)))
            plan.addEffect(PlanEffect.BestEffort(PlanEffect.CreateDirectory(File(inputs.rt, "tmp/.X11-unix").path)))
        }),
        step("x-display-link", LaunchPhase.PREPARE_FILES, 20, boxed { inputs, plan ->
            // The X server listens on X0 in this directory; the guest reaches it as X<displayNumber>.
            val link = File(inputs.imageFsRoot, "usr/tmp/.X11-unix/X" + inputs.displayNumber).path
            plan.addEffect(PlanEffect.BestEffort(PlanEffect.DeleteTree(link)))
            plan.addEffect(PlanEffect.BestEffort(PlanEffect.CreateSymlink(link, "X0"), "Cannot link the X display"))
        }),
        step("session-accounts", LaunchPhase.PREPARE_FILES, 30, boxed { inputs, plan ->
            // X access control and libc look the user up by uid, which is the app's, so "root" gets that uid.
            plan.addEffect(PlanEffect.BestEffort(PlanEffect.WriteFile(File(inputs.rt, "etc/passwd").path,
                "root:x:${inputs.uid}:${inputs.uid}:root:/root:/bin/bash\nnobody:x:65534:65534:nobody:/:/usr/bin/nologin\n")))
            plan.addEffect(PlanEffect.BestEffort(PlanEffect.WriteFile(File(inputs.rt, "etc/group").path, "root:x:${inputs.uid}:\nnobody:x:65534:\n")))
        }),
        step("session-preload", LaunchPhase.PREPARE_FILES, 40, boxed { inputs, plan ->
            // The runtime's shim library (SysV IPC and other things Android withholds) is loaded into every process.
            val preload = File(inputs.rt, "etc/ld.so.preload").path
            val libraries = StringBuilder()
            if (inputs.fastpath) libraries.append(File(inputs.hostDir, "libskyfastpath.so").path).append('\n')
            if (inputs.sessionLibraryExists) libraries.append(PRELOAD_LIBRARY).append('\n')
            inputs.shim?.let { libraries.append(it).append('\n') }
            // Steam's web helper clears kopper. The preload puts it back only when this session is Venus.
            if (inputs.venusSelected) inputs.venusLibrary?.let { libraries.append(it).append('\n') }
            if (libraries.isNotEmpty()) plan.addEffect(PlanEffect.BestEffort(PlanEffect.WriteFile(preload, libraries.toString())))
            else plan.addEffect(PlanEffect.BestEffort(PlanEffect.DeleteTree(preload)))
        }),
        step("gamepad-file", LaunchPhase.PREPARE_FILES, 50, boxed { inputs, plan ->
            // SDL lists the pads once, as it starts: a node that appears later is only found if the program watches for one, so the
            // first slot is always there, for the on-screen pad if for nothing else.
            plan.addEffect(PlanEffect.BestEffort(PlanEffect.CreateDirectory(inputs.inputDir)))
            plan.addEffect(PlanEffect.BestEffort(PlanEffect.CreateFileIfMissing(File(inputs.inputDir, "event0").path), "Cannot create the gamepad file"))
        }),

        // the guest environment (child environment), orders 0..150 of the ENVIRONMENT phase
        *GuestEnvironment.contributions(i.guest).toTypedArray(),

        step("fastpath-map", LaunchPhase.ENVIRONMENT, 160, boxed { inputs, plan ->
            if (inputs.fastpath) plan.childEnvironmentView()["SKY_FASTPATH_MAP"] = ProotBinds.fastPathMap(ProotBinds.arguments(inputs), inputs.rt)
        }),
        step("proot-host-env", LaunchPhase.ENVIRONMENT, 1000, boxed { inputs, plan ->
            plan.setEnv("PROOT_LOADER", File(inputs.hostDir, "loader").path)
            if (inputs.fastpath) plan.setEnv("PROOT_SKY_FASTPATH", "1")
            plan.setEnv("PROOT_TMP_DIR", inputs.prootTmpDir)
            // Android's linker does not search an executable's own directory, and proot needs libtalloc from there.
            plan.setEnv("LD_LIBRARY_PATH", inputs.hostDir)
        }),
        step("proot-diagnostics", LaunchPhase.ENVIRONMENT, 1010, boxed { inputs, plan ->
            for (data in inputs.dataBinds) if (!data.hostExists) plan.log("FW", "LinuxSession", "The game's data is missing: " + data.host)
            if (inputs.warnFastpathUnavailable)
                plan.log("FW", "LinuxSession", "Filesystem fast path is limited to direct Box64 PRoot sessions; using normal filesystem tracing")
        }),

        step("proot-command", LaunchPhase.COMMAND, 0, boxed { inputs, plan ->
            plan.addArgument(File(inputs.hostDir, "proot").path)
            plan.addArgument("--kill-on-exit")
            plan.addArgument("-i")
            plan.addArgument(inputs.uid.toString() + ":" + inputs.uid)
            plan.addArgument("-r")
            plan.addArgument(inputs.rt)
            plan.addArgument("-w")
            plan.addArgument("/root")
        }),
        step("proot-binds", LaunchPhase.COMMAND, 10, boxed { inputs, plan ->
            for (word in ProotBinds.arguments(inputs)) plan.addArgument(word)
        }),
        step("proot-guest-environment", LaunchPhase.COMMAND, 20, boxed { _, plan ->
            plan.addArgument("/usr/bin/env")
            plan.addArgument("-i")
            for ((key, value) in plan.childEnvironmentSnapshot()) plan.addArgument("$key=$value")
        }),
        step("guest-command", LaunchPhase.COMMAND, 30, boxed { inputs, plan ->
            for (word in inputs.guestCommand) plan.addArgument(word)
        }),
    )

    @JvmStatic
    @JvmOverloads
    fun plan(inputs: ProotInputs, extra: List<Contribution> = emptyList()): LaunchPlan =
        LaunchPlanBuilder().runContributions(ProotContext(inputs), contributions(inputs) + extra).build()

    /** The Box64 build a session started with (the old `Launch.box64Build`): the first `SKY_X86_BOX64_BUILD` of the guest environment, else "". */
    @JvmStatic
    fun box64Build(plan: LaunchPlan): String = plan.childEnvironment["SKY_X86_BOX64_BUILD"] ?: ""
}

/** The context the proot session steps run in: the one input object. */
class ProotContext(val inputs: ProotInputs) : LaunchContext {
    override val settings = NoSettingsContext.settings
}
