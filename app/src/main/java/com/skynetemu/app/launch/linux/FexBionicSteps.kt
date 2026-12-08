package com.skynetemu.app.launch.linux

import com.skynetemu.core.api.CpuAffinity
import com.skynetemu.app.games.GameAdapters
import com.skynetemu.core.api.LaunchContext
import com.skynetemu.core.api.LaunchPlanBuilder
import com.skynetemu.core.api.LaunchStep
import com.skynetemu.core.api.PlanEffect
import com.skynetemu.core.api.SettingsResolver
import com.skynetemu.core.api.SettingsView
import com.winlator.cmod.linux.LinuxFexBionicSession
import com.winlator.cmod.linux.LinuxGpuMemory
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale

/*
 * The steps of the direct FEX-on-Android-libc plan. Each is one responsibility, writes only through the plan builder (so the
 * plan records who wrote what) and reads only the [FexBionicInputs]. The order of the steps inside a phase reproduces the
 * order in which the old builder put its values, so the entries of the environment come out in the same order too.
 */

/** The context the FEX steps run in: the one input object (no settings are consulted). */
class FexLaunchContext(val inputs: FexBionicInputs) : LaunchContext {
    override val settings: SettingsView = SettingsResolver(emptyList())
}

/** A [LaunchStep] over [FexBionicInputs]. */
abstract class FexStep : LaunchStep {
    final override fun apply(context: LaunchContext, plan: LaunchPlanBuilder) = plan((context as FexLaunchContext).inputs, plan)

    protected abstract fun plan(i: FexBionicInputs, plan: LaunchPlanBuilder)

    companion object {
        fun path(parent: String, child: String): String = File(parent, child).path

        /** The FEX configuration file of the session: per Steam game, or the one of a direct launch. */
        fun configFile(i: FexBionicInputs): String = path(i.directory, if (i.appId != null) i.appId + ".json" else "Direct.json")

        fun thunkConfigFile(i: FexBionicInputs): String =
            path(i.directory, if (i.appId != null) "ThunkConfig64-" + i.appId + ".json" else "ThunkConfig64.json")

        fun alsaConfigFile(i: FexBionicInputs): String = path(i.directory, "alsa-pulse.conf")
    }
}

// ---- RESOLVE ---------------------------------------------------------------------------------------------------------

/** The session kind the launcher recognises (it starts a FEX server for it). */
class ExecutionModeStep : FexStep() {
    override fun plan(i: FexBionicInputs, plan: LaunchPlanBuilder) = plan.setMode(LinuxFexBionicPlanner.EXECUTION_MODE)
}

/**
 * The program's own folder, except for the game whose data lives one folder up (or at the container's game root): it runs
 * there. A game root that is not a folder fails the launch before anything is written.
 */
class WorkingDirectoryStep : FexStep() {
    override fun plan(i: FexBionicInputs, plan: LaunchPlanBuilder) {
        val executable = File(i.executable)
        val folder = executable.parentFile
        var directory: File? = folder
        val adapter = GameAdapters.forLinuxProgram(i.executable)
        if (adapter != null && adapter.runsFromGameRoot(executable)) {
            directory = if (i.gameRoot.isEmpty()) folder?.parentFile else i.resolvedGameRoot?.let { File(it) }
            if (directory == null || directory.path !in i.existingDirectories)
                throw IOException(adapter.gameRootUnavailable(i.gameRoot))
        }
        directory?.let { plan.setWorkingDirectory(it.path) }
    }
}

// ---- PREPARE_FILES ---------------------------------------------------------------------------------------------------

/** The folders FEX and its server expect to exist (the server makes its socket folder with a plain mkdir, which needs `data`). */
class FexDirectoriesStep : FexStep() {
    override fun plan(i: FexBionicInputs, plan: LaunchPlanBuilder) {
        plan.addEffect(PlanEffect.CreateDirectory(path(i.rootfsDir, "dev/shm")))
        for (name in listOf("tmp", "shm", "data", "config", "cache")) plan.addEffect(PlanEffect.CreateDirectory(path(i.directory, name)))
        plan.addEffect(PlanEffect.CreateDirectory(path(i.directory, "data/fex-emu/Server")))
        plan.addEffect(PlanEffect.CreateDirectory(path(i.directory, "config/fex-emu")))
    }
}

/** The thunk database FEX reads from its own configuration folder. */
class FexThunksDatabaseStep : FexStep() {
    override fun plan(i: FexBionicInputs, plan: LaunchPlanBuilder) {
        plan.addEffect(PlanEffect.CopyFile(i.thunksDb, path(i.directory, "config/fex-emu/ThunksDB.json")))
    }
}

/**
 * The folder with links that point `libcrypto.so` and `libssl.so` back at the platform's own copies, so Android's libsqlite
 * (loaded while the host Vulkan thunk starts) does not bind to the OpenSSL the image ships.
 */
class PlatformTlsLinksStep : FexStep() {
    override fun plan(i: FexBionicInputs, plan: LaunchPlanBuilder) {
        val links = path(i.directory, "platform-tls")
        plan.addEffect(PlanEffect.CreateDirectory(links))
        for (name in listOf("libcrypto.so", "libssl.so"))
            plan.addEffect(PlanEffect.EnsureSymlink(path(links, name), "/system/lib64/$name"))
    }
}

/** The ALSA configuration that sends the program's sound to PulseAudio (its ALSA cannot load Android plugins). */
class GuestAudioConfigFileStep : FexStep() {
    override fun plan(i: FexBionicInputs, plan: LaunchPlanBuilder) {
        plan.addEffect(PlanEffect.WriteFile(alsaConfigFile(i), "pcm.!default { type pulse }\nctl.!default { type pulse }\n"))
    }
}

// ---- ENVIRONMENT: the host process, base --------------------------------------------------------------------------------

/** The host process's base environment: user, folders, display, graphics driver and wrapper settings of the Android-libc sessions. */
class HostBaseEnvironmentStep : FexStep() {
    override fun plan(i: FexBionicInputs, plan: LaunchPlanBuilder) {
        for ((name, value) in i.hostBaseEnv) plan.setEnv(name, value)
    }
}

// ---- ENVIRONMENT: the program's own environment -------------------------------------------------------------------------

/** What the session and the shortcut gave the program. */
class GuestInputEnvironmentStep : FexStep() {
    override fun plan(i: FexBionicInputs, plan: LaunchPlanBuilder) {
        for ((name, value) in i.guestEnv) plan.setChildEnv(name, value)
    }
}

/** HOME, the XDG folders and the library path of the program. */
class GuestHomeEnvironmentStep : FexStep() {
    override fun plan(i: FexBionicInputs, plan: LaunchPlanBuilder) {
        plan.overrideChildEnv("HOME", i.directHome)
        plan.overrideChildEnv("XDG_DATA_HOME", path(i.home, ".local/share"))
        plan.overrideChildEnv("XDG_CONFIG_HOME", path(i.home, ".config"))
        plan.overrideChildEnv("XDG_CACHE_HOME", path(i.home, ".cache"))
        plan.overrideChildEnv("LD_LIBRARY_PATH", i.libraries)
    }
}

/** The x86-64 shims the program preloads (the upscaler first, when it is asked for), as entries and as its LD_PRELOAD. */
class GuestShimPreloadStep : FexStep() {
    override fun plan(i: FexBionicInputs, plan: LaunchPlanBuilder) {
        val preloads = ArrayList(i.guestShims)
        // the in-game temporal upscaler: in front of the others; it does nothing without SKY_UP
        val upscale = i.guestEnv["SKY_UP"]
        if (!upscale.isNullOrEmpty() && i.upscaleShim != null) preloads.add(0, i.upscaleShim)
        for (shim in preloads) plan.addChildPreload(shim)
        plan.overrideChildEnv("LD_PRELOAD", preloads.joinToString(":"))
    }
}

/** A Steam game's application ids. */
class GuestSteamIdsStep : FexStep() {
    override fun plan(i: FexBionicInputs, plan: LaunchPlanBuilder) {
        val appId = i.appId ?: return
        plan.overrideChildEnv("SteamAppId", appId)
        plan.overrideChildEnv("SteamGameId", appId)
        plan.overrideChildEnv("STEAM_COMPAT_APP_ID", appId)
    }
}

/**
 * Where the program finds the display, shared memory and its scratch folders: the X socket folder of the image, SysV shared
 * memory, FEX's tmp, the home and the root filesystem's /dev/shm. A Steam game uses the folders its Steam client was given.
 */
class GuestDisplayAndPathsStep : FexStep() {
    override fun plan(i: FexBionicInputs, plan: LaunchPlanBuilder) {
        plan.overrideChildEnv("BL_SYSV_DIR", path(i.filesDir, "linux-session/shm/wnsysv"))
        val clientTmp = i.guestEnv["SKY_PATHMAP_TMP"]
        plan.overrideChildEnv("SKY_DIRECT_TMP", if (i.appId != null && clientTmp != null) clientTmp else path(i.directory, "tmp"))
        plan.overrideChildEnv("SKY_DIRECT_X11", path(i.imageFsRoot, "usr/tmp/.X11-unix"))
        plan.overrideChildEnv("SKY_DIRECT_HOME", i.home)
        plan.overrideChildEnv("SKY_DIRECT_SHM", path(i.rootfsDir, "dev/shm"))
    }
}

/** Sound: the host's PulseAudio socket, and the ALSA settings that route through it unless the program set its own. */
class GuestAudioEnvironmentStep : FexStep() {
    override fun plan(i: FexBionicInputs, plan: LaunchPlanBuilder) {
        plan.overrideChildEnv("PULSE_SERVER", plan.env("PULSE_SERVER") ?: "")
        if (plan.childEnv("ALSA_CONFIG_PATH") == null) plan.setChildEnv("ALSA_CONFIG_PATH", alsaConfigFile(i))
        if (plan.childEnv("ALSA_PLUGIN_DIR") == null) plan.setChildEnv("ALSA_PLUGIN_DIR", "/usr/lib/x86_64-linux-gnu/alsa-lib")
    }
}

// ---- ENVIRONMENT: the host process, FEX specific ---------------------------------------------------------------------------

/**
 * The libraries the FEX process itself preloads: the session's own host preload, and a shim that makes a system call Android's
 * seccomp filter refuses answer ENOSYS (and logs it) instead of killing the process. Replaces the base LD_PRELOAD.
 */
class HostPreloadStep : FexStep() {
    override fun plan(i: FexBionicInputs, plan: LaunchPlanBuilder) {
        plan.unsetEnv("LD_PRELOAD")
        val preloads = ArrayList<String>()
        i.guestEnv[LinuxFexBionicSession.HOST_PRELOAD]?.let { preloads.add(it) }
        if (i.sigsysLibrary != null) {
            preloads.add(i.sigsysLibrary)
            plan.setEnv("SKY_SIGSYS_LOG", path(i.externalStorage, "Winlator/logs/sigsys.log"))
        }
        for (entry in preloads) if (entry.isNotEmpty()) plan.addPreload(entry)
        if (preloads.isNotEmpty()) plan.setEnv("LD_PRELOAD", preloads.joinToString(":"))
    }
}

/** The platform TLS links first on the library path (see [PlatformTlsLinksStep]). */
class HostLibraryPathStep : FexStep() {
    override fun plan(i: FexBionicInputs, plan: LaunchPlanBuilder) {
        plan.overrideEnv("LD_LIBRARY_PATH", path(i.directory, "platform-tls") + ":" + (plan.env("LD_LIBRARY_PATH") ?: ""))
    }
}

/**
 * The program's variables the host process needs too: FEX's own (FEX_*), the Turnip and Mesa ones, and lower-case names, which are
 * Mesa driconf options that Mesa also reads from the environment.
 */
class HostForwardedEnvironmentStep : FexStep() {
    override fun plan(i: FexBionicInputs, plan: LaunchPlanBuilder) {
        for ((key, value) in i.guestEnv) {
            if (key.startsWith("FEX_") || key.startsWith("TU_") || key.startsWith("MESA_") || key == key.lowercase(Locale.ROOT))
                plan.overrideEnv(key, value)
        }
    }
}

/**
 * Development builds only: the KEY=value lines of a file on shared storage go to the host process only (not the program), for
 * example Mesa's GPU tracing. An LD_PRELOAD line is appended to the preloads already there.
 */
class HostDevEnvironmentStep : FexStep() {
    override fun plan(i: FexBionicInputs, plan: LaunchPlanBuilder) {
        val text = i.devHostEnv ?: return
        for (line in text.split("\n")) {
            val eq = line.indexOf('=')
            if (eq <= 0 || line.startsWith("#")) continue
            val key = line.substring(0, eq).trim()
            var value = line.substring(eq + 1).trim()
            // LD_PRELOAD is added to the preloads above, not put in their place
            if ("LD_PRELOAD" == key && plan.env(key) != null) value = plan.env(key) + ":" + value
            plan.overrideEnv(key, value)
        }
    }
}

/** FEX's own files and folders for the host process: its configuration, root filesystem, thunk selection, server socket. */
class FexHostEnvironmentStep : FexStep() {
    override fun plan(i: FexBionicInputs, plan: LaunchPlanBuilder) {
        plan.overrideEnv("FEX_APP_CONFIG", configFile(i))
        plan.overrideEnv("FEX_ROOTFS", i.rootfsDir)
        plan.overrideEnv("FEX_THUNKCONFIG", thunkConfigFile(i))
        plan.overrideEnv("FEX_SERVERSOCKETPATH", path(i.directory, "server"))
        plan.overrideEnv("FEX_SHM_DIR", path(i.directory, "shm"))
        plan.overrideEnv("FEX_NEEDSSECCOMP", "1")
        plan.overrideEnv("XDG_DATA_HOME", path(i.directory, "data"))
        plan.overrideEnv("XDG_CONFIG_HOME", path(i.directory, "config"))
        plan.overrideEnv("XDG_CACHE_HOME", path(i.directory, "cache"))
    }
}

// ---- PRELOAD_AND_LAYERS ----------------------------------------------------------------------------------------------------

/**
 * The Vulkan layer that reports the container's GPU memory budget to the game: the budget variables, then the same edit of the
 * layer path variables the layer's own helper makes (`LinuxGpuMemory.apply`), through a live view of the environment.
 */
class GpuMemoryLayerStep : FexStep() {
    override fun plan(i: FexBionicInputs, plan: LaunchPlanBuilder) {
        val env = plan.environmentView()
        env[LinuxGpuMemory.ENV] = i.gpuMemory.megabytes
        env["SKY_GPU_MEMORY_LAYER_ROOT"] = i.gpuMemory.layerRoot
        i.gpuMemory.script?.let { env["SKY_GPU_MEMORY_SCRIPT"] = it }
        env["SKY_GPU_MEMORY_VARIANT"] = "bionic"
        LinuxGpuMemory.apply(env, true, true)
    }
}

// ---- COMMAND ---------------------------------------------------------------------------------------------------------------

/** FEX's configuration file: the template's own settings, the folders of this session, and the program's environment. */
class FexConfigFileStep : FexStep() {
    override fun plan(i: FexBionicInputs, plan: LaunchPlanBuilder) {
        val config = JSONObject(i.configJson)
        val settings = config.getJSONObject("Config")
        settings.put("RootFS", i.rootfsDir)
        settings.put("ThunkHostLibs", i.directory)
        settings.put("ThunkGuestLibs", i.guestThunksDir)
        val entries = JSONArray()
        for ((key, value) in plan.childEnvironmentSnapshot()) entries.put("$key=$value")
        settings.put("Env", entries)
        plan.addEffect(PlanEffect.WriteFile(configFile(i), config.toString()))
    }
}

/**
 * The thunk selection: a Steam game's from its launch files, a direct launch's from its FEX configuration. Both lack it when the
 * container turned FEX's thunks off, but this route draws only through the Vulkan thunk, so that one stays on.
 */
class FexThunkConfigFileStep : FexStep() {
    override fun plan(i: FexBionicInputs, plan: LaunchPlanBuilder) {
        var thunks: JSONObject? = JSONObject(i.configJson).optJSONObject("ThunksDB")
        if (i.appId != null && i.steamThunksJson != null) thunks = JSONObject(i.steamThunksJson).optJSONObject("ThunksDB")
        if (thunks == null) thunks = JSONObject("{\"Vulkan\": 1, \"GL\": 0, \"drm\": 0, \"asound\": 0, \"WaylandClient\": 0, \"cuda\": 0}")
        plan.addEffect(PlanEffect.WriteFile(thunkConfigFile(i), JSONObject().put("ThunksDB", thunks).toString()))
    }
}

/** Pins the process to the container's CPU cores with `taskset`; a list that selects no core fails the launch. */
class CpuAffinityCommandStep : FexStep() {
    override fun plan(i: FexBionicInputs, plan: LaunchPlanBuilder) {
        val cores = i.cpuList
        if (cores == null || cores.isEmpty()) return
        val mask = CpuAffinity.mask(cores)
        if (mask == 0) throw IOException("Android FEX CPU affinity selects no cores")
        plan.addArgument("/system/bin/taskset")
        plan.addArgument(Integer.toHexString(mask))
    }
}

/** The command: the launch parent, FEX, the program and its arguments. */
class ProgramCommandStep : FexStep() {
    override fun plan(i: FexBionicInputs, plan: LaunchPlanBuilder) {
        plan.addArgument(i.launchParent)
        plan.addArgument(i.fexBinary)
        plan.addArgument(i.executable)
        for (argument in i.arguments) plan.addArgument(argument)
    }
}

// ---- SESSION_START ---------------------------------------------------------------------------------------------------------

/**
 * Declares the FEX server this session needs. Nothing here starts it: the launcher component reads the plan's mode and starts
 * the foreground server with the session's environment (`LinuxFexBionicSession.startServer`).
 */
class FexServerHookStep : FexStep() {
    override fun plan(i: FexBionicInputs, plan: LaunchPlanBuilder) {
        plan.addHook("fex-server", "foreground FEXServer (--persistent 15) next to " + i.fexBinary + ", ready when its socket accepts, started by the launcher")
    }
}
