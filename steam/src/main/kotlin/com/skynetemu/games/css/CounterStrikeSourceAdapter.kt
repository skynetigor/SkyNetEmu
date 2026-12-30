package com.skynetemu.games.css

import com.skynetemu.app.games.SteamGameAdapter
import com.skynetemu.app.launch.linux.SteamBridgeGame
import com.skynetemu.core.api.games.GameRef
import com.skynetemu.core.api.routing.AdapterId
import com.skynetemu.core.api.routing.GameId

/**
 * Counter-Strike: Source (Steam app 240), the 64-bit Linux build, as the direct FEX bridge starts it. Steam starts `cstrike.sh`, which only works out the names of the program
 * (`cstrike_linux64`) and of its library folder (`bin/linux64`), sets the variable below and starts the program in the install folder.
 */
object CounterStrikeSourceAdapter : SteamGameAdapter {
    override val id = AdapterId("counter-strike-source")

    const val STEAM_APP_ID = "240"
    private val PROFILE = GameId("counter-strike-source")

    override fun matches(ref: GameRef): Boolean = ref.steamAppId == STEAM_APP_ID || ref.gameId == PROFILE

    override fun steamBridgeGame(): SteamBridgeGame = GAME

    private val GAME: SteamBridgeGame =
        SteamBridgeGame(
            "240", "Counter-Strike Source", "cstrike_linux64", "cstrike.sh", true, listOf("bin/linux64", "cstrike/bin/linux64"),
            workingDir = "",
            environment = listOf("__GL_THREADED_OPTIMIZATIONS=1"),
            mapRoot = true,
        )
}
