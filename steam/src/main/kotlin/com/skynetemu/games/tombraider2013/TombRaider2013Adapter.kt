package com.skynetemu.games.tombraider2013

import com.skynetemu.app.games.SteamGameAdapter
import com.skynetemu.app.launch.linux.SteamBridgeGame
import com.skynetemu.core.api.games.GameRef
import com.skynetemu.core.api.routing.AdapterId
import com.skynetemu.core.api.routing.GameId

/**
 * Tomb Raider (2013, Steam app 203160), Feral's 32-bit Linux port, as the bridge starts it. Steam starts `TombRaider.sh`, which looks for the certificates, preloads a small library
 * that keeps the game's threads from asking for too small a stack, and starts `bin/TombRaider` in its own folder.
 */
object TombRaider2013Adapter : SteamGameAdapter {
    override val id = AdapterId("tomb-raider-2013")

    const val STEAM_APP_ID = "203160"
    private val PROFILE = GameId("tomb-raider-2013")

    override fun matches(ref: GameRef): Boolean = ref.steamAppId == STEAM_APP_ID || ref.gameId == PROFILE

    override fun steamBridgeGame(): SteamBridgeGame = GAME

    private val GAME: SteamBridgeGame =
        SteamBridgeGame(
            STEAM_APP_ID, "Tomb Raider", "bin/TombRaider", "TombRaider.sh", true, listOf("lib/i686", "bin"),
            workingDir = "bin",
            environment = listOf("SSL_CERT_FILE=/etc/ssl/certs/ca-certificates.crt"),
            mapRoot = true,
            is32 = true,
            ownPreloads = listOf("libminimum_thread_stack_size_wrapper.so"),
        )
}
