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
import org.json.JSONException
import org.json.JSONObject

/*
 * Inventory variant L8, the Steam client and its games: what the session of the Steam client needs besides the proot session itself
 * (which `ProotSessionPlanner` plans). Three plans, all pure:
 *  - [SteamClientPlanner]: the command of the client's session (a shell script, the client's marker, the game to start);
 *  - [SteamGameFilesPlanner.launchOptions]: the launch options file of a game (`~/.skynet/steam-emulator/<appId>.launch`);
 *  - [SteamGameFilesPlanner.emulatorEnvironment]: the emulator files of a game (`<appId>.env`, the FEX configuration and thunk files).
 * The edge (`com.winlator.cmod.linux.LinuxSteamFiles` and `LinuxSession`) reads the facts and lets `PlanExecutor` write the files.
 */

private fun steamStep(id: String, phase: LaunchPhase, order: Int, step: LaunchStep) =
    Contribution(PluginId(id), Extension.LaunchContribution(phase, order, step, critical = true))

/** A context for the Steam planners: their steps close over their facts and consult no settings. */
private object SteamContext : LaunchContext {
    override val settings = NoSettingsContext.settings
}

/** What the command of the Steam client's session depends on. */
data class SteamClientInputs(
    /** The game to start once the client is up; empty for just the client. */
    val appId: String,
    /** Start the client without its window and web helper when a login is remembered (only for a game). */
    val minimal: Boolean,
    /** Open Big Picture (the client alone; a game start never does). */
    val bigPicture: Boolean,
    /**
     * The game's program as the guest names it, when the game starts without the Steam client: the session runs the app's compatibility launcher on
     * it (the way the client would have) and starts no client. Null: the client starts the game.
     */
    val program: String? = null,
    /**
     * With [program]: the app's own Steam host (a small program that signs the account in with Valve's client library) runs beside the game instead of the
     * client, and [offline] starts it without going online. The game starts through the same compatibility launcher.
     */
    val host: Boolean = false,
    val offline: Boolean = false,
)

/**
 * Plans the command of the Steam client's session: `/bin/bash -c <script> bannerlator-steam <appId> <minimal> <bigPicture>`. The script is
 * the runtime's arm64 Steam client on the container's own display; see [SteamClientScript].
 */
object SteamClientPlanner {
    /** The word after the script: what tells the session builders that the session runs the Steam client. */
    const val MARKER = "bannerlator-steam"

    /** The word after the third flag that says the game starts without the client; the game's program follows it. */
    const val NO_CLIENT = "--no-client"

    /** The word that says the app's Steam host runs beside the game (the program follows it, then `--offline` when the host starts offline). */
    const val HOST = "--host"

    @JvmStatic
    fun contributions(i: SteamClientInputs): List<Contribution> = listOf(
        steamStep("steam-client-command", LaunchPhase.COMMAND, 0) { _, plan ->
            plan.addArgument("/bin/bash")
            plan.addArgument("-c")
            plan.addArgument(SteamClientScript.TEXT)
            plan.addArgument(MARKER)
            plan.addArgument(i.appId)
            plan.addArgument(if (i.minimal) "1" else "0")
            plan.addArgument(if (i.bigPicture) "1" else "0")
            if (i.program != null) {
                plan.addArgument(if (i.host) HOST else NO_CLIENT)
                plan.addArgument(i.program)
                if (i.host && i.offline) plan.addArgument("--offline")
            }
        },
    )

    @JvmStatic
    fun plan(inputs: SteamClientInputs): LaunchPlan = LaunchPlanBuilder().runContributions(SteamContext, contributions(inputs)).build()

    /** The command words of [plan]. */
    @JvmStatic
    fun command(appId: String, minimal: Boolean, bigPicture: Boolean): Array<String> =
        plan(SteamClientInputs(appId, minimal, bigPicture)).arguments.toTypedArray()

    /** The command of a session that runs [program] of the game [appId] through the compatibility launcher beside the app's Steam host, with no Steam client. */
    @JvmStatic
    fun commandWithHost(appId: String, program: String, offline: Boolean): Array<String> =
        plan(SteamClientInputs(appId, minimal = false, bigPicture = false, program = program, host = true, offline = offline)).arguments.toTypedArray()

    /** The command of a session that runs [program] of the game [appId] through the compatibility launcher, with no Steam client. */
    @JvmStatic
    fun commandWithoutClient(appId: String, program: String): Array<String> =
        plan(SteamClientInputs(appId, minimal = false, bigPicture = false, program = program)).arguments.toTypedArray()
}

/** The launch options of a Steam game's shortcut, as the shortcut's settings give them (already merged with the game's profile). */
data class SteamLaunchOptionsFacts(
    val appId: String,
    /** The container's Linux home folder. */
    val home: String,
    val env: Map<String, String>,
    val wrapper: List<String>,
    val args: List<String>,
)

/** What the emulator files of one Steam game depend on. */
data class SteamEmulatorEnvFacts(
    val appId: String,
    val home: String,
    /** The guest environment (`KEY=value`) of the session the game runs in (or one `SKY_GAME_SETUP_ERROR` entry). */
    val guestEnv: List<String>,
    /** The container asks for the game's own GPU policy (Turnip debug flags are reapplied, not inherited). */
    val isolateGameGpu: Boolean,
    /** The text of `~/.config/fex-emu/Config.json`, or null when there is no such file. */
    val fexConfig: String?,
    /** `~/.config/fex-emu/ThunkConfig32.json` exists. */
    val thunks32Exists: Boolean,
)

object SteamGameFilesPlanner {
    /** Writer ids; the edge words a failed file effect by the step that asked for it. */
    const val LAUNCH_OPTIONS_STEP = "steam-launch-options-file"
    const val THUNKS64_STEP = "steam-fex-thunks64-file"
    const val FEX_CONFIG_STEP = "steam-fex-config-file"
    const val THUNKS32_STEP = "steam-fex-thunks32-file"
    const val ENV_STEP = "steam-emulator-env-file"

    /** The folder the registered compatibility tool and the game launcher read: `~/.skynet/steam-emulator`. */
    private fun folder(home: String) = java.io.File(home, ".skynet/steam-emulator")

    private fun shellWord(word: String) = "'" + word.replace("'", "'\\''") + "'"

    /** The variables the emulator setup of a game leaves for the launcher (everything else of the session is the client's own). */
    @JvmStatic
    fun isEmulatorVariable(name: String): Boolean =
        name.startsWith("BOX64_") || name.startsWith("FEX_") || name.startsWith("SKY_X86_") || name.startsWith("SKY_FEX_") ||
            name.startsWith("SKY_GPU_MEMORY_") ||
            name == "SKY_VENUS_PROBE_RUNNER" || name == "SKY_VENUS_PROBE_BINARY" ||
            name == "SKY_GAME_SETUP_ERROR" ||
            name == "VK_DRIVER_FILES" || name == "VK_ICD_FILENAMES" ||
            name == "GALLIUM_DRIVER" || name == "MESA_LOADER_DRIVER_OVERRIDE" ||
            name == "LIBGL_ALWAYS_SOFTWARE" || name == "LD_LIBRARY_PATH" ||
            name == "VN_DEBUG" || name == "VTEST_SOCKET_NAME" || name == "MESA_VK_WSI_DEBUG" ||
            name == "DROIDDECK_MALI_COMPAT" || name == "BL_VENUS" || name == "GAMESCOPE_NO_YCBCR_SAMPLERS" ||
            name == "VK_LAYER_PATH" || name == "VK_ADD_IMPLICIT_LAYER_PATH" || name == "VK_INSTANCE_LAYERS" ||
            name == "SDL_TOUCH_MOUSE_EVENTS" || name == "SDL_MOUSE_TOUCH_EVENTS" ||
            name == "SKY_LAUNCHER" || name == "SKY_MIMALLOC_STUB" || name == "TU_DEBUG"

    /** The launch options file: the variables exported, the wrapper before the game's command and the arguments after it. */
    @JvmStatic
    fun launchOptions(f: SteamLaunchOptionsFacts): LaunchPlan = LaunchPlanBuilder().runContributions(
        SteamContext,
        listOf(
            steamStep(LAUNCH_OPTIONS_STEP, LaunchPhase.PREPARE_FILES, 0) { _, plan ->
                val text = StringBuilder("unset sky_wrap sky_args\n")
                for ((key, value) in f.env) text.append("export ").append(key).append('=').append(shellWord(value)).append('\n')
                text.append("sky_wrap=(")
                for (word in f.wrapper) text.append(shellWord(word)).append(' ')
                text.append(")\nsky_args=(")
                for (word in f.args) text.append(shellWord(word)).append(' ')
                text.append(")\n")
                val dir = folder(f.home)
                // the old code ignored a folder that could not be made; the write below then fails with the message
                plan.addEffect(PlanEffect.BestEffort(PlanEffect.CreateDirectory(dir.path)))
                plan.addEffect(PlanEffect.WriteFile(java.io.File(dir, f.appId + ".launch").path, text.toString()))
            },
        ),
    ).build()

    /**
     * The emulator files of a game, in the order the old code wrote them: the 64-bit thunk selection and the FEX configuration without it
     * (both from the container's FEX configuration), the 32-bit thunk selection (a copy), then `<appId>.env` with the exports.
     * An invalid FEX configuration fails the plan (before any file is written).
     */
    @JvmStatic
    fun emulatorEnvironment(f: SteamEmulatorEnvFacts): LaunchPlan {
        val dir = folder(f.home)
        val guestDir = "/root/.skynet/steam-emulator/"
        return LaunchPlanBuilder().runContributions(
            SteamContext,
            listOf(
                steamStep("steam-emulator-folder", LaunchPhase.PREPARE_FILES, 0) { _, plan ->
                    plan.addEffect(PlanEffect.BestEffort(PlanEffect.CreateDirectory(dir.path)))
                },
                steamStep(THUNKS64_STEP, LaunchPhase.PREPARE_FILES, 10) { _, plan ->
                    val text = f.fexConfig ?: return@steamStep
                    try {
                        val config = JSONObject(text)
                        val thunkConfig = JSONObject()
                        if (config.has("ThunksDB")) thunkConfig.put("ThunksDB", config.getJSONObject("ThunksDB"))
                        plan.addEffect(PlanEffect.WriteFile(java.io.File(dir, f.appId + ".thunks64.json").path, thunkConfig.toString()))
                    } catch (e: JSONException) {
                        throw IllegalStateException("Invalid Steam FEX configuration for " + f.appId, e)
                    }
                },
                steamStep(FEX_CONFIG_STEP, LaunchPhase.PREPARE_FILES, 20) { _, plan ->
                    val text = f.fexConfig ?: return@steamStep
                    val config = JSONObject(text)
                    // Architecture-specific thunk selection belongs to FEX_THUNKCONFIG, not the app override.
                    config.remove("ThunksDB")
                    plan.addEffect(PlanEffect.WriteFile(java.io.File(dir, f.appId + ".fex.json").path, config.toString()))
                },
                steamStep(THUNKS32_STEP, LaunchPhase.PREPARE_FILES, 30) { _, plan ->
                    if (!f.thunks32Exists) return@steamStep
                    plan.addEffect(
                        PlanEffect.CopyFile(
                            java.io.File(f.home, ".config/fex-emu/ThunkConfig32.json").path,
                            java.io.File(dir, f.appId + ".thunks.json").path,
                        ),
                    )
                },
                steamStep(ENV_STEP, LaunchPhase.PREPARE_FILES, 40) { _, plan ->
                    val text = StringBuilder(
                        "unset LIBGL_ALWAYS_SOFTWARE MESA_LOADER_DRIVER_OVERRIDE GALLIUM_DRIVER VK_DRIVER_FILES VK_ICD_FILENAMES " +
                            "VN_DEBUG VTEST_SOCKET_NAME MESA_VK_WSI_DEBUG DROIDDECK_MALI_COMPAT BL_VENUS GAMESCOPE_NO_YCBCR_SAMPLERS " +
                            "VK_LAYER_PATH VK_ADD_IMPLICIT_LAYER_PATH VK_INSTANCE_LAYERS " +
                            "SKY_X86_BOX64_BUILD SKY_VENUS_PROBE_RUNNER SKY_VENUS_PROBE_BINARY\n",
                    )
                    // Steam may still carry another session's Turnip policy. Reapply this game's
                    // complete policy below rather than stripping tokens from explicit overrides.
                    if (f.isolateGameGpu) text.append("unset TU_DEBUG\n")
                    for (entry in f.guestEnv) {
                        val eq = entry.indexOf('=')
                        if (eq <= 0 || !isEmulatorVariable(entry.substring(0, eq))) continue
                        text.append("export ").append(entry, 0, eq).append("='").append(entry.substring(eq + 1).replace("'", "'\\''")).append("'\n")
                    }
                    if (f.fexConfig != null) {
                        text.append("export FEX_APP_CONFIG='").append(guestDir).append(f.appId).append(".fex.json'\n")
                        text.append("export SKY_FEX_THUNKCONFIG64='").append(guestDir).append(f.appId).append(".thunks64.json'\n")
                    }
                    if (f.thunks32Exists) text.append("export SKY_FEX_THUNKCONFIG32='").append(guestDir).append(f.appId).append(".thunks.json'\n")
                    plan.addEffect(PlanEffect.WriteFile(java.io.File(dir, f.appId + ".env").path, text.toString()))
                },
            ),
        ).build()
    }

    /** The old error text of a file effect that failed (the edge throws `IllegalStateException` with it), by the step that asked for it. */
    @JvmStatic
    fun failureText(step: String, appId: String): String? = when (step) {
        LAUNCH_OPTIONS_STEP -> "Cannot prepare Steam launch options for $appId"
        THUNKS64_STEP -> "Cannot prepare Steam 64-bit FEX thunks for $appId"
        FEX_CONFIG_STEP -> "Cannot prepare Steam FEX configuration for $appId"
        THUNKS32_STEP -> "Cannot prepare Steam FEX thunks for $appId"
        ENV_STEP -> "Cannot prepare Steam emulator for $appId"
        else -> null
    }
}
