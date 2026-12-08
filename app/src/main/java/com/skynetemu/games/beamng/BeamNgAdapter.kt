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
import com.winlator.cmod.container.Container
import com.winlator.cmod.linux.LinuxBeamNgLuaJit
import com.winlator.cmod.linux.LinuxLaunchOptions
import java.io.File

/**
 * BeamNG.drive on Linux (the x86-64 build `BinLinux/BeamNG.drive.x64` under an emulator, and the statically translated AArch64 build
 * `BinLinuxArm64/BeamNG.drive.x64`), versions 0.39 and 0.40. Slice 3a moved here: the environment the lifted build needs, the Lua JIT
 * arguments under FEX, where the game's settings file is, what the game offers an upscaler, and how its executable routes.
 * Not moved yet (see the phase 3a inventory): the working folder and game root rules, the web UI extension and the other lifted arguments,
 * the settings writing, the shader resolver and the editor entry, the Windows build.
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

    override fun gameSettings() = GameSettingsWriter { root, links ->
        val link = links["current/settings"]
        if (link == null) null else File(root, "$link/settings.json").path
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
        return LinuxBeamNgLuaJit.arguments(container, program, runsOnFex, options)
    }
}
