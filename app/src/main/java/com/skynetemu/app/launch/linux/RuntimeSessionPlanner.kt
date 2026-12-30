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
 * Everything a session of the glibc runtime reads (the Steam host and its games' environment, the desktop, a native program), as plain data, read once at
 * the edge (`com.winlator.cmod.linux.LinuxRuntimeSession`).
 */
data class RuntimeSessionInputs(
    val rt: String,
    val uid: Int,
    val filesDir: String,
    val cacheDir: String,
    val shmDir: String,
    val home: String,
    val imageFsRoot: String,
    val sharedStorage: String,
    val powerSupplyDir: String,
    val inputDir: String,
    /** Android's own folders (`/system` and the like), for the Android programs the session's scripts start. */
    val androidFolders: List<String>,
    val displayNumber: Int,
    val emptyDirExists: Boolean,
    val fakeProc: List<FakeProcFile>,
    val dataBinds: List<DataBind>,
    val guest: GuestEnvFacts,
)

/** Where the places of the guest are on the phone, as (guest path, phone path) pairs; any other path is under the runtime's folder. */
object GuestPaths {
    @JvmStatic
    fun table(i: RuntimeSessionInputs): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        fun bind(path: String) = out.add(path to path)
        fun bind(host: String, guest: String) = out.add(guest to host)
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
        bind(i.home, "/root")
        for (folder in i.androidFolders) bind(folder)
        for (data in i.dataBinds) if (data.hostExists) bind(data.host, data.guest)
        bind(File(i.imageFsRoot, "usr/tmp/.X11-unix").path, "/tmp/.X11-unix")
        return out
    }
}

/** Plans what every session of the glibc runtime starts from: the preparation of its folders and files as effects, and the guest environment as the child environment. Pure. */
object RuntimeSessionPlanner {
    const val PRELOAD_LIBRARY = "/usr/local/lib/libblsession.so"
    const val SESSION_CLEAR_STEP = "session-clear"

    private fun step(id: String, phase: LaunchPhase, order: Int, step: LaunchStep) =
        Contribution(PluginId(id), Extension.LaunchContribution(phase, order, step, critical = true))

    private fun boxed(block: (RuntimeSessionInputs, LaunchPlanBuilder) -> Unit) = LaunchStep { context, plan -> block((context as RuntimeSessionContext).inputs, plan) }

    @JvmStatic
    fun contributions(i: RuntimeSessionInputs): List<Contribution> = listOf(
        step(SESSION_CLEAR_STEP, LaunchPhase.PREPARE_FILES, 0, boxed { inputs, plan ->
            plan.addEffect(PlanEffect.ClearDirectory(inputs.shmDir))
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
        step("gamepad-file", LaunchPhase.PREPARE_FILES, 50, boxed { inputs, plan ->
            // SDL lists the pads once, as it starts: a node that appears later is only found if the program watches for one, so the
            // first slot is always there, for the on-screen pad if for nothing else.
            plan.addEffect(PlanEffect.BestEffort(PlanEffect.CreateDirectory(inputs.inputDir)))
            plan.addEffect(PlanEffect.BestEffort(PlanEffect.CreateFileIfMissing(File(inputs.inputDir, "event0").path), "Cannot create the gamepad file"))
        }),

        // the guest environment (child environment), orders 0..150 of the ENVIRONMENT phase
        *GuestEnvironment.contributions(i.guest).toTypedArray(),

        step("session-diagnostics", LaunchPhase.ENVIRONMENT, 1010, boxed { inputs, plan ->
            for (data in inputs.dataBinds) if (!data.hostExists) plan.log("FW", "LinuxSession", "The game's data is missing: " + data.host)
        }),
    )

    @JvmStatic
    fun plan(inputs: RuntimeSessionInputs): LaunchPlan = LaunchPlanBuilder().runContributions(RuntimeSessionContext(inputs), contributions(inputs)).build()
}

/** The context the session steps run in: the one input object. */
class RuntimeSessionContext(val inputs: RuntimeSessionInputs) : LaunchContext {
    override val settings = NoSettingsContext.settings
}
