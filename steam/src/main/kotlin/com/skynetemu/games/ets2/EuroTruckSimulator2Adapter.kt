package com.skynetemu.games.ets2

import com.skynetemu.app.games.SteamGameAdapter
import com.skynetemu.app.launch.linux.SteamBridgeGame
import com.skynetemu.core.api.games.GameRef
import com.skynetemu.core.api.routing.AdapterId

/**
 * Euro Truck Simulator 2 (Steam app 227300) as the direct FEX bridge starts it. The native build keeps its one program and its libraries (libsteam_api,
 * FMOD) in `bin/linux_x64`; the top of the folder has only data archives. It matches only by the Steam app id.
 *
 * Why it needs the bridge: the Steam client library the game loads for the app's own Steam sign-in asks for the thread's robust-futex list, which
 * Android's seccomp filter kills; the bridge's FEX host process has the syscall shim preloaded (the generic glibc route has not, and Box64 there ends with
 * SIGSEGV right after the game allocates its memory pool).
 */
object EuroTruckSimulator2Adapter : SteamGameAdapter {
    override val id = AdapterId("ets2")

    const val STEAM_APP_ID = "227300"

    override fun matches(ref: GameRef): Boolean = ref.steamAppId == STEAM_APP_ID

    override fun steamBridgeGame(): SteamBridgeGame = GAME

    private val GAME: SteamBridgeGame =
        SteamBridgeGame("227300", "Euro Truck Simulator 2", "bin/linux_x64/eurotrucks2", null, true, listOf("bin/linux_x64"), gamepadInDevInput = true)
}
