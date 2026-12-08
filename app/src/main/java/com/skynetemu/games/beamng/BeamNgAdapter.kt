package com.skynetemu.games.beamng

import com.skynetemu.app.games.LinuxGameAdapter
import com.skynetemu.app.routing.ProgramRoutes
import com.skynetemu.app.routing.RegistryProfiles
import com.skynetemu.core.api.LaunchContext
import com.skynetemu.core.api.PlatformId
import com.skynetemu.core.api.games.GameCapability
import com.skynetemu.core.api.games.GameRef
import com.skynetemu.core.api.games.GameSettingsWriter
import com.skynetemu.core.api.games.Payload
import com.skynetemu.core.api.routing.AdapterId
import com.skynetemu.core.api.routing.CpuArchitecture
import com.skynetemu.core.api.routing.DataRouteRule
import com.skynetemu.core.api.routing.ExecutableFormat
import com.skynetemu.core.api.routing.GameId
import com.skynetemu.core.api.routing.Route
import com.skynetemu.core.api.routing.RouteConditions
import com.skynetemu.core.api.routing.RouteRule
import com.skynetemu.core.api.routing.RuleName
import android.content.Context
import com.skynetemu.app.games.LiftedFacts
import com.skynetemu.app.games.ShortcutSetting
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.gameprofile.GameProfiles
import org.json.JSONException
import org.json.JSONObject
import com.winlator.cmod.linux.LinuxLaunchOptions
import java.io.File

/**
 * BeamNG.drive on Linux (the x86-64 build `BinLinux/BeamNG.drive.x64` under an emulator, and the statically translated AArch64 build
 * `BinLinuxArm64/BeamNG.drive.x64`), versions 0.39 and 0.40. Slice 3a moved here: the environment the lifted build needs, the Lua JIT
 * arguments under FEX, where the game's settings file is, what the game offers an upscaler, and how its executable routes.
 * Slice 3c moved here the rest of the Linux game: the lifted arguments and web UI extension, the working folder and game root rules, the internal UI (L9),
 * the shader profile, the editor entry, the settings writing and lighting read, the shared-storage rule, `SKY_EXE_PATH`, and the Lua JIT, shader and UI classes.
 * Not moved: the Windows build (3d) and the Steam launcher script's BeamNG case.
 */
object BeamNgAdapter : LinuxGameAdapter {
    override val id = AdapterId("beamng")

    /** The registry profile ids of the game: the x86-64 build and the translated build. */
    private val X86_PROFILE = GameId("beamng-drive")
    private val LIFTED_PROFILE = GameId("beamng-drive-arm64")

    /** The marker the shipped 0.39 translated build writes next to its library (see games/BeamNG.drive/0.39.4/standalone). */
    const val PAYLOAD_MARKER = "BinLinuxArm64/SKYNET-UPSCALER"
    private const val MARKER_PREFIX = "skynet-upscaler sgsr2-temporal"
    private const val V039 = "0.39"

    /** BeamNG's x86-64 Linux executable, `BinLinux/BeamNG.drive.x64`. */
    @JvmStatic
    fun isLinuxX86Program(executable: File?): Boolean =
        executable != null && "BeamNG.drive.x64" == executable.name && executable.parentFile != null && "BinLinux" == executable.parentFile.name

    /** BeamNG's Linux executable or its translated build: `BinLinux/BeamNG.drive.x64` or `BinLinuxArm64/BeamNG.drive.x64`. */
    @JvmStatic
    fun isLinuxProgram(program: String): Boolean {
        val file = File(program)
        val folder = file.parentFile
        return "BeamNG.drive.x64" == file.name && folder != null && ("BinLinux" == folder.name || "BinLinuxArm64" == folder.name)
    }

    override fun matches(ref: GameRef): Boolean {
        if (ref.gameId == X86_PROFILE || ref.gameId == LIFTED_PROFILE) return true
        val program = ref.program ?: return false
        return ref.platform == ProgramRoutes.LINUX && isLinuxProgram(program)
    }

    /** What the translated build needs unless the shortcut set it: no ALSA (FMOD's aserver plugin path crashes; PulseAudio output works) and its threads on the performance cores. */
    override fun environment(ctx: LaunchContext): Map<String, String> = linkedMapOf("SKY_DLOPEN_DENY" to "libasound", "SKY_PIN" to "auto")

    override fun gameSettings() = object : GameSettingsWriter {
        override fun settingsFile(root: String, userDataLinks: Map<String, String>): String? {
            val link = userDataLinks["current/settings"]
            return if (link == null) null else File(root, "$link/settings.json").path
        }

        override fun lightingQuality(text: String): String? = try {
            JSONObject(text).optString("GraphicLightingQuality", "").ifEmpty { null }
        } catch (e: JSONException) {
            null
        }

        /**
         * BeamNG's `settings.json`: the window size the game renders at, its own anti-aliasing (SMAA is the one that works with the upscaler;
         * "fxaa" is done on the upscaled picture, "none" turns the game's off), the shadow quality (Lowest uses a dithered shadow filter that
         * shows as a coarse raster at a low resolution) and 8x anisotropic filtering.
         */
        override fun withUpscalerSettings(text: String, width: Int, height: Int, antialias: String, shadows: String): String {
            try {
                val json = JSONObject(text)
                json.put("GraphicDisplayResolutions", "$width $height")
                if (antialias == "smaa") {
                    json.put("GraphicAntialias", 4)
                    json.put("GraphicAntialiasType", "smaa")
                } else json.put("GraphicAntialias", 0)
                // The player's own levels are never lowered: "auto" lifts only a Lowest shadow quality; the texture filtering stays if it is higher.
                val shadowNow = json.optString("GraphicShadowsQuality", "Lowest")
                if (shadows != "auto") json.put("GraphicShadowsQuality", shadows)
                else if (shadowNow.isEmpty() || shadowNow == "Lowest") json.put("GraphicShadowsQuality", "Low")
                // The lighting quality is never changed: with basic lighting ("Lowest") there is no velocity buffer and the launch falls back to FSR-style.
                json.put("GraphicAnisotropic", maxOf(8, json.optInt("GraphicAnisotropic", 0)))
                json.put("GraphicOverallQuality", "Custom")
                return json.toString(2)
            } catch (e: JSONException) {
                throw IllegalArgumentException(e.message, e)
            }
        }
    }

    override fun capabilities(ref: GameRef, payload: Payload): Set<GameCapability> {
        if (isLifted039(ref) && payloadHasUpscaler(payload)) return setOf(GameCapability.TEMPORAL)
        // The original x86-64 build under FEX: nothing in its game folder changes; the upscaler is an x86-64 shim the app preloads.
        if (ref.gameId == X86_PROFILE && ref.version == V039) return setOf(GameCapability.TEMPORAL)
        return emptySet()
    }

    override fun unavailableReason(ref: GameRef, capability: GameCapability, payload: Payload): String? {
        if (capability == GameCapability.TEMPORAL && isLifted039(ref))
            return "SGSR 2 (temporal) is not available: this game build does not include the upscaler (the game folder has no $PAYLOAD_MARKER)."
        return null
    }

    /** The translated BeamNG 0.39 build: it provides the finished frame and its velocity buffer, but only a folder whose payload has the upscaler can use it. */
    private fun isLifted039(ref: GameRef) = ref.gameId == LIFTED_PROFILE && ref.version == V039

    /** The game folder's payload carries the upscaler: the marker file of the shipped build, with its first line. Cheap: one small file. */
    private fun payloadHasUpscaler(payload: Payload): Boolean = payload.readSmallText(PAYLOAD_MARKER, 4096)?.startsWith(MARKER_PREFIX) == true

    /** The x86-64 program of the game: the bionic runtime with FEX (the profile has no per-version route yet). */
    override fun routes(): List<RouteRule> = listOf(
        DataRouteRule(
            RuleName("game beamng-drive: linux x86-64 program"), ProgramRoutes.PRIORITY_GAME_RULE,
            RouteConditions(
                formats = setOf(ExecutableFormat.ELF), architectures = setOf(CpuArchitecture.X86_64),
                games = setOf(X86_PROFILE), groups = setOf(RegistryProfiles.LINUX_GROUP),
            ),
            Route(ProgramRoutes.LINUX, com.skynetemu.core.api.PlatformFlavor.DEFAULT, ProgramRoutes.BIONIC, ProgramRoutes.FEX, ProgramRoutes.X11, null),
            adapterFromGame = true,
        ),
    )

    /** Under FEX the Lua JIT is turned off by a small game extension (the JIT's endless x86 code translation costs about 4x the frame rate). */
    override fun emulatedArguments(container: Container, program: File?, runsOnFex: Boolean, options: LinuxLaunchOptions): List<String> {
        if (!isLinuxX86Program(program)) return options.args
        return BeamNgLuaJit.arguments(container, program, runsOnFex, options)
    }

    // ---- the translated build (BinLinuxArm64) ---------------------------------------------------------------------------------

    private const val LIFTED_FOLDER = "BinLinuxArm64"
    private const val X86_FOLDER = "BinLinux"

    /** The game's x86-64 `BinLinux` folder beside the translated build, and the same executable in it. */
    override fun liftedFacts(program: File): LiftedFacts {
        val folder = program.parentFile
        if (folder == null || folder.name != LIFTED_FOLDER) return LiftedFacts.NONE
        return LiftedFacts(File(folder.parentFile, X86_FOLDER).isDirectory, File(folder.parentFile, X86_FOLDER + "/" + program.name).isFile)
    }

    /** The extension that serves the game's own UI to the app's WebView, copied into the game unless the shortcut brings its own `-lua`. */
    override fun prepareLifted(context: Context, program: File, arguments: List<String>): Boolean? =
        if ("-lua" in arguments) null else BeamNgWebUi.install(context, program)

    /**
     * What a translated build needs and the shortcut did not give: no Steam, no bindless graphics, and the extension that serves the game's own
     * UI (installed by [prepareLifted]). A shortcut that brings its own `-lua` keeps it.
     */
    override fun liftedArguments(current: List<String>, extensionInstalled: Boolean?): List<String> {
        val added = ArrayList<String>()
        for (flag in listOf("-nosteam", "-nogfxbindless")) if (flag !in current) added.add(flag)
        if ("-lua" !in current && extensionInstalled == true) {
            added.add("-lua")
            added.add("extensions.load('skynetwebui')")
        }
        return added
    }

    /** The game knows its own folder by the name `BinLinux`: the translated build starts there when it exists. */
    override fun liftedWorkingFolder(program: String, facts: LiftedFacts): String? {
        val folder = File(program).parentFile
        return if (folder != null && folder.name == LIFTED_FOLDER && facts.twinFolderExists) File(folder.parentFile, X86_FOLDER).path else null
    }

    /** The game finds its folder from `/proc/self/exe` and knows only `BinLinux`: the translated build answers with the x86-64 twin. */
    override fun liftedExecutablePath(program: String, facts: LiftedFacts): String? {
        val file = File(program)
        val folder = file.parentFile
        return if (folder != null && folder.name == LIFTED_FOLDER && facts.twinExecutableExists) File(folder.parentFile, X86_FOLDER + "/" + file.name).path else null
    }

    // ---- working folder and shared storage ---------------------------------------------------------------------------------

    /** The x86-64 build runs from the game root, where its data lives. */
    override fun runsFromGameRoot(program: File): Boolean = isLinuxX86Program(program)

    override fun defaultProgram(gameRoot: String): File = File(gameRoot, "BinLinux/BeamNG.drive.x64")

    override fun gameRootUnavailable(gameRoot: String): String = "BeamNG game data root is unavailable: $gameRoot"

    /** The direct Android FEX session maps guest files without PROT_EXEC, so the game runs from shared storage as it is. */
    override fun runsOnFexFromSharedStorage(program: File): Boolean = isLinuxX86Program(program)

    // ---- the internal UI (L9) --------------------------------------------------------------------------------------------------

    override fun selectProgram(context: Context, container: Container, path: String, options: LinuxLaunchOptions): String =
        BeamNgInternalUi.select(context, container, path, options)

    override fun usesAlternateRuntime(command: Array<String>): Boolean = BeamNgInternalUi.selected(command)

    override fun alternateRuntime(container: Container): Container = BeamNgInternalUi.runtimeFor(container)

    // ---- the shader profile and the editor entry ---------------------------------------------------------------------------

    override fun wantsShaderProfile(shortcut: Shortcut): Boolean = BeamNgShaderResolver.SGSR2 == shortcut.getExtra(BeamNgShaderResolver.EXTRA)

    override fun resolveShaderProfile(context: Context, profile: GameProfiles.Effective, executable: File?, driverId: String?, stockProfile: File): File? =
        BeamNgShaderResolver.resolve(context, profile, executable, driverId, stockProfile)

    private val upscalerSetting = ShortcutSetting(
        extra = BeamNgShaderResolver.EXTRA,
        title = "BeamNG in-game upscaler",
        default = "stock",
        choices = linkedMapOf("stock" to "Stock FSR 3", BeamNgShaderResolver.SGSR2 to "SGSR 2 (Experimental)"),
        stored = setOf(BeamNgShaderResolver.SGSR2),
        note = "Applies to FSR 3 (custom) in BeamNG 0.40.5.0 with the verified DD Turnip 0.5.0 driver. Restart the game to apply.",
    )

    override fun shortcutSettings(): List<ShortcutSetting> = listOf(upscalerSetting)

    override fun deviceSupports(setting: ShortcutSetting, context: Context): Boolean = BeamNgShaderResolver.supportedDevice(context)

    override fun offers(setting: ShortcutSetting, profile: GameProfiles.Effective?, prootEnabled: Boolean, arguments: List<String>): Boolean =
        profile?.profile?.id == "beamng-drive-arm64" && profile.version?.id == "0.40" && !prootEnabled && "-userpath" !in arguments

    /** The native Windows ARM64 preset has an explicit cache choice; it is kept over the game's generic Windows default. */
    override fun presetExtrasKept(ref: GameRef): List<String> = if (ref.gameId == X86_PROFILE) listOf("fileCache") else emptyList()
}
