package com.skynetemu.games.metroexodus

import com.skynetemu.app.games.SteamGameAdapter
import com.skynetemu.app.launch.linux.SteamBridgeGame
import com.skynetemu.core.api.games.GameRef
import com.skynetemu.core.api.routing.AdapterId

/**
 * Metro Exodus (Steam app 412020) as the direct FEX bridge starts it: slice 5c moved here its entry of the `SteamBridgeGames` table, values unchanged. It matches
 * only by the Steam app id, never by a program path, so it cannot match another game's reference.
 */
object MetroExodusAdapter : SteamGameAdapter {
    override val id = AdapterId("metroexodus")

    const val STEAM_APP_ID = "412020"

    override fun matches(ref: GameRef): Boolean = ref.steamAppId == STEAM_APP_ID

    override fun steamBridgeGame(): SteamBridgeGame = GAME

    private val GAME: SteamBridgeGame =
        // 4A's native Vulkan port: Steam starts the ELF itself, whose SteamStub DRM needs the client.
        SteamBridgeGame(
            "412020", "Metro Exodus", "MetroExodus", null, true, listOf(""),
            environment = listOf(
                // The game ships SDL 2.0.8: its Vulkan load/unload/load of libvulkan makes FEX link the Vulkan thunk library twice at one
                // address ("Input address for AddThunkTrampoline is already linked elsewhere"), and the second copy stays unset (null call,
                // SIGSEGV 4 s in). The root filesystem's SDL (2.30) takes over the game's SDL calls (SDL's dynamic API).
                "SDL_DYNAMIC_API=/usr/lib/x86_64-linux-gnu/libSDL2-2.0.so.0",
                // Steam's arm64 Vulkan layers were in a vkCreatePipelineCache crash of an earlier trial.
                "DISABLE_VK_LAYER_VALVE_steam_fossilize_1=1",
                "DISABLE_VK_LAYER_VALVE_steam_overlay_1=1",
            ),
            // Build 6544595 uses objects from its own TLSF heap before all their fields are set, so the heap must hand out zeroed memory
            // (patched in at run time; another build is left alone); also 8 MB thread stacks and FTZ/DAZ in every thread.
            preloads = listOf("libskymetrofix_x64.so"),
        )
}
