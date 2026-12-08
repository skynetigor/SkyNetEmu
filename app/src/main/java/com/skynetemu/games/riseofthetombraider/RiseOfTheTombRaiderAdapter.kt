package com.skynetemu.games.riseofthetombraider

import com.skynetemu.app.games.SteamGameAdapter
import com.skynetemu.app.launch.linux.SteamBridgeGame
import com.skynetemu.core.api.games.GameRef
import com.skynetemu.core.api.routing.AdapterId

/**
 * Rise of the Tomb Raider (Steam app 391220) as the direct FEX bridge starts it: slice 5c moved here its entry of the `SteamBridgeGames` table, values unchanged. It matches
 * only by the Steam app id, never by a program path, so it cannot match another game's reference.
 */
object RiseOfTheTombRaiderAdapter : SteamGameAdapter {
    override val id = AdapterId("riseofthetombraider")

    const val STEAM_APP_ID = "391220"

    override fun matches(ref: GameRef): Boolean = ref.steamAppId == STEAM_APP_ID

    override fun steamBridgeGame(): SteamBridgeGame = GAME

    private val GAME: SteamBridgeGame =
        SteamBridgeGame(
            "391220", "Rise of the Tomb Raider", "bin/RiseOfTheTombRaider", "RiseOfTheTombRaider.sh", false, listOf("lib", "bin"),
            listOf("usr/lib/x86_64-linux-gnu/libgconf-2.so.4", "usr/lib/x86_64-linux-gnu/libdbus-glib-1.so.2"),
        )
}
