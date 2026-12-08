package com.skynetemu.app.launch.linux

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
 * The six games the bridge starts, and the variables the Steam launcher may hand over. This table is where the bridge's game-specific rules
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
        // cs2.sh (patched copy in the launcher) only sets these and starts the ELF from game/; SKY_MMAP32_GUARD is the shim's switch
        // for the game's oversized MAP_32BIT probe.
        "730" to SteamBridgeGame(
            "730", "Counter-Strike Global Offensive", "game/bin/linuxsteamrt64/cs2", "game/cs2.sh", true,
            listOf("game/bin/linuxsteamrt64"),
            workingDir = "game",
            environment = listOf(
                "ENABLE_PATHMATCH=1", "SDL_VIDEO_DRIVER=x11", "SKY_MMAP32_GUARD=1",
                // CS2's lock-free lists (libtier0) crash under FEX without TSO emulation; the arm64 Steam client has no browser host for the game's
                // chrome_ipc connect (its failure fires Valve's asserts, whose minidump code faults inside FEX): see cs2fix.c.
                "FEX_TSOENABLED=1", "FEX_VECTORTSOENABLED=1", "FEX_MEMCPYSETTSOENABLED=1", "FEX_HALFBARRIERTSOENABLED=1", "SKY_CS2FIX_SOCKET=1",
            ),
            preloads = listOf("libskycs2fix_x64.so"),
            mapRoot = true,
            // ~30,000 live 32 KiB blocks of the Turnip driver (retained NIR) cost scudo three mappings each and exhaust vm.max_map_count (65,530).
            hostPreloads = listOf("libskyhostpool.so"),
            sniperLibraries = listOf("libfribidi.so.0", "libthai.so.0", "libdatrie.so.1", "libharfbuzz.so.0", "libgraphite2.so.3", "libpixman-1.so.0"),
        ),
        // 4A's native Vulkan port: Steam starts the ELF itself, whose SteamStub DRM needs the client.
        "412020" to SteamBridgeGame("412020", "Metro Exodus", "MetroExodus", null, true, listOf("")),
    )

    @JvmStatic
    operator fun get(appId: String): SteamBridgeGame? = games[appId]
}
