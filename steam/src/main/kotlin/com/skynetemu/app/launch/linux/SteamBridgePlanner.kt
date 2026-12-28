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
import org.json.JSONObject
import java.io.File
import java.io.IOException

/*
 * Inventory variant L7, the direct FEX bridge for Steam games. A game's launch is three plans, all pure, chained by the edge
 * (`com.winlator.cmod.linux.LinuxDirectFexBridge`, which reads the device and runs the stage of the chosen variant in between):
 *
 *  1. [SteamBridgePlanner] (prepare): the metadata links and library folders of the game, the game's environment, the libraries and shims it
 *     preloads, and what the next stage takes as its command. Its output is what the variant's builder is given: for Box64 on bionic the guest
 *     environment and command of `Box64BionicPlanner` (L4), for FEX on bionic the program environment, shims and library path of
 *     `LinuxFexBionicPlanner` (L5), for FEX without proot the environment, FEX configuration and arguments of `NoProotPlanner` (L3).
 *  2. the variant's own planner (L4, L5 or L3), through its own edge.
 *  3. [SteamBridgeFinishPlanner]: what the bridge adds to the variant's launch (CPU affinity, the accept shim, the game's working directory,
 *     the mode, the FEX server hook).
 *
 * [SteamBridgeAttachPlanner] is the bridge's one change to the Steam client's own session (L8): its socket and the Android folders.
 */

private fun bridgeStep(id: String, phase: LaunchPhase, order: Int, step: LaunchStep) =
    Contribution(PluginId(id), Extension.LaunchContribution(phase, order, step, critical = true))

/** Which stage runs the game: the variant is chosen from the container's bionic and emulator settings (see `LinuxDirectFexBridge.variant`). */
enum class SteamBridgeVariant { BOX64_BIONIC, FEX_BIONIC, FEX_GUEST, CROSS86_BIONIC }

/** What the edge learned about one sniper-runtime library of a game. */
data class SniperLibraryFact(
    /** The library in an installed sniper runtime (the one the old code took), or null when there is none (the app's bundled copy is used). */
    val runtimeTarget: String?,
    /** What sits at the library's place in the game's font folder is a symbolic link. */
    val placeIsSymlink: Boolean,
)

/** Everything the prepare plan reads, as plain data, built once at the edge (nothing here is read from a device or a file by the planner). */
data class SteamBridgeInputs @JvmOverloads constructor(
    val variant: SteamBridgeVariant,
    val game: SteamBridgeGame,
    /** The request: the entry point the client asked for, then the game's arguments. */
    val command: List<String>,
    /** The variables the request overrides (already checked against [com.skynetemu.app.platform.SteamGameLauncher.BRIDGE_VARIABLES]). */
    val overrides: Map<String, String>,
    /** The environment of the Steam client's session. */
    val sessionEnv: Map<String, String>,
    /** The text of the developer file `Winlator/game-<appId>.env`, or null. */
    val extraEnvText: String?,
    /** The staged libraries by file name (every library the variant preloads). */
    val assets: Map<String, String>,
    /** The container's Linux home folder. */
    val home: String,
    val gameRoot: String,
    /** The game's canonical x86-64 executable. */
    val executable: String,
    /** `<home>/.local/share/Steam`. */
    val steam: String,
    /** The bridge's folder: `<filesDir>/linux-session/direct-fex`. */
    val directory: String,
    /** The glibc runtime's root folder. */
    val rt: String,
    val filesDir: String,
    val imageFsRoot: String,
    /** The session's shared-memory folder (only read for a game that sees the client's shared memory under bionic FEX). */
    val sessionShmDir: String?,
    val rootfsDir: String,
    /** The FEX binary (without proot). */
    val emulatorBinary: String?,
    /** The text of `~/.skynet/steam-emulator/<appId>.fex.json` (the FEX variants), or null. */
    val fexConfigJson: String?,
    /** The scout runtime's library paths (as [SteamBridgeGame.legacyLibraries] names them) that exist as files. */
    val scoutPresent: Set<String>,
    /** The links the plan makes whose place already holds something that is not a link (the old code refused). */
    val realFilesInTheWay: Set<String>,
    /** By library name: what the edge found about the game's sniper libraries. */
    val sniper: Map<String, SniperLibraryFact>,
    /** The folder of the x86-64 `steamclient.so` the game loads (`~/.steam/sdk64`): the app's own Steam host's, or null for the client's `linux64`. */
    val clientLibraries: String? = null,
    /** The folder the app writes the controllers' evdev events to (read only for a game with [SteamBridgeGame.gamepadInDevInput]). */
    val inputDir: String? = null,
    /** Whether the app's controller transport is the bounded one (`SKY_INPUT_PROTOCOL=2`). */
    val inputProtocolV2: Boolean = false,
) {
    val sdk64: String get() = clientLibraries ?: File(steam, "linux64").path
    val directHome: String get() = File(directory, "home").path
    val legacy: String get() = File(directory, "legacy").path
    val sniperFolder: String get() = File(directory, "sniper-" + game.appId).path
    val arguments: List<String> get() = command.subList(1, command.size)
}

class SteamBridgeContext(val inputs: SteamBridgeInputs) : LaunchContext {
    override val settings = NoSettingsContext.settings
}

/**
 * Plans the game's files and environment (stage 1). Output: `effects` (links, folders, the FEX configuration without proot),
 * `childEnvironment` (what the variant's builder gets as the program's environment), `childPreload` (the guest libraries, in LD_PRELOAD
 * order), `arguments` (the variant's command words, see [stageCommand]) and the hooks `library-path` and `stage-sniper-font`.
 */
object SteamBridgePlanner {
    const val LIBRARY_PATH_HOOK = "library-path"
    const val SNIPER_FONT_HOOK = "stage-sniper-font"

    /** The host-process preload variable; the same string as `LinuxFexBionicSession.HOST_PRELOAD` (that class stays in `:app`): change both together. */
    const val HOST_PRELOAD_VARIABLE = "SKY_HOST_PRELOAD"

    /** The file names the variant must have staged before planning (the edge stages them in this order). */
    @JvmStatic
    fun requiredAssets(variant: SteamBridgeVariant, game: SteamBridgeGame): List<String> {
        val names = ArrayList<String>()
        when (variant) {
            SteamBridgeVariant.BOX64_BIONIC -> {
                names.add("libskysysv_x64.so")
                names.addAll(game.box64Preloads)
                names.addAll(game.box64HostPreloads)
            }
            // Cross86's own edge stages its shims; the game's per-game preloads are not carried over (experimental route)
            SteamBridgeVariant.CROSS86_BIONIC -> {}
            SteamBridgeVariant.FEX_BIONIC, SteamBridgeVariant.FEX_GUEST -> {
                if (variant == SteamBridgeVariant.FEX_BIONIC) names.add("libskypathmap_x64.so")
                names.addAll(SHIMS)
                // the old code staged the per-game libraries from the last to the first
                for (index in game.preloads.size - 1 downTo 0) names.add(game.preloads[index])
            }
        }
        return names
    }

    private val SHIMS = listOf("libskyplatform_x64.so", "libskysysv_x64.so", "libskysockets_x64.so", "libskyshim_x64.so", "libcefnosb_x64.so")

    private fun step(id: String, phase: LaunchPhase, order: Int, step: (SteamBridgeInputs, LaunchPlanBuilder) -> Unit) =
        bridgeStep(id, phase, order) { context, plan -> step((context as SteamBridgeContext).inputs, plan) }

    private fun split(entry: String): Pair<String, String> = entry.substring(0, entry.indexOf('=')) to entry.substring(entry.indexOf('=') + 1)

    /** A symbolic link the plan makes, refused (as the old code refused) when the place holds a real file. */
    private fun link(i: SteamBridgeInputs, plan: LaunchPlanBuilder, link: String, target: String) {
        if (link in i.realFilesInTheWay) throw IOException("Direct FEX metadata link collides with a real file: $link")
        plan.addEffect(PlanEffect.EnsureSymlink(link, target))
    }

    /** The library path of the game: its own folders, the scout and sniper libraries, the client's, and the request's own list. */
    private fun libraries(i: SteamBridgeInputs, plan: LaunchPlanBuilder): String {
        val sniperPath = if (i.game.sniperLibraries.isEmpty()) "" else ":" + i.sniperFolder
        var libraries = i.game.libraryPath(i.gameRoot) + ":" + i.legacy + sniperPath + ":" + i.sdk64
        val custom = plan.childEnv("LD_LIBRARY_PATH")
        if (custom != null && custom.isNotEmpty()) libraries += ":" + custom.replace("/root/", i.home + "/")
        return libraries
    }

    /** The guest libraries the game preloads, in LD_PRELOAD order (the per-game ones first). */
    private fun guestPreloads(i: SteamBridgeInputs): List<String> {
        val preloads = ArrayList<String>()
        // Under bionic a guest run sees the Android host's /tmp and /dev/shm, not the Steam client's: the shim maps the two to the folders the
        // client has bound (see libskypathmap).
        if (i.variant == SteamBridgeVariant.FEX_BIONIC) preloads.add(asset(i, "libskypathmap_x64.so"))
        for (name in SHIMS) preloads.add(asset(i, name))
        // First in the order: the per-game fixes see a call before the shared shim does (cs2fix passes connect() on to it).
        for (index in i.game.preloads.size - 1 downTo 0) preloads.add(0, asset(i, i.game.preloads[index]))
        return preloads
    }

    private fun asset(i: SteamBridgeInputs, name: String): String = i.assets[name] ?: throw IOException("Cannot stage direct FEX platform library $name")

    @JvmStatic
    fun contributions(): List<Contribution> = listOf(
        // ---- PREPARE_FILES
        step("bridge-home-links", LaunchPhase.PREPARE_FILES, 0) { i, plan ->
            val directHome = i.directHome
            plan.addEffect(PlanEffect.CreateDirectory(File(directHome, ".steam").path))
            for (name in listOf(".local", ".config", ".cache")) link(i, plan, File(directHome, name).path, File(i.home, name).path)
            for (name in listOf("steam.pid", "steam.token", "steam.pipe", "registry.vdf"))
                link(i, plan, File(directHome, ".steam/$name").path, File(i.home, ".steam/$name").path)
            link(i, plan, File(directHome, ".steam/steam").path, i.steam)
            link(i, plan, File(directHome, ".steam/root").path, i.steam)
            link(i, plan, File(directHome, ".steam/sdk64").path, i.sdk64)
        },
        step("bridge-scout-libraries", LaunchPhase.PREPARE_FILES, 10) { i, plan ->
            plan.addEffect(PlanEffect.CreateDirectory(i.legacy))
            for (relative in i.game.legacyLibraries) {
                val name = relative.substring(relative.lastIndexOf('/') + 1)
                val source = File(i.steam, "steamapps/common/SteamLinuxRuntime/steam-runtime/$relative").path
                if (source !in i.scoutPresent) throw IOException("Missing scout library: $name")
                link(i, plan, File(i.legacy, name).path, source)
            }
        },
        // The game ships its own older FreeType/pango; the root filesystem's newer harfbuzz and friends need symbols that FreeType lacks.
        // The sniper runtime's versions go on the library path after the game's own folders. Steam installs that runtime only for games
        // that ask for it through their compatibility tool, which the app's own tool does not, so without it the app's bundled copies of
        // the same Debian 11 libraries are used (assets/linux/sniper-fontlibs): without them the game's Panorama text library fails to
        // load and the game stops with "A game file appears to be missing or corrupted".
        step("bridge-sniper-libraries", LaunchPhase.PREPARE_FILES, 20) { i, plan ->
            if (i.game.sniperLibraries.isEmpty()) return@step
            plan.addEffect(PlanEffect.CreateDirectory(i.sniperFolder))
            for (name in i.game.sniperLibraries) {
                val place = File(i.sniperFolder, name).path
                val fact = i.sniper[name] ?: SniperLibraryFact(null, false)
                if (fact.runtimeTarget != null) {
                    plan.addEffect(PlanEffect.EnsureSymlink(place, fact.runtimeTarget))
                } else {
                    // a link left by an earlier run must go before the bundled copy is staged (the stage would write through it)
                    if (fact.placeIsSymlink) plan.addEffect(PlanEffect.DeleteTree(place))
                    plan.addHook(SNIPER_FONT_HOOK, name)
                }
            }
        },

        // ---- ENVIRONMENT: the game's environment (what every variant starts from)
        step("bridge-session-env", LaunchPhase.ENVIRONMENT, 0) { i, plan ->
            for ((key, value) in i.sessionEnv) plan.setChildEnv(key, value)
        },
        step("bridge-request-env", LaunchPhase.ENVIRONMENT, 10) { i, plan ->
            for ((key, value) in i.overrides) plan.overrideChildEnv(key, value)
        },
        step("bridge-game-env", LaunchPhase.ENVIRONMENT, 20) { i, plan ->
            for (entry in i.game.environment) split(entry).let { plan.overrideChildEnv(it.first, it.second) }
        },
        // Developer aid: extra variables for this game from Winlator/game-<appid>.env on shared storage (KEY=VALUE per line), no rebuild needed.
        step("bridge-fex-game-env", LaunchPhase.ENVIRONMENT, 25) { i, plan ->
            if (i.variant != SteamBridgeVariant.FEX_BIONIC && i.variant != SteamBridgeVariant.FEX_GUEST) return@step
            for (entry in i.game.fexEnvironment) split(entry).let { plan.overrideChildEnv(it.first, it.second) }
        },
        step("bridge-dev-env", LaunchPhase.ENVIRONMENT, 30) { i, plan ->
            val text = i.extraEnvText ?: return@step
            for (line in text.split("\n")) {
                val equals = line.indexOf('=')
                if (equals > 0 && !line.startsWith("#")) {
                    val key = line.substring(0, equals).trim { it <= ' ' }
                    // a line with no name (" =x") is skipped: the plan cannot hold an unnamed variable
                    if (key.isNotEmpty()) plan.overrideChildEnv(key, line.substring(equals + 1).trim { it <= ' ' })
                }
            }
        },
        step("bridge-host-preload", LaunchPhase.ENVIRONMENT, 40) { i, plan ->
            if (i.game.hostPreloads.isEmpty()) return@step
            plan.overrideChildEnv(HOST_PRELOAD_VARIABLE, i.game.hostPreloads.joinToString(":") { asset(i, it) })
        },
        step("bridge-library-path", LaunchPhase.ENVIRONMENT, 50) { i, plan ->
            plan.addHook(LIBRARY_PATH_HOOK, libraries(i, plan))
        },

        // ---- ENVIRONMENT: Box64 on bionic hands L4 the guest environment the glibc session would have given
        step("bridge-box64-environment", LaunchPhase.ENVIRONMENT, 100) { i, plan ->
            if (i.variant != SteamBridgeVariant.BOX64_BIONIC) return@step
            val env = plan.childEnvironmentSnapshot()
            val libraries = libraries(i, plan)
            for (key in env.keys) plan.unsetChildEnv(key)
            // the old list started with the two dynarec switches, then the environment, then the library path and the preload list; where a
            // name came twice the last entry won in the builder, which is what one entry with the last value gives
            plan.overrideChildEnv("BOX64_DYNAREC", "1")
            plan.overrideChildEnv("BOX64_DYNAREC_STRONGMEM", "1")
            for ((key, value) in env) plan.overrideChildEnv(key, value)
            plan.overrideChildEnv("BOX64_LD_LIBRARY_PATH", libraries)
            val preloads = if (i.game.box64OwnPreloadsOnly) null else env["BOX64_LD_PRELOAD"]
            // the game's own libraries come first in the order (as for the FEX variants), the shared memory shim last
            val own = i.game.box64Preloads.map { asset(i, it) }
            val all = own + listOfNotNull(preloads?.takeIf { it.isNotEmpty() }) + asset(i, "libskysysv_x64.so")
            plan.overrideChildEnv("BOX64_LD_PRELOAD", all.joinToString(":"))
        },
        // ---- ENVIRONMENT: Cross86 on bionic (experimental): the program's library path is the ordinary one (its edge reads LD_LIBRARY_PATH)
        step("bridge-cross86-environment", LaunchPhase.ENVIRONMENT, 100) { i, plan ->
            if (i.variant != SteamBridgeVariant.CROSS86_BIONIC) return@step
            plan.overrideChildEnv("LD_LIBRARY_PATH", libraries(i, plan))
        },
        // ---- ENVIRONMENT: bionic FEX: the guest sees the client's folders through the path-map shim
        step("bridge-pathmap-env", LaunchPhase.ENVIRONMENT, 100) { i, plan ->
            if (i.variant != SteamBridgeVariant.FEX_BIONIC) return@step
            plan.overrideChildEnv("SKY_PATHMAP_TMP", File(i.rt, "tmp").path)
            if (i.game.mapRoot) plan.overrideChildEnv("SKY_PATHMAP_ROOT", i.home)
            if (i.game.steamIpc) plan.overrideChildEnv("SKY_PATHMAP_SHM", i.sessionShmDir ?: throw IOException("The session's shared-memory folder is unknown"))
        },
        // ---- ENVIRONMENT: bionic FEX, a game that lists /dev/input itself: the app's controller folder stands in for it
        step("bridge-gamepad-env", LaunchPhase.ENVIRONMENT, 101) { i, plan ->
            if (i.variant != SteamBridgeVariant.FEX_BIONIC || !i.game.gamepadInDevInput || i.inputDir == null) return@step
            plan.overrideChildEnv("SKY_PATHMAP_INPUT", i.inputDir)
            plan.overrideChildEnv("SKY_INPUT_DIR", i.inputDir)
            plan.overrideChildEnv("SKY_INPUT_PROTOCOL", if (i.inputProtocolV2) "2" else "1")
        },
        // ---- ENVIRONMENT: FEX without proot: the process gets its whole environment on the command line
        step("bridge-direct-environment", LaunchPhase.ENVIRONMENT, 100) { i, plan ->
            if (i.variant != SteamBridgeVariant.FEX_GUEST) return@step
            val tmp = File(i.rt, "tmp").path
            val libraries = libraries(i, plan)
            plan.overrideChildEnv("HOME", i.directHome)
            plan.overrideChildEnv("TMPDIR", tmp)
            plan.overrideChildEnv("XDG_DATA_HOME", File(i.home, ".local/share").path)
            plan.overrideChildEnv("XDG_CONFIG_HOME", File(i.home, ".config").path)
            plan.overrideChildEnv("XDG_CACHE_HOME", File(i.home, ".cache").path)
            plan.overrideChildEnv("FEX_APP_CONFIG", File(i.directory, "Config.json").path)
            plan.overrideChildEnv("FEX_ROOTFS", i.rootfsDir)
            plan.overrideChildEnv("FEX_THUNKCONFIG", File(i.home, ".skynet/steam-emulator/${i.game.appId}.thunks64.json").path)
            plan.overrideChildEnv("FEX_SERVER_SOCKET_PATH", File(i.directory, "fex.socket").path)
            plan.overrideChildEnv("FEX_NEEDSSECCOMP", "1")
            plan.overrideChildEnv("SteamAppId", i.game.appId)
            plan.overrideChildEnv("SteamGameId", i.game.appId)
            plan.overrideChildEnv("STEAM_COMPAT_APP_ID", i.game.appId)
            plan.overrideChildEnv("BL_SYSV_DIR", File(i.filesDir, "linux-session/shm/wnsysv").path)
            plan.overrideChildEnv("SKY_DIRECT_TMP", tmp)
            plan.overrideChildEnv("SKY_DIRECT_X11", File(i.imageFsRoot, "usr/tmp/.X11-unix").path)
            plan.overrideChildEnv("SKY_DIRECT_HOME", i.home)
            plan.overrideChildEnv("LD_LIBRARY_PATH", libraries)
            plan.unsetChildEnv("LD_PRELOAD")
        },

        // ---- PRELOAD_AND_LAYERS: the guest libraries of the FEX variants
        step("bridge-guest-preloads", LaunchPhase.PRELOAD_AND_LAYERS, 0) { i, plan ->
            if (i.variant == SteamBridgeVariant.BOX64_BIONIC || i.variant == SteamBridgeVariant.CROSS86_BIONIC) return@step
            for (library in guestPreloads(i)) plan.addChildPreload(library)
        },

        // ---- COMMAND
        step("bridge-direct-config-file", LaunchPhase.COMMAND, 0) { i, plan ->
            if (i.variant != SteamBridgeVariant.FEX_GUEST) return@step
            val config = JSONObject(i.fexConfigJson ?: throw IOException("The game's FEX configuration is missing"))
            config.getJSONObject("Config").put("Env", "LD_PRELOAD=" + guestPreloads(i).joinToString(":"))
            plan.addEffect(PlanEffect.WriteFile(File(i.directory, "Config.json").path, config.toString()))
        },
        step("bridge-stage-command", LaunchPhase.COMMAND, 10) { i, plan -> for (word in stageCommand(i)) plan.addArgument(word) },
    )

    /**
     * The command words the variant's builder is given. Box64 on bionic: the direct command L4 reads (`bannerlator-run <program> box64
     * <count> 0 <variables> <arguments>`). Bionic FEX: the program's arguments (L5 builds the rest). FEX without proot: the emulator, the
     * program and its arguments (L3 wraps them).
     */
    private fun stageCommand(i: SteamBridgeInputs): List<String> = when (i.variant) {
        SteamBridgeVariant.BOX64_BIONIC, SteamBridgeVariant.CROSS86_BIONIC -> {
            // The Box64 process's own variables (the launcher passes these through whatever their names are): the game's, and the libraries
            // built for Android it preloads (a seccomp SIGSYS handler, for one).
            val host = if (i.variant != SteamBridgeVariant.BOX64_BIONIC) emptyList() else
                i.game.box64HostEnvironment +
                    (if (i.game.box64HostPreloads.isEmpty()) emptyList() else listOf("LD_PRELOAD=" + i.game.box64HostPreloads.joinToString(":") { asset(i, it) }))
            val explicit = listOf("SteamAppId", "SteamGameId", "STEAM_COMPAT_APP_ID").map { "$it=${i.game.appId}" } +
                ("BL_SYSV_DIR=" + File(i.filesDir, "linux-session/shm/wnsysv").path) + host
            listOf("bannerlator-run", i.executable, if (i.variant == SteamBridgeVariant.CROSS86_BIONIC) "cross86" else "box64", explicit.size.toString(), "0") + explicit + i.arguments
        }
        SteamBridgeVariant.FEX_BIONIC -> i.arguments
        SteamBridgeVariant.FEX_GUEST -> listOf(
            i.emulatorBinary ?: throw IOException("Direct FEX native loader is unavailable"), i.executable,
        ) + i.arguments
    }

    @JvmStatic
    fun plan(inputs: SteamBridgeInputs): LaunchPlan = LaunchPlanBuilder().runContributions(SteamBridgeContext(inputs), contributions()).build()

    /** The library path the plan computed (the hook `library-path`). */
    @JvmStatic
    fun libraryPath(plan: LaunchPlan): String = plan.hooks.first { it.name == LIBRARY_PATH_HOOK }.detail

    /** The bundled font libraries the edge must stage once the plan's effects ran (the hook `stage-sniper-font`). */
    @JvmStatic
    fun sniperFontsToStage(plan: LaunchPlan): List<String> = plan.hooks.filter { it.name == SNIPER_FONT_HOOK }.map { it.detail }

    /**
     * The places the prepare plan makes symbolic links at (the edge reads which of them hold a real file: the old code refused to replace one):
     * the bridge's home folder links, then the game's scout library links.
     */
    @JvmStatic
    fun linkPlaces(directory: String, game: SteamBridgeGame): List<String> {
        val directHome = File(directory, "home")
        val places = ArrayList<String>()
        for (name in listOf(".local", ".config", ".cache")) places.add(File(directHome, name).path)
        for (name in listOf("steam.pid", "steam.token", "steam.pipe", "registry.vdf")) places.add(File(directHome, ".steam/$name").path)
        for (name in listOf("steam", "root", "sdk64")) places.add(File(directHome, ".steam/$name").path)
        for (relative in game.legacyLibraries) places.add(File(File(directory, "legacy"), relative.substring(relative.lastIndexOf('/') + 1)).path)
        return places
    }

    /** The `-b` options the session without proot takes as its path table: the client's own, and the runtime's tmp as `/tmp`. */
    @JvmStatic
    fun directBindings(bindings: List<String>, rt: String): List<String> = bindings + listOf("-b", File(rt, "tmp").path + ":/tmp")

    /** `KEY=value` entries of the plan's program environment, in order. */
    @JvmStatic
    fun environmentPairs(plan: LaunchPlan): List<String> = plan.childEnvironment.map { it.key + "=" + it.value }
}
