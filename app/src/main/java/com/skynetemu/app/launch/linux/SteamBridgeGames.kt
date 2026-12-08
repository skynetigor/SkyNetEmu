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
 * The games the bridge starts (Counter-Strike 2 is its adapter's, see Cs2Adapter; the other five are here), and the variables the Steam launcher may hand over. This table is where the bridge's game-specific rules
 * live (library folders, scout and sniper libraries, per-game shims, CS2's TSO switches, the working directories).
 *
 * TODO(phase 3, game adapters): these rules belong to per-game adapters (a game's folder, entry point, libraries, environment and shims as
 * the adapter's contribution to the launch). They are kept as one table of data on purpose until that layer exists; do not grow this
 * file with new games, and do not add behaviour here.
 */
object SteamBridgeGames {
    /** The variables a launch request may override (everything else is refused). */
    @JvmField
    val VARIABLES: List<String> = listOf(
        "FEX_TSOENABLED", "FEX_VECTORTSOENABLED", "FEX_MEMCPYSETTSOENABLED",
        "FEX_HALFBARRIERTSOENABLED", "FEX_X87REDUCEDPRECISION", "FEX_MULTIBLOCK",
        "FEX_DYNAMICL1CACHE", "FEX_SMCCHECKS", "FEX_DISABLEL2CACHE", "FEX_DYNAMICL1CACHEINCREASECOUNTHEURISTIC", "FEX_DYNAMICL1CACHEDECREASECOUNTHEURISTIC",
        "TU_DEBUG", "MESA_VK_WSI_DEBUG", "MESA_SHADER_CACHE_DISABLE", "MESA_SHADER_CACHE_MAX_SIZE", "LD_LIBRARY_PATH",
    )

    private val feral = listOf("lib", "bin")

    private val games: Map<String, SteamBridgeGame> = linkedMapOf(
        "391220" to SteamBridgeGame(
            "391220", "Rise of the Tomb Raider", "bin/RiseOfTheTombRaider", "RiseOfTheTombRaider.sh", false, feral,
            listOf("usr/lib/x86_64-linux-gnu/libgconf-2.so.4", "usr/lib/x86_64-linux-gnu/libdbus-glib-1.so.2"),
        ),
        "750920" to SteamBridgeGame("750920", "Shadow of the Tomb Raider", "bin/ShadowOfTheTombRaider", "ShadowOfTheTombRaider.sh", true, feral),
        // The game bundles OpenSSL 1.0, ICU 51 and curl; what the Ubuntu root filesystem lacks (libpcre 3, SDL2_image, libidn, librtmp, libldap
        // and the Heimdal Kerberos stack under them) comes from the scout runtime.
        "214490" to SteamBridgeGame(
            "214490", "Alien Isolation", "bin/AlienIsolation", "AlienIsolation.sh", true, listOf("lib/x86_64", "bin"),
            listOf(
                "usr/lib/x86_64-linux-gnu/libSDL2_image-2.0.so.0",
                "usr/lib/x86_64-linux-gnu/libasn1.so.8",
                "usr/lib/x86_64-linux-gnu/libgssapi.so.3",
                "usr/lib/x86_64-linux-gnu/libhcrypto.so.4",
                "usr/lib/x86_64-linux-gnu/libheimbase.so.1",
                "usr/lib/x86_64-linux-gnu/libheimntlm.so.0",
                "usr/lib/x86_64-linux-gnu/libhogweed.so.4",
                "usr/lib/x86_64-linux-gnu/libhx509.so.5",
                "usr/lib/x86_64-linux-gnu/libidn.so.11",
                "usr/lib/x86_64-linux-gnu/libkrb5.so.26",
                "usr/lib/x86_64-linux-gnu/liblber-2.4.so.2",
                "usr/lib/x86_64-linux-gnu/libldap_r-2.4.so.2",
                "usr/lib/x86_64-linux-gnu/libnettle.so.6",
                "lib/x86_64-linux-gnu/libpcre.so.3",
                "usr/lib/x86_64-linux-gnu/libroken.so.18",
                "usr/lib/x86_64-linux-gnu/librtmp.so.0",
                "usr/lib/x86_64-linux-gnu/libwind.so.0",
            ),
        ),
        "383150" to SteamBridgeGame(
            "383150", "DIDE", "DeadIslandGame", null, false, listOf(""),
            listOf("lib/x86_64-linux-gnu/libpng12.so.0", "usr/lib/x86_64-linux-gnu/libGLEW.so.1.10"),
        ),
        // 4A's native Vulkan port: Steam starts the ELF itself, whose SteamStub DRM needs the client.
        "412020" to SteamBridgeGame("412020", "Metro Exodus", "MetroExodus", null, true, listOf("")),
    )

    /** The game of [appId]: its adapter's (Counter-Strike 2) or the table's. */
    @JvmStatic
    operator fun get(appId: String): SteamBridgeGame? = GameAdapters.steamBridgeGame(appId) ?: games[appId]
}
