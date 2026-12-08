package com.skynetemu.games.metroexodus

import com.skynetemu.app.games.SteamGameAdapter
import com.skynetemu.app.launch.linux.SteamBridgeGame
import com.skynetemu.core.api.games.GameRef
import com.skynetemu.core.api.routing.AdapterId

/**
 * Metro Exodus (Steam app 412020) as the direct FEX bridge starts it: slice 5c moved here its entry of the `SteamBridgeGames` table, values unchanged. It matches
 * only by the Steam app id, never by a program path, so it cannot match another game's reference.
 */
object MetroExodusAdapter : SteamGameAdapter {
    override val id = AdapterId("metroexodus")

    const val STEAM_APP_ID = "412020"

    override fun matches(ref: GameRef): Boolean = ref.steamAppId == STEAM_APP_ID

    override fun steamBridgeGame(): SteamBridgeGame = GAME

    private val GAME: SteamBridgeGame =
        // 4A's native Vulkan port: Steam starts the ELF itself, whose SteamStub DRM needs the client.
        SteamBridgeGame("412020", "Metro Exodus", "MetroExodus", null, true, listOf(""))
}
