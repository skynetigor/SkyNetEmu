package com.skynetemu.app.games

import com.skynetemu.app.launch.linux.SteamBridgeGame
import com.skynetemu.core.api.games.GameAdapter

/** A game adapter for a Steam game the direct FEX bridge starts: it supplies the game's folder, entry point, libraries, environment and shims. */
interface SteamGameAdapter : GameAdapter {
    fun steamBridgeGame(): SteamBridgeGame
}
