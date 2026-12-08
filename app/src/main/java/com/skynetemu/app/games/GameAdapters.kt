package com.skynetemu.app.games

import com.skynetemu.app.launch.linux.SteamBridgeGame
import com.skynetemu.app.routing.ProgramRoutes
import com.skynetemu.core.api.games.GameAdapter
import com.skynetemu.core.api.games.GameAdapterRegistry
import com.skynetemu.core.api.games.GameCapability
import com.skynetemu.core.api.games.GameRef
import com.skynetemu.core.api.games.Payload
import com.skynetemu.core.api.routing.GameId
import com.skynetemu.games.beamng.BeamNgAdapter
import com.skynetemu.games.cs2.Cs2Adapter
import com.winlator.cmod.container.Container
import com.winlator.cmod.core.FileUtils
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.linux.LinuxLaunchOptions
import java.io.File

/**
 * The games the app knows and the one place shared code asks about them. Nothing outside the adapters checks for a game by name.
 * Java callers use the static functions.
 */
object GameAdapters {
    @JvmField
    val registry = GameAdapterRegistry(listOf(BeamNgAdapter, Cs2Adapter))

    /** A launch of [program] on the Linux platform. */
    @JvmStatic
    fun linuxProgram(program: String?): GameRef = GameRef(ProgramRoutes.LINUX, program = program)

    /** The registry profile of a settings screen or a launch, on the Linux platform; a missing profile gives a reference that matches nothing. */
    @JvmStatic
    fun linuxProfile(profile: GameProfiles.Effective?): GameRef {
        val id = profile?.profile?.id
        val gameId = if (id == null) null else runCatching { GameId(id) }.getOrNull()
        return GameRef(ProgramRoutes.LINUX, gameId, profile?.version?.id)
    }

    /** The folder of the profile's game as an adapter may look into it. */
    @JvmStatic
    fun payload(profile: GameProfiles.Effective?): Payload {
        val root = profile?.rootHost ?: return Payload.EMPTY
        return Payload { relative, maxBytes ->
            val file = File(root, relative)
            if (!file.isFile || file.length() > maxBytes) null else FileUtils.readString(file)
        }
    }

    /** The Linux adapter for a program, or null when the program is no known game. */
    @JvmStatic
    fun forLinuxProgram(program: String?): LinuxGameAdapter? = registry.find(linuxProgram(program)) as? LinuxGameAdapter

    /** What the profile's game offers to features, as space separated words; empty when it offers nothing. */
    @JvmStatic
    fun capabilityWords(profile: GameProfiles.Effective?): String {
        val adapter = findForProfile(profile) ?: return ""
        return adapter.capabilities(linuxProfile(profile), payload(profile)).joinToString(" ") { it.value }
    }

    /** Why [capability] is not offered for the profile's game, when its adapter has a specific reason; otherwise null. */
    @JvmStatic
    fun unavailableReason(profile: GameProfiles.Effective?, capability: String): String? {
        val adapter = findForProfile(profile) ?: return null
        return adapter.unavailableReason(linuxProfile(profile), GameCapability(capability), payload(profile))
    }

    /** The game's settings file (through the profile's user-data links), or null when there is no adapter or it cannot be located. */
    @JvmStatic
    fun settingsFile(profile: GameProfiles.Effective?): File? {
        val root = profile?.rootHost ?: return null
        val links = profile.userData?.links ?: return null
        val adapter = findForProfile(profile) ?: return null
        val path = adapter.gameSettings()?.settingsFile(root.path, links) ?: return null
        return File(path)
    }

    /** The arguments to start the program with under an emulator; the options' own when the program is no known game. */
    @JvmStatic
    fun emulatedArguments(container: Container, program: File?, runsOnFex: Boolean, options: LinuxLaunchOptions): List<String> {
        val adapter = forLinuxProgram(program?.path) ?: return options.args
        return adapter.emulatedArguments(container, program, runsOnFex, options)
    }

    /** What the direct FEX bridge needs to start the Steam game [appId], when a game adapter knows it; null otherwise. */
    @JvmStatic
    fun steamBridgeGame(appId: String): SteamBridgeGame? =
        (registry.find(GameRef(ProgramRoutes.LINUX, steamAppId = appId)) as? SteamGameAdapter)?.steamBridgeGame()

    private fun findForProfile(profile: GameProfiles.Effective?): GameAdapter? {
        if (profile?.profile == null) return null
        return registry.find(linuxProfile(profile))
    }
}
