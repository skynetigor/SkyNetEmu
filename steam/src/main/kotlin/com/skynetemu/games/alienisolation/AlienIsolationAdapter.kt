package com.skynetemu.games.alienisolation

import com.skynetemu.app.games.SteamGameAdapter
import com.skynetemu.app.launch.linux.SteamBridgeGame
import com.skynetemu.core.api.games.GameRef
import com.skynetemu.core.api.routing.AdapterId

/**
 * Alien: Isolation (Steam app 214490) as the direct FEX bridge starts it: slice 5c moved here its entry of the `SteamBridgeGames` table, values unchanged. It matches
 * only by the Steam app id, never by a program path, so it cannot match another game's reference.
 */
object AlienIsolationAdapter : SteamGameAdapter {
    override val id = AdapterId("alienisolation")

    const val STEAM_APP_ID = "214490"

    override fun matches(ref: GameRef): Boolean = ref.steamAppId == STEAM_APP_ID

    override fun steamBridgeGame(): SteamBridgeGame = GAME

    private val GAME: SteamBridgeGame =
        // The game bundles OpenSSL 1.0, ICU 51 and curl; what the Ubuntu root filesystem lacks (libpcre 3, SDL2_image, libidn, librtmp, libldap
        // and the Heimdal Kerberos stack under them) comes from the scout runtime.
        SteamBridgeGame(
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
        )
}
