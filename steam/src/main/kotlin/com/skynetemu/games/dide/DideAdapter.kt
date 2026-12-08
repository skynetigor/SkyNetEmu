package com.skynetemu.games.dide

import com.skynetemu.app.games.SteamGameAdapter
import com.skynetemu.app.launch.linux.SteamBridgeGame
import com.skynetemu.core.api.games.GameRef
import com.skynetemu.core.api.routing.AdapterId

/**
 * DIDE (Steam app 383150) as the direct FEX bridge starts it: slice 5c moved here its entry of the `SteamBridgeGames` table, values unchanged. It matches
 * only by the Steam app id, never by a program path, so it cannot match another game's reference.
 */
object DideAdapter : SteamGameAdapter {
    override val id = AdapterId("dide")

    const val STEAM_APP_ID = "383150"

    override fun matches(ref: GameRef): Boolean = ref.steamAppId == STEAM_APP_ID

    override fun steamBridgeGame(): SteamBridgeGame = GAME

    private val GAME: SteamBridgeGame =
        SteamBridgeGame(
            "383150", "DIDE", "DeadIslandGame", null, false, listOf(""),
            listOf("lib/x86_64-linux-gnu/libpng12.so.0", "usr/lib/x86_64-linux-gnu/libGLEW.so.1.10"),
        )
}
