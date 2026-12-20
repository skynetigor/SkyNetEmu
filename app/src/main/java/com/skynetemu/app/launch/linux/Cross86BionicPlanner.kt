package com.skynetemu.app.launch.linux

import com.skynetemu.app.games.GameAdapters
import com.skynetemu.core.api.Contribution
import com.skynetemu.core.api.CpuAffinity
import com.skynetemu.core.api.Extension
import com.skynetemu.core.api.LaunchContext
import com.skynetemu.core.api.LaunchPhase
import com.skynetemu.core.api.LaunchPlan
import com.skynetemu.core.api.LaunchPlanBuilder
import com.skynetemu.core.api.LaunchStep
import com.skynetemu.core.api.PlanEffect
import com.skynetemu.core.api.PluginId
import com.skynetemu.core.api.SettingsResolver
import com.skynetemu.core.api.SettingsView
import java.io.File
import java.io.IOException
import java.util.Locale

/**
 * Plans a direct launch of an x86-64 program through Cross86 on Android's own C library: composes the steps, runs them in the order of
 * their phase and returns the [LaunchPlan] (command, environment, working directory and file effects, each with the step that wrote it).
 * Pure: nothing is read from the device and nothing is written; `PlanExecutor` performs the effects and
 * `com.winlator.cmod.linux.LinuxCross86BionicDirect` is the edge.
 *
 * Unlike FEX there is no server and no configuration file: the loader is the one process. The plan's environment is the program's
 * environment; the guest preload list travels as a word of the command (the Android launch parent must not try to load x86-64 libraries).
 */
object Cross86BionicPlanner {
    /** The session kind the launcher reads (it starts the Venus server for it). */
    const val EXECUTION_MODE = "cross86_bionic"

    private fun step(id: String, phase: LaunchPhase, order: Int, step: LaunchStep) =
        Contribution(PluginId(id), Extension.LaunchContribution(phase, order, step, critical = true))

    private fun over(block: (Cross86BionicInputs, LaunchPlanBuilder) -> Unit) = LaunchStep { context, plan ->
        block((context as Cross86Context).inputs, plan)
    }

    @JvmStatic
    fun contributions(): List<Contribution> = listOf(
        step("cross86-mode", LaunchPhase.RESOLVE, 0, over { _, plan -> plan.setMode(EXECUTION_MODE) }),
        step("cross86-working-directory", LaunchPhase.RESOLVE, 10, over { i, plan ->
            WorkingDirectory.resolve(i.executable, i.gameRoot, i.resolvedGameRoot, i.existingDirectories)?.let { plan.setWorkingDirectory(it) }
        }),

        step("cross86-directories", LaunchPhase.PREPARE_FILES, 0, over { i, plan ->
            plan.addEffect(PlanEffect.CreateDirectory(File(i.rootfsDir, "dev/shm").path))
            plan.addEffect(PlanEffect.CreateDirectory(i.directory))
        }),
        step("cross86-platform-tls", LaunchPhase.PREPARE_FILES, 10, over { i, plan ->
            val links = Cross86Venus.platformTlsDirectory(i)
            plan.addEffect(PlanEffect.CreateDirectory(links))
            for (name in listOf("libcrypto.so", "libssl.so")) plan.addEffect(PlanEffect.EnsureSymlink(File(links, name).path, "/system/lib64/$name"))
        }),
        step("cross86-audio-config", LaunchPhase.PREPARE_FILES, 20, over { i, plan ->
            plan.addEffect(PlanEffect.WriteFile(alsaConfig(i), "pcm.!default { type pulse }\nctl.!default { type pulse }\n"))
        }),

        step("cross86-guest-env", LaunchPhase.ENVIRONMENT, 0, over { i, plan ->
            for ((name, value) in i.guestEnv) if (Cross86Environment.passes(name)) plan.setEnv(name, value)
        }),
        step("cross86-home-env", LaunchPhase.ENVIRONMENT, 10, over { i, plan ->
            plan.overrideEnv("HOME", i.home)
            plan.overrideEnv("XDG_DATA_HOME", File(i.home, ".local/share").path)
            plan.overrideEnv("XDG_CONFIG_HOME", File(i.home, ".config").path)
            plan.overrideEnv("XDG_CACHE_HOME", File(i.home, ".cache").path)
            plan.overrideEnv("LD_LIBRARY_PATH", i.libraries)
        }),
        step("cross86-display-paths", LaunchPhase.ENVIRONMENT, 20, over { i, plan ->
            val tmp = File(i.imageFsRoot, "usr/tmp").path
            val shm = File(i.rootfsDir, "dev/shm").path
            plan.overrideEnv("XDG_RUNTIME_DIR", tmp)
            plan.overrideEnv("BL_SYSV_DIR", File(i.filesDir, "linux-session/shm/wnsysv").path)
            plan.overrideEnv("SKY_DIRECT_X11", File(tmp, ".X11-unix").path)
            plan.overrideEnv("SKY_PATHMAP_TMP", tmp)
            plan.overrideEnv("SKY_PATHMAP_SHM", shm)
            plan.overrideEnv("SKY_DIRECT_TMP", tmp)
            plan.overrideEnv("SKY_DIRECT_HOME", i.home)
            plan.overrideEnv("SKY_DIRECT_SHM", shm)
        }),
        step("cross86-audio-env", LaunchPhase.ENVIRONMENT, 30, over { i, plan ->
            plan.overrideEnv("PULSE_SERVER", i.hostBaseEnv["PULSE_SERVER"] ?: "")
            if (plan.env("ALSA_CONFIG_PATH") == null) plan.setEnv("ALSA_CONFIG_PATH", alsaConfig(i))
            if (plan.env("ALSA_PLUGIN_DIR") == null) plan.setEnv("ALSA_PLUGIN_DIR", "/usr/lib/x86_64-linux-gnu/alsa-lib")
        }),
        step("cross86-venus-env", LaunchPhase.ENVIRONMENT, 40, over { i, plan ->
            // MESA_VK_WSI_DEBUG is a default (software present unless the shortcut's Vulkan present is native); a value the session already carries (a developer's env file) wins
            for ((name, value) in Cross86Venus.guestEnvironment(i)) if (name != "MESA_VK_WSI_DEBUG" || !i.guestEnv.containsKey(name)) plan.overrideEnv(name, value)
            plan.unsetEnv("VK_DRIVER_FILES")
        }),
        step("cross86-rootfs-env", LaunchPhase.ENVIRONMENT, 50, over { i, plan -> plan.overrideEnv("CROSS86_ROOTFS", i.rootfsDir) }),
        // The preset of the container or shortcut; a CROSS86_PRESET the session already carries (a developer's env file) wins.
        step("cross86-preset-env", LaunchPhase.ENVIRONMENT, 55, over { i, plan ->
            if (i.preset.isNotEmpty() && !i.guestEnv.containsKey("CROSS86_PRESET")) plan.overrideEnv("CROSS86_PRESET", i.preset)
        }),

        step("cross86-cpu-affinity", LaunchPhase.COMMAND, 0, over { i, plan ->
            val cores = i.cpuList
            if (cores != null && cores.isNotEmpty()) {
                val mask = CpuAffinity.mask(cores)
                if (mask == 0) throw IOException("Cross86 CPU affinity selects no cores")
                plan.addArgument("/system/bin/taskset")
                plan.addArgument(Integer.toHexString(mask))
            }
        }),
        step("cross86-command", LaunchPhase.COMMAND, 10, over { i, plan ->
            plan.addArgument(i.launchParent)
            // The shims are x86-64 libraries: only the loader's program may see them, not the Android launch parent.
            plan.addArgument("/system/bin/env")
            plan.addArgument("LD_PRELOAD=" + i.guestShims.joinToString(":"))
            plan.addArgument(i.loader)
            plan.addArgument(i.executable)
            for (argument in i.arguments) plan.addArgument(argument)
        }),
    )

    fun alsaConfig(i: Cross86BionicInputs): String = File(i.directory, "alsa-pulse.conf").path

    @JvmStatic
    @JvmOverloads
    fun plan(inputs: Cross86BionicInputs, extra: List<Contribution> = emptyList()): LaunchPlan =
        LaunchPlanBuilder().runContributions(Cross86Context(inputs), contributions() + extra).build()
}

/** The context the Cross86 steps run in: the one input object. */
class Cross86Context(val inputs: Cross86BionicInputs) : LaunchContext {
    override val settings: SettingsView = SettingsResolver(emptyList())
}

/** Which of the session's variables reach the program. The other emulators' own settings and the thunk driver's variables do not. */
object Cross86Environment {
    private val DROPPED_PREFIXES = listOf("FEX_", "BOX64_", "SKY_FEX", "VK_")
    private val DROPPED = setOf("SKY_X86_EMULATOR", "SKY_X86_32_EMULATOR", "LD_PRELOAD", "SKY_VENUS_PROBE_RUNNER")

    @JvmStatic
    fun passes(name: String): Boolean = name !in DROPPED && DROPPED_PREFIXES.none { name.startsWith(it) }
}

/** The one place the working directory of a program is chosen (shared by the emulators' plans). */
object WorkingDirectory {
    /**
     * The program's own folder, except for the game whose data lives one folder up (or at the container's game root): it runs there. A game root
     * that is not a folder fails the launch before anything is written.
     */
    @JvmStatic
    fun resolve(executable: String, gameRoot: String, resolvedGameRoot: String?, existingDirectories: Set<String>): String? {
        val file = File(executable)
        val folder = file.parentFile
        var directory: File? = folder
        val adapter = GameAdapters.forLinuxProgram(executable)
        if (adapter != null && adapter.runsFromGameRoot(file)) {
            directory = if (gameRoot.isEmpty()) folder?.parentFile else resolvedGameRoot?.let { File(it) }
            if (directory == null || directory.path !in existingDirectories) throw IOException(adapter.gameRootUnavailable(gameRoot))
        }
        return directory?.path
    }
}

/**
 * Vulkan for a program under Cross86: Mesa's Venus driver in the root filesystem sends the calls over a socket to a server the app runs
 * on the phone's own driver (the Turnip wrapper on Adreno, the system driver elsewhere).
 */
object Cross86Venus {
    fun platformTlsDirectory(i: Cross86BionicInputs): String = File(i.directory, "platform-tls").path

    /** The variables that point the program's Vulkan loader at Venus. */
    @JvmStatic
    fun guestEnvironment(i: Cross86BionicInputs): Map<String, String> = linkedMapOf<String, String>(
        "VK_ICD_FILENAMES" to i.venusIcd,
        "VN_DEBUG" to "vtest",
        "VTEST_SOCKET_NAME" to i.venusSocket,
    ).also { if (!i.nativePresent) it["MESA_VK_WSI_DEBUG"] = "sw" }

    /**
     * The environment of the Venus server: the Android-libc base environment (driver, wrapper and library path), the platform TLS links first
     * on the library path (the image's OpenSSL would shadow the platform's), the server's own library folder last, and the program's Turnip,
     * Mesa and driconf variables, as the FEX host process gets them.
     */
    @JvmStatic
    fun hostEnvironment(i: Cross86BionicInputs): Map<String, String> {
        val env = LinkedHashMap(i.hostBaseEnv)
        env["LD_LIBRARY_PATH"] = platformTlsDirectory(i) + ":" + (env["LD_LIBRARY_PATH"] ?: "") + ":" + i.nativeLibDir
        env.remove("LD_PRELOAD")
        for ((key, value) in i.guestEnv) {
            if (key.startsWith("TU_") || key.startsWith("MESA_") || key == key.lowercase(Locale.ROOT)) env[key] = value
        }
        env["RENDER_SERVER_EXEC_PATH"] = File(i.nativeLibDir, "libvirgl_render_server.so").path
        env["TMPDIR"] = i.cacheDir
        return env
    }
}
