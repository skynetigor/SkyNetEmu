package com.skynetemu.app.platform

import com.skynetemu.core.api.GameLauncher
import com.skynetemu.core.api.PlatformFlavor
import com.skynetemu.steam.SteamPrograms

/**
 * Steam (decision D5: Linux only, never Windows). A specialisation of [LinuxPlatform]: it launches the same way (the existing Linux
 * code, with the L7 and L8 planners behind it) and adds what only Steam has: the program addresses of the client and of its games,
 * and the app id they carry. Nothing on the Windows path sees this class.
 *
 * The program-address rules ([SteamPrograms]), the game adapters and the bridge and client planners live in the `:steam` module; this
 * class stays in `:app` because it extends [LinuxPlatform]. The Steam UI, the library sync and the downloads still sit in
 * `com.winlator.cmod.steam` and `LinuxSteamGames` (phases 6 and later).
 */
class SteamLinuxPlatform(
    private val containerService: SteamContainers = SteamContainerService(),
    private val shortcutService: SteamShortcuts = SteamShortcutService(),
) : LinuxPlatform() {
    override val flavor: PlatformFlavor get() = FLAVOR

    /** Finding, creating and marking the managed Steam container. */
    fun containers(): SteamContainers = containerService

    /** The Steam client's own shortcut and the shortcuts of the games installed in Steam. */
    fun shortcuts(): SteamShortcuts = shortcutService

    /** The Linux start, plus the direct FEX bridge's launch rules as data. */
    override fun launcher(): GameLauncher = SteamGameLauncher()

    /** The shortcut program of the Steam client itself (not a file). */
    fun isClient(path: String?): Boolean = SteamPrograms.isClient(path)

    /** The shortcut program of a game installed in the container's Steam, started through the client. */
    fun isGame(path: String?): Boolean = SteamPrograms.isGame(path)

    /** The Steam app id of a game program; call only when [isGame] is true. */
    fun appId(path: String): String = SteamPrograms.appId(path)

    /** Whether the program belongs to Steam at all (the client or one of its games). */
    fun owns(path: String?): Boolean = SteamPrograms.owns(path)

    companion object {
        val FLAVOR = PlatformFlavor("steam")
        const val CLIENT_PROGRAM = SteamPrograms.CLIENT_PROGRAM
        const val GAME_PREFIX = SteamPrograms.GAME_PREFIX
    }
}
