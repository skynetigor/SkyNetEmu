package com.skynetemu.games.cs2

import com.skynetemu.app.games.SteamGameAdapter
import com.skynetemu.app.launch.linux.SteamBridgeGame
import com.skynetemu.core.api.games.GameRef
import com.skynetemu.core.api.routing.AdapterId
import com.skynetemu.core.api.routing.GameId

/**
 * Counter-Strike 2 (Steam app 730) as the direct FEX bridge starts it. Slice 3b moved here what `SteamBridgeGames` held for it: install
 * folder, entry point, library folders, sniper libraries, TSO switches, the cs2fix and host pool shims. It matches only by the Steam app
 * id or the registry profile id, never by a program path, so it cannot match a BeamNG reference.
 * Every fix for this game belongs here or in what the adapter hands out, so that no other game is touched; `libskycs2fix_x64.so` (the
 * preload below) holds the Vulkan subgroup repair, the browser-socket fallback and a `dlopen` filter that keeps the rootfs's RenderDoc out of the
 * game (RenderDoc breaks into the debugger when the supervisor's ptrace gives the game a TracerPid: exit 133).
 * Not moved: the `cs2.sh` rewrite and the sniper library links in assets/linux/skynet-launcher.sh (shell text on the device).
 */
object Cs2Adapter : SteamGameAdapter {
    override val id = AdapterId("cs2")

    const val STEAM_APP_ID = "730"
    private val PROFILE = GameId("counter-strike-2")

    override fun matches(ref: GameRef): Boolean = ref.steamAppId == STEAM_APP_ID || ref.gameId == PROFILE

    override fun steamBridgeGame(): SteamBridgeGame = GAME

    private val GAME: SteamBridgeGame =
        // cs2.sh (patched copy in the launcher) only sets these and starts the ELF from game/; SKY_MMAP32_GUARD is the shim's switch
        // for the game's oversized MAP_32BIT probe.
        SteamBridgeGame(
            "730", "Counter-Strike Global Offensive", "game/bin/linuxsteamrt64/cs2", "game/cs2.sh", true,
            listOf("game/bin/linuxsteamrt64"),
            workingDir = "game",
            environment = listOf(
                "ENABLE_PATHMATCH=1", "SDL_VIDEO_DRIVER=x11", "SKY_MMAP32_GUARD=1",
                // CS2's lock-free lists (libtier0) crash under FEX without TSO emulation; the arm64 Steam client has no browser host for the game's
                // chrome_ipc connect (its failure fires Valve's asserts, whose minidump code faults inside FEX): see cs2fix.c.
                "FEX_TSOENABLED=1", "FEX_VECTORTSOENABLED=1", "FEX_MEMCPYSETTSOENABLED=1", "FEX_HALFBARRIERTSOENABLED=1", "SKY_CS2FIX_SOCKET=1",
                // Cross86 (Vulkan through Venus): the guest driver's fence feedback adds command buffers to the game's vkQueueSubmit2 that the
                // Venus render server rejects ("vkQueueSubmit2 resulted in CS error", or a NULL command buffer in the wrapper's vkQueueSubmit
                // when more than one ring runs), which killed the game about a minute into play, every time. Without it: 180 s runs, no crash.
                // The other Venus switches (semaphore, event, query feedback, one ring) were not needed. Unused by the FEX and Box64 routes.
                "VN_PERF=no_fence_feedback",
            ),
            preloads = listOf("libskycs2fix_x64.so"),
            mapRoot = true,
            // ~30,000 live 32 KiB blocks of the Turnip driver (retained NIR) cost scudo three mappings each and exhaust vm.max_map_count (65,530).
            hostPreloads = listOf("libskyhostpool.so"),
            // The game's own libmpg123 is older and has no mpg123_info2, which the rootfs's libsndfile (so libpulse) needs: no sound device at all.
            // Loaded first, the rootfs's newer copy answers for both.
            ownPreloads = listOf("/usr/lib/x86_64-linux-gnu/libmpg123.so.0"),
            sniperLibraries = listOf("libfribidi.so.0", "libthai.so.0", "libdatrie.so.1", "libharfbuzz.so.0", "libgraphite2.so.3", "libpixman-1.so.0"),
        )
}
