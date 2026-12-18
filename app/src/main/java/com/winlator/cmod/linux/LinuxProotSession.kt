package com.winlator.cmod.linux

import android.content.Context
import android.os.Environment
import android.os.Process
import com.skynetemu.app.launch.linux.DataBind
import com.skynetemu.app.launch.linux.FakeProcFile
import com.skynetemu.app.launch.linux.NoProotInputs
import com.skynetemu.app.launch.linux.NoProotPlanner
import com.skynetemu.app.launch.linux.ProotInputs
import com.skynetemu.app.launch.linux.ProotSessionPlanner
import com.skynetemu.core.api.LaunchPlan
import com.winlator.cmod.container.Container
import com.winlator.cmod.core.FileUtils
import com.winlator.cmod.xenvironment.ImageFs
import java.io.File

/**
 * The edge of the session of the glibc runtime under proot (inventory variants L1 and L2, the Steam client, and the base the Android-libc
 * and no-proot builders start from): reads the device, the container and the runtime into [ProotInputs] once, asks [ProotSessionPlanner] for
 * the plan (pure), lets [LinuxPlanEdge] carry out its file effects and log lines, and returns the session the plan describes.
 *
 * IMPURE STEPS KEPT AT THE EDGE, in the old order, because the old code tolerates their failure and what it does next depends on the result,
 * or because they learn a fact by touching the device: the experimental proot pair's staging (`LinuxProot.hostDir`), the executable bits of
 * proot and its loader, the session folders (created before the plan clears them), the runtime's fake /proc files (created when missing; the
 * binds depend on whether that worked), the staged binaries, and everything [LinuxGuestEnvironment] lists.
 */
object LinuxProotSession {
    private const val HOST_DIR = "opt/android-host"
    private const val EMPTY_DIR = "etc/bannerlator/empty"
    private const val FAKE_PROC_DIR = "etc/bannerlator/proc"
    private val FAKE_PROC_FILES = listOf("stat", "version", "loadavg", "uptime", "vmstat", "bus/pci/devices")

    /** A prepared proot session: the plan (command, host environment, guest environment), its effects already carried out. */
    class Session(val plan: LaunchPlan, val inputs: ProotInputs, val launch: LinuxSession.Launch) {
        /** The guest environment, `KEY=value` entries in order (the Android-libc and no-proot builders take it as their input). */
        val guestEnv: List<String> get() = LinuxPlanEdge.guestEnvironment(plan)
    }

    @JvmStatic
    fun prepare(
        context: Context, imageFs: ImageFs, container: Container, runtime: LinuxRuntime.Installed, guestCommand: Array<String>,
        programGuestPath: String?, fastpath: Boolean,
    ): Session {
        val steam = guestCommand.contains(LinuxSession.STEAM_MARKER)
        val rt = LinuxRuntime.rootDir(context, runtime.id)
        // The matched proot pairs are for the Steam client's session; a program of a shortcut that gets here (the container desktop has none) uses the runtime's.
        val hostDir = if (programGuestPath != null && !steam) File(rt, HOST_DIR) else LinuxProot.hostDir(context, container, File(rt, HOST_DIR))
        FileUtils.chmod(File(hostDir, "proot"), 493)
        FileUtils.chmod(File(hostDir, "loader"), 493)

        val uid = Process.myUid()
        val shmDir = LinuxSession.sessionDirectory(context, "shm")
        val prootTmp = LinuxSession.sessionDirectory(context, "proot-tmp")
        val home = container.linuxHomeDir
        val imageFsRoot = imageFs.rootDir
        val venusSelected = LinuxVenus.selected(context)
        val venusLibrary = if (venusSelected) LinuxSession.stageAsset(context, "linux-shim", "libskyvenus.so") else null
        val shim = LinuxSession.stageAsset(context, "linux-shim", "libskyshim.so")
        val powerSupplies = LinuxSession.sessionDirectory(context, "power-supply")
        val inputDir = LinuxSession.inputDir(context)
        val external = Environment.getExternalStorageDirectory()
        val fakeProc = fakeProcFiles(rt)

        val fexEmulator = LinuxEmulator.resolve(context, container)
        val bindX86Root = (fexEmulator != null && fexEmulator.emulator == LinuxEmulator.FEX) || steam
        val x86Root = if (bindX86Root) LinuxRootfs.resolve(context, container) else null

        // A Steam session prepares the other shortcuts' game files first (it calls the guest environment of their containers).
        val program = programGuestPath?.let { LinuxSession.hostFile(context, container, it) }
        val guest = LinuxGuestEnvironment.readFacts(context, rt, imageFsRoot, container, program, programGuestPath, !steam)
        val inputs = ProotInputs(
            rt = rt.path, hostDir = hostDir.path, uid = uid, filesDir = context.filesDir.path, cacheDir = context.cacheDir.path,
            shmDir = shmDir.path, prootTmpDir = prootTmp.path, home = home.path, imageFsRoot = imageFsRoot.path,
            sharedStorage = external.path, powerSupplyDir = powerSupplies.path, inputDir = inputDir.path,
            displayNumber = LinuxSession.displayNumber(), emptyDirExists = File(rt, EMPTY_DIR).exists(), fastpath = fastpath,
            venusSelected = venusSelected, venusLibrary = venusLibrary?.path, shim = shim?.path,
            sessionLibraryExists = File(rt, "usr/local/lib/libblsession.so").exists(), fakeProc = fakeProc,
            bindX86Root = bindX86Root, x86RootDir = x86Root?.dir?.path, dataBinds = dataBinds(home),
            guestCommand = guestCommand.toList(),
            warnFastpathUnavailable = "fastpath" == LinuxProot.mode(container) && !fastpath,
            guest = guest,
        )
        val plan = ProotSessionPlanner.plan(inputs)
        LinuxPlanEdge.apply(context, container, plan, guest.lsfg)
        val launch = LinuxSession.Launch(
            plan.arguments.toTypedArray(), plan.environment.map { it.key + "=" + it.value }.toTypedArray(),
            plan.workingDirectory?.let { File(it) }, plan.mode!!, ProotSessionPlanner.box64Build(plan),
        )
        return Session(plan, inputs, launch)
    }

    /**
     * The runtime's fake /proc and /sys files: Chromium reads the inotify limits and logs an error that it does not survive for long when they
     * are missing (Android hides /proc/sys/fs from an app), libpci exits the process on a device file Android allows to nobody. The missing
     * ones are made here; the names, in the order they are bound, with whether the file is there and the phone's own is unreadable.
     */
    private fun fakeProcFiles(rt: File): List<FakeProcFile> {
        val inotify = arrayOf(
            arrayOf("sys/fs/inotify/max_user_watches", "65536\n"),
            arrayOf("sys/fs/inotify/max_user_instances", "1024\n"),
            arrayOf("sys/fs/inotify/max_queued_events", "16384\n"),
            // libpci (Chromium's GPU process, a Feral game) exits the process when it cannot open this file; with no device in it the scan finds none.
            arrayOf("bus/pci/devices", ""),
        )
        val names = ArrayList(FAKE_PROC_FILES)
        for (entry in inotify) {
            val fake = File(rt, FAKE_PROC_DIR + "/" + entry[0])
            if (!fake.exists()) {
                fake.parentFile.mkdirs()
                FileUtils.writeString(fake, entry[1])
            }
            if (!names.contains(entry[0])) names.add(entry[0])
        }
        return names.map { name ->
            val fake = File(rt, "$FAKE_PROC_DIR/$name")
            FakeProcFile(name, fake.path, fake.exists(), File("/proc/$name").canRead())
        }
    }

    /**
     * A game's data folders left on shared storage. Shared storage cannot run programs, but a game only reads its data, so only its program
     * folder is copied and the rest is bound in beside it. Each line of programs/<game>/.binds is "host path, tab, guest path".
     */
    private fun dataBinds(home: File): List<DataBind> {
        val out = ArrayList<DataBind>()
        val games = File(home, "programs").listFiles { file -> file.isDirectory } ?: return out
        for (game in games) {
            val list = File(game, ".binds")
            if (!list.isFile) continue
            for (line in FileUtils.readLines(list)) {
                val tab = line.indexOf('\t')
                if (tab <= 0) continue
                val host = File(line.substring(0, tab))
                out.add(DataBind(host.path, line.substring(tab + 1), host.exists()))
            }
        }
        return out
    }
}

/**
 * The edge of the session without proot (inventory variant L3): reads and stages what it needs (libskypath, the patched libc, the shim),
 * asks [NoProotPlanner] for the plan, and returns the launch it describes; null when the session cannot run without proot (it then runs
 * under proot), as the old builder answered.
 *
 * IMPURE STEP KEPT AT THE EDGE: the patched libc and loader (`LinuxSession.sigsysFreeLibc`), which patches copies of two runtime binaries
 * once per runtime and tolerates a failure by answering null.
 */
object LinuxNoProotDirect {
    @JvmStatic
    @JvmOverloads
    fun build(context: Context, rt: File, home: File, prootArguments: List<String>, guestEnv: List<String>, guestCommand: Array<String>, steamClient: Boolean = false): LinuxSession.Launch? {
        val skypath = LinuxSession.stageAsset(context, "linux-shim", "libskypath.so")
        if (skypath == null || guestCommand.isEmpty()) return null
        if (!File(rt, "usr/lib/ld-linux-aarch64.so.1").exists()) return null
        val sysfree = LinuxSession.sigsysFreeLibc(context, rt) ?: return null
        val shim = LinuxSession.stageAsset(context, "linux-shim", "libskyshim.so")
        val plan = NoProotPlanner.plan(
            NoProotInputs(
                rt = rt.path, home = home.path, prootArguments = prootArguments, guestEnv = guestEnv, guestCommand = guestCommand.toList(),
                skypath = skypath.path, patchedLibcFolder = sysfree, sessionLibraryExists = File(rt, "usr/local/lib/libblsession.so").exists(),
                shim = shim?.path, sessionLibraryFirst = steamClient,
            ),
        )
        LinuxPlanEdge.logs(plan)
        return LinuxSession.Launch(plan.arguments.toTypedArray(), arrayOf<String>(),plan.workingDirectory?.let { File(it) }, plan.mode!!)
    }
}
