package com.skynetemu.app.launch.linux

import com.skynetemu.app.games.GameAdapters

/**
 * A Steam game the direct FEX bridge may start (inventory variant L7): its install folder, its x86-64 executable and what it needs
 * around it. Plain data; nothing here is read from a device.
 */
data class SteamBridgeGame(
    val appId: String,
    val folder: String,
    /** The executable, relative to the install folder. */
    val executable: String,
    /** The start script that stands for the executable in Steam's request (Feral's), or null. */
    val script: String?,
    /**
     * Whether the game sees the Steam client's shared memory (/dev/shm); without it the game's Steam API fails to start and the game
     * runs without Steam.
     */
    val steamIpc: Boolean,
    /** The folders of the install that carry the game's own libraries, relative to it ("" is the install folder itself). */
    val libraryDirs: List<String>,
    /** Old libraries it needs from the Steam Linux Runtime (scout), as paths in that runtime. */
    val legacyLibraries: List<String> = emptyList(),
    /** The working directory relative to the install folder, or null for the executable's own folder. */
    val workingDir: String? = null,
    /** Variables the game's own start script sets, as KEY=VALUE. */
    val environment: List<String> = emptyList(),
    /** Libraries taken from Valve's sniper runtime (names without the minor version) for a game built against its older userland. */
    val sniperLibraries: List<String> = emptyList(),
    /** Extra guest libraries (from assets/linux-shim) to preload for this game only. */
    val preloads: List<String> = emptyList(),
    /** Libraries (built for Android) preloaded into the FEX host process itself, bionic FEX only. */
    val hostPreloads: List<String> = emptyList(),
    /** Whether the guest's /root is the Linux home (the paths the Steam client hands out, such as the game's user data folder). */
    val mapRoot: Boolean = false,
) {
    /** The game's own library folders under [gameRoot], joined as a library path. */
    fun libraryPath(gameRoot: String): String {
        val path = StringBuilder()
        for (dir in libraryDirs) path.append(if (path.isEmpty()) "" else ":").append(if (dir.isEmpty()) gameRoot else "$gameRoot/$dir")
        return path.toString()
    }
}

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
