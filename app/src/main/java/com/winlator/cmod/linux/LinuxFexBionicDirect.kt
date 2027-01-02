package com.winlator.cmod.linux

import android.content.Context
import android.os.Environment
import com.skynetemu.app.games.GameAdapters
import com.skynetemu.app.launch.PlanExecutor
import com.skynetemu.app.launch.linux.FexBionicInputs
import com.skynetemu.app.launch.linux.GpuMemoryFacts
import com.skynetemu.app.launch.linux.LinuxFexBionicPlanner
import com.skynetemu.app.launch.linux.OpenGl32
import com.winlator.cmod.BuildConfig
import com.winlator.cmod.container.Container
import com.winlator.cmod.xenvironment.ImageFs
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files

/**
 * The edge of the direct FEX-on-Android-libc launch (inventory variant L5): reads the device and the container once into
 * [FexBionicInputs], asks [LinuxFexBionicPlanner] for the plan (pure), lets [PlanExecutor] perform its file effects, and returns
 * the [LinuxSession.Launch] the plan describes. It replaces `LinuxFexBionicSession.buildDirect`.
 *
 * Reading the device is not pure and stays here: staging the app's binaries out of the APK, resolving the installed emulator,
 * root filesystem and thunks, the Android-libc base environment (which installs the graphics runtime and the Vulkan driver), the
 * frame generation and GPU memory budget preparation, and the few files the old builder read. The checks run in the order the
 * old builder ran them, so a launch that cannot start fails with the same message.
 */
object LinuxFexBionicDirect {
    @JvmStatic
    @Throws(IOException::class, JSONException::class)
    fun build(
        context: Context, imageFs: ImageFs, container: Container,
        command: Array<String>, environment: List<String>, home: File,
    ): LinuxSession.Launch {
        val plan = LinuxFexBionicPlanner.plan(readInputs(context, imageFs, container, command, environment, home))
        PlanExecutor.apply(plan)
        val env = plan.environment.map { it.key + "=" + it.value }
        return LinuxSession.Launch(
            plan.arguments.toTypedArray(), env.toTypedArray(), plan.workingDirectory?.let { File(it) }, plan.mode!!,
        )
    }

    /**
     * The Steam game form (the direct FEX bridge, inventory variant L7): the same plan, for a program started on behalf of Steam with its own
     * library path, shims, configuration and home. Replaces `LinuxFexBionicSession.build`. Without an [appId]: a game from a folder of the person's own
     * ([LinuxOwnGame]), which has the same needs and nothing of Steam.
     */
    @JvmStatic
    @Throws(IOException::class, JSONException::class)
    fun buildSteam(
        context: Context, imageFs: ImageFs, container: Container,
        emulator: LinuxEmulator.Installed?, rootfs: LinuxRootfs.Installed, home: File, directHome: File, executable: File,
        arguments: List<String>, guestEnv: Map<String, String>, libraries: String, preloads: List<String>, configJson: String, appId: String?,
    ): LinuxSession.Launch {
        val inputs = readSteamInputs(context, imageFs, container, emulator, rootfs, home, directHome, executable, arguments, guestEnv, libraries,
            preloads, configJson, appId)
        val plan = LinuxFexBionicPlanner.plan(inputs)
        PlanExecutor.apply(plan)
        val env = plan.environment.map { it.key + "=" + it.value }
        return LinuxSession.Launch(
            plan.arguments.toTypedArray(), env.toTypedArray(), plan.workingDirectory?.let { File(it) }, plan.mode!!,
        )
    }

    /** Reads the device and the container for [buildSteam], in the order the old `LinuxFexBionicSession.build` read them. */
    @JvmStatic
    @Throws(IOException::class, JSONException::class)
    fun readSteamInputs(
        context: Context, imageFs: ImageFs, container: Container,
        emulator: LinuxEmulator.Installed?, rootfs: LinuxRootfs.Installed, home: File, directHome: File, executable: File,
        arguments: List<String>, guestEnv: Map<String, String>, libraries: String, preloads: List<String>, configJson: String, appId: String?,
    ): FexBionicInputs {
        val is32 = LinuxSession.elfMachine(executable) == 3
        // FEX 2611 uses the same guest Vulkan thunk as FEX 2610. The host binaries are selected separately.
        val guestThunks = LinuxFexBionicSession.guestThunks(context, emulator)
        if (emulator == null || !LinuxFexBionicSession.supportedBionicBuild(emulator.id) || guestThunks == null)
            throw IOException("Android FEX requires installed FEX 2610 or FEX 2611 with the guest Vulkan thunk")
        val fex = LinuxFexBionicSession.stageHost(context, emulator, "FEX")
        LinuxFexBionicSession.stageHost(context, emulator, "FEXServer")
        LinuxFexBionicSession.stageHost(context, emulator, "libvulkan-host.so")
        if (is32) LinuxFexBionicSession.stageThunks32(context, fex)
        val parent = LinuxSession.stageAsset(context, "linux-bionic", "bionic-launch-parent")
            ?: throw IOException("Android FEX launch parent is unavailable")
        val thunksDb = File(guestThunks.parentFile, "ThunksDB.json")
        if (!thunksDb.isFile) throw IOException("Android FEX ThunksDB is unavailable")
        JSONObject(configJson).getJSONObject("Config")
        val nativeEnv = LinuxBionicSession.nativeEnvironment(context, imageFs, container, directHome)
        // Frame generation (lsfg-vk): the game's Vulkan calls go through FEX's thunk to the host's loader, so the layer is
        // an Android layer in the host process's environment, not the glibc one the guest session gets.
        com.skynetemu.app.features.FexBionicFrameGenIntegration.armAtEdge(context, imageFs, container, nativeEnv)
        val audioPlugins = File(rootfs.dir, "usr/lib/x86_64-linux-gnu/alsa-lib")
        for (name in arrayOf("libasound_module_pcm_pulse.so", "libasound_module_ctl_pulse.so"))
            if (!File(audioPlugins, name).isFile) throw IOException("Android FEX guest PulseAudio plugin is unavailable: $name")
        val sigsys = LinuxSession.stageAsset(context, "linux-shim", "libskysigsys.so")?.path
        val externalStorage = Environment.getExternalStorageDirectory()
        val devHostEnv = File(externalStorage, "Winlator/fex-host.env")
            .takeIf { BuildConfig.LINUX_TEST_PROGRAMS && it.isFile }
            ?.let { String(Files.readAllBytes(it.toPath()), StandardCharsets.UTF_8) }
        // A Steam game's own thunk selection (its launch files), when it has one.
        val steamThunks = File(home, ".skynet/steam-emulator/$appId.thunks64.json")
        val steamThunksJson = if (appId != null && steamThunks.isFile) String(Files.readAllBytes(steamThunks.toPath()), StandardCharsets.UTF_8) else null
        val gpu = HashMap<String, String>()
        LinuxGpuMemory.prepare(context, container, gpu, true, true)
        val nativeBase = LinkedHashMap<String, String>()
        for (entry in nativeEnv.toStringArray()) {
            val separator = entry.indexOf('=')
            nativeBase[entry.substring(0, separator)] = entry.substring(separator + 1)
        }
        return FexBionicInputs(
            executable = executable.path,
            arguments = arguments,
            guestEnv = guestEnv,
            home = home.path,
            directHome = directHome.path,
            appId = appId,
            filesDir = context.filesDir.path,
            imageFsRoot = imageFs.rootDir.path,
            rootfsDir = rootfs.dir.path,
            fexBinary = fex.path,
            launchParent = parent.path,
            guestThunksDir = guestThunks.path,
            thunksDb = thunksDb.path,
            configJson = configJson,
            hostBaseEnv = nativeBase,
            libraries = libraries,
            guestShims = preloads,
            sigsysLibrary = sigsys,
            externalStorage = externalStorage.path,
            steamThunksJson = steamThunksJson,
            devHostEnv = devHostEnv,
            gpuMemory = GpuMemoryFacts(gpu.getValue(LinuxGpuMemory.ENV), gpu.getValue("SKY_GPU_MEMORY_LAYER_ROOT")),
            cpuList = container.getCPUList(),
            gameRoot = "",
            resolvedGameRoot = null,
            existingDirectories = setOfNotNull(executable.parentFile?.parentFile?.takeIf { it.isDirectory }?.path),
            is32 = is32,
            ownTmp = if (appId == null) guestEnv["SKY_PATHMAP_TMP"] else null,
        )
    }

    /** Reads the device and the container into the planner's inputs (the edge; public so tests can build inputs the same way). */
    @JvmStatic
    @Throws(IOException::class, JSONException::class)
    fun readInputs(
        context: Context, imageFs: ImageFs, container: Container,
        command: Array<String>, environment: List<String>, home: File,
    ): FexBionicInputs {
        val at = LinuxFexBionicSession.validateDirectCommand(command)
        val variables = command[at + 3].toInt()
        val first = at + 5
        val executable = LinuxSession.hostFile(context, container, command[at + 1])
        // 62 = x86-64; 3 = a 32-bit x86 program (it needs the 32-bit Vulkan thunk, staged below)
        val machine = if (executable == null) -1 else LinuxSession.elfMachine(executable)
        if (executable == null || (machine != 62 && machine != 3))
            throw IOException("Android FEX requires an installed x86-64 executable")
        val is32 = machine == 3
        val emulator = LinuxEmulator.resolve(context, container)
        val rootfs = LinuxRootfs.resolve(context, container) ?: throw IOException(LinuxFex.NEEDS_ROOTFS)
        val guest = LinkedHashMap<String, String>()
        for (entry in environment) {
            val separator = entry.indexOf('=')
            if (separator > 0) guest[entry.substring(0, separator)] = entry.substring(separator + 1)
        }
        for (index in first until first + variables) {
            val entry = command[index]
            val separator = entry.indexOf('=')
            if (separator <= 0) throw IOException("Invalid Android FEX guest environment entry")
            guest[entry.substring(0, separator)] = entry.substring(separator + 1)
        }
        // The host process of a 32-bit guest needs memory below 4 GiB for what its libraries hand to the guest (handles, mapped GPU memory).
        if (is32) {
            for ((key, value) in OpenGl32.environment(guest[OpenGl32.VENDOR])) if (command.none { it.startsWith("$key=") }) guest[key] = value
            val low = LinuxSession.stageAsset(context, "linux-shim", "libskyhostlow.so") ?: throw IOException("Android FEX 32-bit host memory shim unavailable")
            guest[LinuxFexBionicSession.HOST_PRELOAD] = low.path
        }
        // A sidecar program (see com.skynetemu.app.launch.sidecar) names its own FEX configuration and may ask for one more preload; a game does neither.
        val configName = guest.remove(FexBionicInputs.CONFIG_NAME_ENV)?.takeIf { it.matches(Regex("[A-Za-z0-9_-]+")) }
        val extraShims = guest.remove(FexBionicInputs.EXTRA_SHIMS_ENV)?.split(':')?.filter { it.isNotEmpty() }.orEmpty()
        val shims = ArrayList<String>()
        for (name in if (is32) arrayOf("libskysysv_x86.so", "libskysockets_x86.so", "libskyshim_x86.so", "libskyshm_x86.so")
            else arrayOf("libskyplatform_x64.so", "libskysysv_x64.so", "libskysockets_x64.so", "libskyshim_x64.so", "libcefnosb_x64.so", "libskyshm_x64.so")) {
            val asset = LinuxSession.stageAsset(context, "linux-shim", name) ?: throw IOException("Android FEX guest shim unavailable: $name")
            shims.add(asset.path)
        }
        for (name in extraShims) {
            val asset = LinuxSession.stageAsset(context, "linux-shim", name) ?: throw IOException("Android FEX guest shim unavailable: $name")
            shims.add(asset.path)
        }
        val configJson = String(Files.readAllBytes(File(home, ".config/fex-emu/Config.json").toPath()), StandardCharsets.UTF_8)
        JSONObject(configJson)
        val libraries = FexBionicInputs.librariesFor(executable.path, guest, home.path)

        // FEX 2611 uses the same guest Vulkan thunk as FEX 2610. The host binaries are selected separately.
        val guestThunks = LinuxFexBionicSession.guestThunks(context, emulator)
        if (emulator == null || !LinuxFexBionicSession.supportedBionicBuild(emulator.id) || guestThunks == null)
            throw IOException("Android FEX requires installed FEX 2610 or FEX 2611 with the guest Vulkan thunk")
        val fex = LinuxFexBionicSession.stageHost(context, emulator, "FEX")
        LinuxFexBionicSession.stageHost(context, emulator, "FEXServer")
        LinuxFexBionicSession.stageHost(context, emulator, "libvulkan-host.so")
        if (is32) LinuxFexBionicSession.stageThunks32(context, fex)
        val parent = LinuxSession.stageAsset(context, "linux-bionic", "bionic-launch-parent")
            ?: throw IOException("Android FEX launch parent is unavailable")
        val thunksDb = File(guestThunks.parentFile, "ThunksDB.json")
        if (!thunksDb.isFile) throw IOException("Android FEX ThunksDB is unavailable")
        JSONObject(configJson).getJSONObject("Config")
        val nativeEnv = LinuxBionicSession.nativeEnvironment(context, imageFs, container, home)
        // Frame generation (lsfg-vk): the game's Vulkan calls go through FEX's thunk to the host's loader, so the layer is
        // an Android layer in the host process's environment, not the glibc one the guest session gets.
        com.skynetemu.app.features.FexBionicFrameGenIntegration.armAtEdge(context, imageFs, container, nativeEnv)
        val audioPlugins = File(rootfs.dir, "usr/lib/x86_64-linux-gnu/alsa-lib")
        for (name in arrayOf("libasound_module_pcm_pulse.so", "libasound_module_ctl_pulse.so"))
            if (!File(audioPlugins, name).isFile) throw IOException("Android FEX guest PulseAudio plugin is unavailable: $name")
        val sigsys = LinuxSession.stageAsset(context, "linux-shim", "libskysigsys.so")?.path
        val externalStorage = Environment.getExternalStorageDirectory()
        val devHostEnv = File(externalStorage, "Winlator/fex-host.env")
            .takeIf { BuildConfig.LINUX_TEST_PROGRAMS && it.isFile }
            ?.let { String(Files.readAllBytes(it.toPath()), StandardCharsets.UTF_8) }
        val gpu = HashMap<String, String>()
        LinuxGpuMemory.prepare(context, container, gpu, true, true)
        val gameRoot = container.getExtra("gameRoot")
        var resolvedGameRoot: File? = null
        val folder = executable.parentFile
        if (GameAdapters.forLinuxProgram(executable.path)?.runsFromGameRoot(executable) == true && gameRoot.isNotEmpty())
            resolvedGameRoot = LinuxSession.hostFile(context, container, gameRoot)
        val existing = HashSet<String>()
        for (candidate in listOf(folder?.parentFile, resolvedGameRoot)) if (candidate != null && candidate.isDirectory) existing.add(candidate.path)

        val nativeBase = LinkedHashMap<String, String>()
        for (entry in nativeEnv.toStringArray()) {
            val separator = entry.indexOf('=')
            nativeBase[entry.substring(0, separator)] = entry.substring(separator + 1)
        }
        return FexBionicInputs(
            executable = executable.path,
            arguments = command.asList().subList(first + variables, command.size),
            guestEnv = guest,
            home = home.path,
            directHome = home.path,
            appId = null,
            filesDir = context.filesDir.path,
            imageFsRoot = imageFs.rootDir.path,
            rootfsDir = rootfs.dir.path,
            fexBinary = fex.path,
            launchParent = parent.path,
            guestThunksDir = guestThunks.path,
            thunksDb = thunksDb.path,
            configJson = configJson,
            hostBaseEnv = nativeBase,
            libraries = libraries,
            guestShims = shims,
            sigsysLibrary = sigsys,
            externalStorage = externalStorage.path,
            steamThunksJson = null,
            devHostEnv = devHostEnv,
            gpuMemory = GpuMemoryFacts(gpu.getValue(LinuxGpuMemory.ENV), gpu.getValue("SKY_GPU_MEMORY_LAYER_ROOT")),
            cpuList = container.getCPUList(),
            gameRoot = gameRoot,
            resolvedGameRoot = resolvedGameRoot?.path,
            existingDirectories = existing,
            configName = configName,
            is32 = is32,
        )
    }
}
