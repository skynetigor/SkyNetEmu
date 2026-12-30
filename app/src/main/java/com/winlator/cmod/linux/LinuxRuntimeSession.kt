package com.winlator.cmod.linux

import android.content.Context
import android.os.Environment
import android.os.Process
import com.skynetemu.app.launch.linux.DataBind
import com.skynetemu.app.launch.linux.FakeProcFile
import com.skynetemu.app.launch.linux.GuestPaths
import com.skynetemu.app.launch.linux.RuntimeLoaderInputs
import com.skynetemu.app.launch.linux.RuntimeLoaderPlanner
import com.skynetemu.app.launch.linux.RuntimeSessionInputs
import com.skynetemu.app.launch.linux.RuntimeSessionPlanner
import com.skynetemu.core.api.LaunchPlan
import com.winlator.cmod.container.Container
import com.winlator.cmod.core.FileUtils
import com.winlator.cmod.xenvironment.ImageFs
import java.io.File

/**
 * The edge of a session of the glibc runtime: reads the device, the container and the runtime into [RuntimeSessionInputs] once, asks
 * [RuntimeSessionPlanner] for the plan (pure), and lets [LinuxPlanEdge] carry out its file effects and log lines. The Android-libc builders start from
 * its guest environment too.
 *
 * IMPURE STEPS KEPT AT THE EDGE: the session folders (created before the plan clears them), the runtime's fake /proc files (created when missing; the
 * path table depends on whether that worked), the staged binaries, and everything [LinuxGuestEnvironment] lists.
 */
object LinuxRuntimeSession {
    /** `/data/app` as a whole (an app cannot list it): the path table splits at the first "=", which the install folder's own name has in it. */
    private val ANDROID_FOLDERS = listOf("/system", "/data/app", "/apex", "/linkerconfig")
    private const val EMPTY_DIR = "etc/bannerlator/empty"
    private const val FAKE_PROC_DIR = "etc/bannerlator/proc"
    private val FAKE_PROC_FILES = listOf("stat", "version", "loadavg", "uptime", "vmstat", "bus/pci/devices")

    /** A prepared session: its guest environment (`KEY=value` entries in order) and its path table; the plan's effects are carried out. */
    class Session(val guestEnv: List<String>, val paths: List<Pair<String, String>>, val box64Build: String)

    @JvmStatic
    fun prepare(
        context: Context, imageFs: ImageFs, container: Container, runtime: LinuxRuntime.Installed, guestCommand: Array<String>, programGuestPath: String?,
    ): Session {
        val steam = guestCommand.contains(LinuxSession.STEAM_MARKER)
        val rt = LinuxRuntime.rootDir(context, runtime.id)
        val shmDir = LinuxSession.sessionDirectory(context, "shm")
        val home = container.linuxHomeDir
        val imageFsRoot = imageFs.rootDir
        val powerSupplies = LinuxSession.sessionDirectory(context, "power-supply")
        val inputDir = LinuxSession.inputDir(context)
        val fakeProc = fakeProcFiles(rt)

        // A Steam session prepares the other shortcuts' game files first (it calls the guest environment of their containers).
        val program = programGuestPath?.let { LinuxSession.hostFile(context, container, it) }
        val guest = LinuxGuestEnvironment.readFacts(context, rt, imageFsRoot, container, program, programGuestPath, !steam)
        val inputs = RuntimeSessionInputs(
            rt = rt.path, uid = Process.myUid(), filesDir = context.filesDir.path, cacheDir = context.cacheDir.path,
            shmDir = shmDir.path, home = home.path, imageFsRoot = imageFsRoot.path,
            sharedStorage = Environment.getExternalStorageDirectory().path, powerSupplyDir = powerSupplies.path, inputDir = inputDir.path,
            androidFolders = ANDROID_FOLDERS.filter { it == "/data/app" || File(it).isDirectory },
            displayNumber = LinuxSession.displayNumber(), emptyDirExists = File(rt, EMPTY_DIR).exists(),
            fakeProc = fakeProc, dataBinds = dataBinds(home), guest = guest,
        )
        val plan = RuntimeSessionPlanner.plan(inputs)
        LinuxPlanEdge.apply(context, container, plan, guest.lsfg)
        return Session(LinuxPlanEdge.guestEnvironment(plan), GuestPaths.table(inputs), plan.childEnvironment["SKY_X86_BOX64_BUILD"] ?: "")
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
 * The edge of a start through the runtime's own loader: reads and stages what it needs (libskypath, the patched libc, the shim), asks
 * [RuntimeLoaderPlanner] for the plan, and returns the launch it describes.
 *
 * IMPURE STEP KEPT AT THE EDGE: the patched libc and loader (`LinuxSession.sigsysFreeLibc`), which patches copies of two runtime binaries once per runtime.
 */
object LinuxGlibcDirect {
    @JvmStatic
    fun build(
        context: Context, rt: File, home: File, session: LinuxRuntimeSession.Session, guestEnv: List<String>, guestCommand: Array<String>, steamClient: Boolean,
    ): LinuxSession.Launch {
        val skypath = LinuxSession.stageAsset(context, "linux-shim", "libskypath.so")
        val sysfree = if (File(rt, "usr/lib/ld-linux-aarch64.so.1").exists()) LinuxSession.sigsysFreeLibc(context, rt) else null
        check(skypath != null && sysfree != null) { "The Linux runtime ${rt.name} cannot be started: its C library is missing or could not be prepared. Install it again (Components, Linux Runtime)." }
        val plan = RuntimeLoaderPlanner.plan(
            RuntimeLoaderInputs(
                rt = rt.path, home = home.path, paths = session.paths, guestEnv = guestEnv, guestCommand = guestCommand.toList(),
                skypath = skypath.path, patchedLibcFolder = sysfree, sessionLibraryExists = File(rt, "usr/local/lib/libblsession.so").exists(),
                shim = LinuxSession.stageAsset(context, "linux-shim", "libskyshim.so")?.path, sessionLibraryFirst = steamClient,
                venusLibrary = if (LinuxVenus.selected(context)) LinuxSession.stageAsset(context, "linux-shim", "libskyvenus.so")?.path else null,
            ),
        )
        LinuxPlanEdge.logs(plan)
        return LinuxSession.Launch(plan.arguments.toTypedArray(), arrayOf<String>(), plan.workingDirectory?.let { File(it) }, plan.mode!!, session.box64Build)
    }
}
