package com.skynetemu.app.launch.linux

import com.skynetemu.app.games.GameAdapters

/**
 * The Steam games the bridge starts are their adapters' (`com.skynetemu.games.<game>`, found through `GameAdapters`); the variables the
 * launcher may hand over live in `SteamGameLauncher.BRIDGE_VARIABLES`. The bridge's game-specific rules (library folders, scout and
 * sniper libraries, per-game shims, CS2's TSO switches, the working directories) are each adapter's data.
 */
object SteamBridgeGames {
    /** The game of [appId]: its adapter's, or null when no adapter knows it (the bridge refuses unknown games). */
    @JvmStatic
    operator fun get(appId: String): SteamBridgeGame? = GameAdapters.steamBridgeGame(appId)
}
