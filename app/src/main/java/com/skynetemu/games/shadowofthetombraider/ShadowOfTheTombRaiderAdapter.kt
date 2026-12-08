package com.skynetemu.games.shadowofthetombraider

import com.skynetemu.app.games.SteamGameAdapter
import com.skynetemu.app.launch.linux.SteamBridgeGame
import com.skynetemu.core.api.games.GameRef
import com.skynetemu.core.api.routing.AdapterId

/**
 * Shadow of the Tomb Raider (Steam app 750920) as the direct FEX bridge starts it: slice 5c moved here its entry of the `SteamBridgeGames` table, values unchanged. It matches
 * only by the Steam app id, never by a program path, so it cannot match another game's reference.
 */
object ShadowOfTheTombRaiderAdapter : SteamGameAdapter {
    override val id = AdapterId("shadowofthetombraider")

    const val STEAM_APP_ID = "750920"

    override fun matches(ref: GameRef): Boolean = ref.steamAppId == STEAM_APP_ID

    override fun steamBridgeGame(): SteamBridgeGame = GAME

    private val GAME: SteamBridgeGame =
        SteamBridgeGame("750920", "Shadow of the Tomb Raider", "bin/ShadowOfTheTombRaider", "ShadowOfTheTombRaider.sh", true, listOf("lib", "bin"))
}
