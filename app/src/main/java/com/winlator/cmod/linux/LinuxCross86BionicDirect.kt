package com.winlator.cmod.linux

import android.content.Context
import android.os.Environment
import com.skynetemu.app.games.GameAdapters
import com.skynetemu.app.launch.PlanExecutor
import com.skynetemu.app.launch.linux.Cross86BionicInputs
import com.skynetemu.app.launch.linux.Cross86BionicPlanner
import com.skynetemu.app.launch.linux.Cross86Venus
import com.winlator.cmod.container.Container
import com.winlator.cmod.core.FileUtils
import com.winlator.cmod.xenvironment.ImageFs
import java.io.File
import java.io.IOException

/**
 * The edge of the direct Cross86 launch (inventory variant L11): reads the device and the container once into [Cross86BionicInputs], asks
 * [Cross86BionicPlanner] for the plan (pure), lets [PlanExecutor] perform its file effects, and returns the [LinuxSession.Launch] the plan
 * describes, with the environment of the Venus server the launcher starts next to it.
 */
object LinuxCross86BionicDirect {
    /** The shims the program preloads, in order (the FEX list plus the path map: Cross86 has no root filesystem overlay for /tmp). */
    private val SHIMS = listOf(
        "libskyplatform_x64.so", "libskypathmap_x64.so", "libskysysv_x64.so", "libskysockets_x64.so",
        "libskyshim_x64.so", "libcefnosb_x64.so", "libskyshm_x64.so",
    )

    @JvmStatic
    @Throws(IOException::class)
    fun build(
        context: Context, imageFs: ImageFs, container: Container,
        command: Array<String>, environment: List<String>, home: File,
    ): LinuxSession.Launch = build(context, imageFs, container, command, environment, home, emptyList())

    /** [gameShims]: the game's own preloads (a game adapter's), ahead of the shared ones so they see a call first. */
    @JvmStatic
    @Throws(IOException::class)
    fun build(
        context: Context, imageFs: ImageFs, container: Container,
        command: Array<String>, environment: List<String>, home: File, gameShims: List<String>,
    ): LinuxSession.Launch {
        val inputs = readInputs(context, imageFs, container, command, environment, home, gameShims)
        val plan = Cross86BionicPlanner.plan(inputs)
        PlanExecutor.apply(plan)
        val env = plan.environment.map { it.key + "=" + it.value }
        val venus = Cross86Venus.hostEnvironment(inputs).map { it.key + "=" + it.value }
        return LinuxSession.Launch(
            plan.arguments.toTypedArray(), env.toTypedArray(), plan.workingDirectory?.let { File(it) }, plan.mode!!, "",
            venus.toTypedArray(),
        )
    }

    /** Reads the device and the container into the planner's inputs (public so tests can build inputs the same way). */
    @JvmStatic
    @Throws(IOException::class)
    fun readInputs(
        context: Context, imageFs: ImageFs, container: Container,
        command: Array<String>, environment: List<String>, home: File,
    ): Cross86BionicInputs = readInputs(context, imageFs, container, command, environment, home, emptyList())

    @JvmStatic
    @Throws(IOException::class)
    fun readInputs(
        context: Context, imageFs: ImageFs, container: Container,
        command: Array<String>, environment: List<String>, home: File, gameShims: List<String>,
    ): Cross86BionicInputs {
        // The loader assumes 4 KB pages (it refuses to start otherwise); say so before the session is built.
        val pageSize = android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE)
        if (pageSize != 4096L) throw IOException("Cross86 needs a phone with 4 KB memory pages; this one has ${pageSize / 1024} KB pages. Choose Box64 or FEX.")
        val at = command.indexOf("bannerlator-run")
        if (at < 0 || at + 4 >= command.size) throw IOException("Cross86 requires a direct executable shortcut")
        val variables = command[at + 3].toIntOrNull()
        val wrappers = command[at + 4].toIntOrNull()
        if (variables == null || wrappers == null || variables < 0 || wrappers != 0 || variables > command.size - (at + 5))
            throw IOException("Invalid Cross86 direct command or unsupported command wrapper")
        val first = at + 5
        val executable = LinuxSession.hostFile(context, container, command[at + 1])
        if (executable == null || LinuxSession.elfMachine(executable) != 62) throw IOException("Cross86 requires an installed x86-64 executable")

        val emulator = LinuxEmulator.resolve(context, container)
        if (emulator == null || emulator.emulator != LinuxEmulator.CROSS86) throw IOException("Cross86 is not installed. Install it in Components, Linux emulators.")
        val loader = LinuxEmulator.binary(emulator)
        if (!loader.isFile) throw IOException("The Cross86 build ${emulator.id} has no loader program")
        FileUtils.chmod(loader, 493)
        val rootfs = LinuxRootfs.resolve(context, container) ?: throw IOException(NEEDS_ROOTFS)
        val icd = File(rootfs.dir, "usr/share/vulkan/icd.d/virtio_icd.json")
        if (!icd.isFile) throw IOException("The root filesystem ${rootfs.id} has no Venus Vulkan driver (usr/share/vulkan/icd.d/virtio_icd.json). Install a newer one in Components, Linux Root.")

        val guest = LinkedHashMap<String, String>()
        for (entry in environment) {
            val separator = entry.indexOf('=')
            if (separator > 0) guest[entry.substring(0, separator)] = entry.substring(separator + 1)
        }
        for (index in first until first + variables) {
            val entry = command[index]
            val separator = entry.indexOf('=')
            if (separator <= 0) throw IOException("Invalid Cross86 guest environment entry")
            guest[entry.substring(0, separator)] = entry.substring(separator + 1)
        }
        val shims = ArrayList<String>(gameShims)
        for (name in SHIMS) {
            val asset = LinuxSession.stageAsset(context, "linux-shim", name) ?: throw IOException("Cross86 guest shim unavailable: $name")
            shims.add(asset.path)
        }
        val parent = LinuxSession.stageAsset(context, "linux-bionic", "bionic-launch-parent") ?: throw IOException("Cross86 launch parent is unavailable")
        val audioPlugins = File(rootfs.dir, "usr/lib/x86_64-linux-gnu/alsa-lib")
        for (name in arrayOf("libasound_module_pcm_pulse.so", "libasound_module_ctl_pulse.so"))
            if (!File(audioPlugins, name).isFile) throw IOException("Cross86 guest PulseAudio plugin is unavailable: $name")
        if (!LinuxVenus.hasServer(context)) throw IOException("This build of the app carries no Venus server, which Cross86 needs for Vulkan")

        val nativeEnv = LinuxBionicSession.nativeEnvironment(context, imageFs, container, home)
        val nativeBase = LinkedHashMap<String, String>()
        for (entry in nativeEnv.toStringArray()) {
            val separator = entry.indexOf('=')
            nativeBase[entry.substring(0, separator)] = entry.substring(separator + 1)
        }
        val gameRoot = container.getExtra("gameRoot")
        var resolvedGameRoot: File? = null
        val folder = executable.parentFile
        if (GameAdapters.forLinuxProgram(executable.path)?.runsFromGameRoot(executable) == true && gameRoot.isNotEmpty())
            resolvedGameRoot = LinuxSession.hostFile(context, container, gameRoot)
        val existing = HashSet<String>()
        for (candidate in listOf(folder?.parentFile, resolvedGameRoot)) if (candidate != null && candidate.isDirectory) existing.add(candidate.path)

        return Cross86BionicInputs(
            executable = executable.path,
            arguments = command.asList().subList(first + variables + wrappers, command.size),
            guestEnv = guest,
            home = home.path,
            filesDir = context.filesDir.path,
            imageFsRoot = imageFs.rootDir.path,
            rootfsDir = rootfs.dir.path,
            loader = loader.path,
            launchParent = parent.path,
            guestShims = shims,
            libraries = Cross86Libraries.of(executable.path, guest, home.path),
            hostBaseEnv = nativeBase,
            nativeLibDir = context.applicationInfo.nativeLibraryDir,
            cacheDir = context.cacheDir.path,
            externalStorage = Environment.getExternalStorageDirectory().path,
            cpuList = container.getCPUList(),
            gameRoot = gameRoot,
            resolvedGameRoot = resolvedGameRoot?.path,
            existingDirectories = existing,
            preset = Cross86Presets.valid(container.getExtra(LinuxEmulator.EXTRA_CROSS86_PRESET)),
            nativePresent = "native" == com.winlator.cmod.core.GpuDriverType.linuxVulkanPresent(context, container.getExtra(LinuxSession.EXTRA_VULKAN_PRESENT)),
        )
    }

    private val NEEDS_ROOTFS get() = LinuxFex.NEEDS_ROOTFS.replace("FEX", "Cross86")
}

/** The program's library path: its own folder, then the session's list with the guest's /root pointing at the home folder. */
internal object Cross86Libraries {
    fun of(executable: String, guestEnv: Map<String, String>, home: String): String =
        File(executable).parent + ":" + (guestEnv["LD_LIBRARY_PATH"] ?: "").replace("/root", home)
}
