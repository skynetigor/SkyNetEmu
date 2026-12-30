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

/** The `KEY=value` lines of a development environment file on shared storage (`Winlator/linux-bionic.env`, `fex-host.env`). */
object DebugEnvironmentFile {
    /** Lines with a name before the first `=` and no leading `#`; name and value are trimmed. */
    @JvmStatic
    fun entries(text: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        for (line in text.split("\n")) {
            val eq = line.indexOf('=')
            if (eq > 0 && !line.startsWith("#")) out.add(line.substring(0, eq).trim() to line.substring(eq + 1).trim())
        }
        return out
    }
}

/** Splits `KEY=value` text at the first `=`; null when there is no name (the old builders skip such entries). */
internal fun splitEntry(entry: String): Pair<String, String>? {
    val eq = entry.indexOf('=')
    return if (eq <= 0) null else entry.substring(0, eq) to entry.substring(eq + 1)
}

/**
 * Plans a direct launch of an x86-64 program through the Box64 built for Android's own C library (inventory variant L4): composes the
 * steps, runs them in the order of their phase and returns the [LaunchPlan] (command, environment, working directory, file effects and
 * hooks, each with the step that wrote it). Pure: it reads nothing from the device and writes nothing; `PlanExecutor` performs the
 * effects, `com.winlator.cmod.linux.LinuxBox64BionicDirect` is the edge.
 */
object Box64BionicPlanner {
    const val EXECUTION_MODE = "bionic"

    private fun step(id: String, phase: LaunchPhase, order: Int, step: LaunchStep) =
        Contribution(PluginId(id), Extension.LaunchContribution(phase, order, step, critical = true))

    private fun boxed(block: (Box64BionicInputs, LaunchPlanBuilder) -> Unit) = LaunchStep { context, plan ->
        block((context as Box64Context).inputs, plan)
    }

    /** The steps of the plan (the run order is by phase and order). Some steps are the shared ones of the Android-libc sessions. */
    @JvmStatic
    fun contributions(i: Box64BionicInputs): List<Contribution> = listOf(
        step("bionic-mode", LaunchPhase.RESOLVE, 0, boxed { inputs, plan -> ModeAndDirectoryStep.plan(inputs, plan) }),

        step("nogl-links", LaunchPhase.PREPARE_FILES, 0, boxed { inputs, plan -> NoOpenGlLinksStep.plan(inputs, plan) }),
        step("dynacache-directory", LaunchPhase.PREPARE_FILES, 10, boxed { inputs, plan -> plan.addEffect(PlanEffect.BestEffort(PlanEffect.CreateDirectory(DynaCache.path(inputs.filesDir)))) }),
        step("x86-libs-links", LaunchPhase.PREPARE_FILES, 20, boxed { inputs, plan -> X86LibsStep.plan(inputs, plan) }),
        step("cef-resource-links", LaunchPhase.PREPARE_FILES, 30, boxed { inputs, plan -> CefLinksStep.plan(inputs, plan) }),

        step(NativeEnvironment.STEP_ID, LaunchPhase.ENVIRONMENT, 0, NativeEnvironmentStep(i.native)),
        step("lsfg-host-renderer", LaunchPhase.ENVIRONMENT, 10, com.skynetemu.app.features.FrameGenerationFeatures.hostStep(com.skynetemu.app.features.LinuxFrameGenRuntime.BOX64_BIONIC, i.lsfg)),
        step("platform-tls-library-path", LaunchPhase.ENVIRONMENT, 20, boxed { inputs, plan -> PlatformTlsLibraryPathStep.plan(inputs.platformTls, plan) }),
        step("box64-session-env", LaunchPhase.ENVIRONMENT, 30, boxed { inputs, plan -> SessionEnvironmentStep.plan(inputs, plan) }),
        step("gpu-memory-layer", LaunchPhase.ENVIRONMENT, 40, GpuMemoryReconcileStep(i.gpuMemory)),
        step("alsa-pulse-env", LaunchPhase.ENVIRONMENT, 50, boxed { inputs, plan -> AlsaPulseEnvironmentStep.plan(inputs, plan) }),
        step("box64-paths-env", LaunchPhase.ENVIRONMENT, 60, boxed { inputs, plan -> Box64PathsStep.plan(inputs, plan) }),
        step("debug-environment-file", LaunchPhase.ENVIRONMENT, 70, boxed { inputs, plan -> DebugEnvironmentStep.plan(inputs.debugEnvironment, plan) }),
        step("shortcut-environment", LaunchPhase.ENVIRONMENT, 80, boxed { inputs, plan -> ShortcutEnvironmentStep.plan(inputs, plan) }),

        step("bionic-command", LaunchPhase.COMMAND, 0, boxed { inputs, plan -> CommandStep.plan(inputs, plan) }),
        step("launch-dump", LaunchPhase.COMMAND, 10, boxed { inputs, plan ->
            LaunchDumpStep.plan(File(inputs.externalStorage, "Winlator/logs/linux-bionic-launch.txt").path, plan)
        }),
    )

    @JvmStatic
    @JvmOverloads
    fun plan(inputs: Box64BionicInputs, extra: List<Contribution> = emptyList()): LaunchPlan =
        LaunchPlanBuilder().runContributions(Box64Context(inputs), contributions(inputs) + extra).build()
}

/** The context the L4 steps run in: the one input object. */
class Box64Context(val inputs: Box64BionicInputs) : LaunchContext {
    override val settings = NoSettingsContext.settings
}

internal object DynaCache {
    /** Box64's translated-code cache: a folder of its own (the glibc Box64's cache is not this one's). */
    fun path(filesDir: String): String = File(File(filesDir, "linux-bionic"), "dynacache").path
}

// ---- RESOLVE -----------------------------------------------------------------------------------------------------------

/** The session kind the launcher reads (`bionic`) and the program's own folder as the working directory. */
internal object ModeAndDirectoryStep {
    fun plan(i: Box64BionicInputs, plan: LaunchPlanBuilder) {
        plan.setMode(Box64BionicPlanner.EXECUTION_MODE)
        File(i.hostProgram).parentFile?.let { plan.setWorkingDirectory(it.path) }
    }
}

// ---- PREPARE_FILES -------------------------------------------------------------------------------------------------------

/**
 * Embedded Chromium's gtk and epoxy look for OpenGL, which the root filesystem's Mesa cannot give on Android: a library that says "no
 * OpenGL" stands in under these names. Links that exist already are left alone; failures to make a link are tolerated.
 */
internal object NoOpenGlLinksStep {
    val NAMES = listOf("libGL.so.1", "libGLX.so.0", "libGLX.so.1", "libEGL.so.1", "libGLESv2.so.2", "libGLdispatch.so.0", "libOpenGL.so.0", "libGLX_indirect.so.0")

    fun folder(filesDir: String): String = File(File(filesDir, "linux-bionic"), "nogl").path

    fun plan(i: Box64BionicInputs, plan: LaunchPlanBuilder) {
        val library = i.noGlLibrary ?: return
        val folder = folder(i.filesDir)
        plan.addEffect(PlanEffect.BestEffort(PlanEffect.CreateDirectory(folder)))
        for (name in NAMES) {
            if (name in i.noGlExisting) continue
            val link = File(folder, name).path
            plan.addEffect(PlanEffect.BestEffort(PlanEffect.CreateSymlink(link, library), "Cannot link $link"))
        }
    }
}

/**
 * The root filesystem's x86-64 libraries without the ones that cannot work on Android (OpenGL, Mesa's drivers, LLVM): a folder of links to
 * the rest, rebuilt only when the listing changed (a marker names the listing it was made for).
 */
internal object X86LibsStep {
    val SKIP = listOf("libGL", "libEGL", "libOpenGL", "libgallium", "libLLVM", "libdrm", "libvulkan", "libglapi")

    fun folder(filesDir: String): String = File(File(filesDir, "linux-bionic"), "x86libs").path

    /** The library folder the program is given: the folder of links, or the root filesystem's own when it cannot be listed. */
    fun libraryPath(i: Box64BionicInputs): String? {
        val x = i.x86Libs ?: return null
        return if (x.names == null) x.libDir else folder(i.filesDir)
    }

    fun plan(i: Box64BionicInputs, plan: LaunchPlanBuilder) {
        val x = i.x86Libs ?: return
        val names = x.names ?: return
        val out = folder(i.filesDir)
        val marker = ".done-" + names.size + "-" + x.lastModified + "-" + SKIP.joinToString(",").hashCode()
        if (marker in x.existingLinkFolderEntries) return
        plan.addEffect(PlanEffect.BestEffort(PlanEffect.DeleteTree(out)))
        plan.addEffect(PlanEffect.BestEffort(PlanEffect.CreateDirectory(out)))
        for (name in names) {
            if (SKIP.any { name.startsWith(it) }) continue
            plan.addEffect(PlanEffect.BestEffort(PlanEffect.CreateSymlink(File(out, name).path, File(x.libDir, name).path)))
        }
        plan.addEffect(PlanEffect.BestEffort(PlanEffect.WriteFile(File(out, marker).path, "")))
    }
}

/**
 * A game with an embedded Chromium looks for icudtl.dat and its .pak files one folder above the program's, where the depot has none:
 * relative links (so they also hold inside the runtime) stand in for them.
 */
internal object CefLinksStep {
    val NAMES = listOf("icudtl.dat", "resources.pak", "chrome_100_percent.pak", "chrome_200_percent.pak", "snapshot_blob.bin", "v8_context_snapshot.bin")

    fun plan(i: Box64BionicInputs, plan: LaunchPlanBuilder) {
        val programDir = File(i.hostProgram).parentFile ?: return
        val gameDir = programDir.parentFile ?: return
        if (!i.programHasLibcef) return
        for (name in NAMES) {
            if (name !in i.cefProgramFiles || name in i.cefGameFolderExisting) continue
            val link = File(gameDir, name).path
            plan.addEffect(PlanEffect.BestEffort(PlanEffect.CreateSymlink(link, programDir.name + "/" + name), "Cannot link $link"))
        }
    }
}

// ---- ENVIRONMENT ---------------------------------------------------------------------------------------------------------

/** The imagefs's OpenSSL would shadow the platform's libcrypto/libssl for the host Vulkan loader: the links' folder goes first. */
object PlatformTlsLibraryPathStep {
    @JvmStatic
    fun plan(platformTls: String?, plan: LaunchPlanBuilder) {
        if (platformTls == null) return
        plan.overrideEnv("LD_LIBRARY_PATH", platformTls + ":" + (plan.env("LD_LIBRARY_PATH") ?: ""))
    }
}

/**
 * What the glibc session decided for the program that reaches Box64: its settings (BOX64_*), the shims it preloads, the game's own
 * variables (a fixed list of prefixes). BOX64_LD_PRELOAD is split and re-joined without empty parts.
 */
internal object SessionEnvironmentStep {
    private fun passes(key: String): Boolean =
        key.startsWith("BOX64_") || key.startsWith("SKY_") && !key.startsWith("SKY_FEX") && key != "SKY_X86_EMULATOR" && key != "SKY_X86_32_EMULATOR" &&
            key != "SKY_ROOT" && key != "SKY_PATHMAP" && key != "SKY_LIBPATH" && key != "SKY_LOADER" && key != "SKY_SELF" ||
            key == "TZ" || key.startsWith("SDL_") || key.startsWith("GDK_") || key.startsWith("QT_QPA") || key.startsWith("TU_") || key.startsWith("MESA_")

    /** The program's own BOX64_LD_LIBRARY_PATH (the last one the session gave), "" when none. */
    fun programLibraries(i: Box64BionicInputs): String {
        var libs = ""
        for (entry in i.guestEnv) {
            val (key, raw) = splitEntry(entry) ?: continue
            if (key == "BOX64_LD_LIBRARY_PATH") libs = raw.replace("/root", i.home)
        }
        return libs
    }

    fun plan(i: Box64BionicInputs, plan: LaunchPlanBuilder) {
        for (entry in i.guestEnv) {
            val (key, raw) = splitEntry(entry) ?: continue
            val value = raw.replace("/root", i.home)
            if (key == "BOX64_LD_LIBRARY_PATH") continue
            if (key == "BOX64_LD_PRELOAD") {
                // libskyshim_x64 stays: it answers the evdev ioctls on the app's gamepad files
                plan.overrideEnv(key, value.split(":").filter { it.isNotEmpty() }.joinToString(":"))
            } else if (passes(key)) {
                plan.overrideEnv(key, value)
            }
        }
    }
}

/** Audio goes through PulseAudio (the glibc session's ALSA aserver configuration made FMOD play with artifacts). */
internal object AlsaPulseEnvironmentStep {
    fun plan(i: Box64BionicInputs, plan: LaunchPlanBuilder) {
        val alsa = i.alsa ?: return
        plan.overrideEnv("ALSA_CONFIG_PATH", alsa.configPath)
        plan.overrideEnv("ALSA_PLUGIN_DIR", alsa.pluginDir)
    }
}

/** Box64's own settings: where the program's libraries are, no banner, its translated-code cache, the emulated glib/gtk names, shared memory. */
internal object Box64PathsStep {
    const val EMULATED_LIBS = "libglib-2.0.so.0:libgobject-2.0.so.0:libgio-2.0.so.0:libgmodule-2.0.so.0:libgthread-2.0.so.0:libpango-1.0.so.0:libpangocairo-1.0.so.0" +
        ":libpangoft2-1.0.so.0:libcairo.so.2:libcairo-gobject.so.2:libgdk_pixbuf-2.0.so.0:libgtk-3.so.0:libgdk-3.so.0:libatk-1.0.so.0:libatk-bridge-2.0.so.0:libpixman-1.so.0:libxcb-render.so.0"

    fun plan(i: Box64BionicInputs, plan: LaunchPlanBuilder) {
        val noGl = NoOpenGlLinksStep.folder(i.filesDir)
        val libs = SessionEnvironmentStep.programLibraries(i)
        val path = StringBuilder(noGl)
        if (libs.isNotEmpty()) path.append(':').append(libs)
        X86LibsStep.libraryPath(i)?.let { path.append(if (path.isNotEmpty()) ":" else "").append(it) }
        val programDir = File(i.hostProgram).parentFile
        path.append(if (path.isNotEmpty()) ":" else "").append(programDir?.path)
        plan.overrideEnv("BOX64_LD_LIBRARY_PATH", path.toString())
        plan.overrideEnv("BOX64_ALLOWMISSINGLIBS", "1")
        plan.overrideEnv("BOX64_NOBANNER", "1")
        plan.overrideEnv("BOX64_DYNACACHE_FOLDER", DynaCache.path(i.filesDir))
        plan.overrideEnv("BOX64_EMULATED_LIBS", EMULATED_LIBS)
        plan.overrideEnv("BOX64_SHM_DIR", i.sessionShmDir)
    }
}

/** Debugging: KEY=value lines of `Winlator/linux-bionic.env` (BOX64_LOG, SKY_BIONIC_PIPE, ...) are added to the environment, in every build. */
object DebugEnvironmentStep {
    @JvmStatic
    fun plan(text: String?, plan: LaunchPlanBuilder) {
        if (text == null) return
        for ((key, value) in DebugEnvironmentFile.entries(text)) plan.overrideEnv(key, value)
    }
}

/** The profile's and shortcut's explicit variables override the runtime defaults and the diagnostic file. */
internal object ShortcutEnvironmentStep {
    fun plan(i: Box64BionicInputs, plan: LaunchPlanBuilder) {
        for (entry in i.commandEnv) {
            val (key, raw) = splitEntry(entry) ?: continue
            plan.overrideEnv(key, raw.replace("/root", i.home))
        }
    }
}

// ---- COMMAND ---------------------------------------------------------------------------------------------------------------

/** The command: the launch parent, Box64, the program and its arguments; a debugging pipe (`SKY_BIONIC_PIPE`) wraps it in a shell. */
internal object CommandStep {
    fun plan(i: Box64BionicInputs, plan: LaunchPlanBuilder) {
        val pipe = plan.env("SKY_BIONIC_PIPE")
        if (pipe != null && pipe.isNotEmpty()) {
            plan.addArgument("/system/bin/sh")
            plan.addArgument("-c")
            plan.addArgument("\"\$@\" 2>&1 | $pipe; echo \"piped\" >&2")
            plan.addArgument("sh")
        }
        plan.addArgument(i.launchParent)
        plan.addArgument(i.box64)
        plan.addArgument(i.hostProgram)
        for (argument in i.arguments) plan.addArgument(argument.replace("/root", i.home))
    }
}

/** The whole command and environment in a file, to run the launch by hand (the log lines of the process helper are cut short). */
object LaunchDumpStep {
    @JvmStatic
    fun plan(path: String, plan: LaunchPlanBuilder) {
        val dump = StringBuilder()
        for (word in plan.argumentsSnapshot()) dump.append("ARG ").append(word).append('\n')
        for ((key, value) in plan.environmentSnapshot()) dump.append("ENV ").append(key).append('=').append(value).append('\n')
        plan.addEffect(PlanEffect.BestEffort(PlanEffect.WriteFile(path, dump.toString())))
    }
}
