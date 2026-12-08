package com.skynetemu.app.platform

import com.skynetemu.app.launch.linux.SteamBridgeGame
import com.skynetemu.app.launch.linux.SteamBridgeGames
import com.skynetemu.core.api.GameLauncher
import com.skynetemu.core.api.LaunchHost

/**
 * Starts Steam programs: the client (`steam://client`) and its games (`steam://rungameid/<id>`). A Steam session is a Linux session, so
 * the start is the Linux one (the L7 and L8 planners sit behind it); what Steam adds is the launch rules of the direct FEX bridge, kept
 * here as data: the variables a request may override ([BRIDGE_VARIABLES]) and the games it may start ([bridgeGame]).
 */
class SteamGameLauncher : GameLauncher {
    override fun start(host: LaunchHost) = host.asPlatformHost().startLinuxEnvironment()

    companion object {
        /**
         * The variables a direct FEX launch request may override; the bridge refuses anything else. Order matters only for the count limit.
         *
         * DUPLICATED ON PURPOSE: the native client `app/src/main/cpp/winlator/direct_fex_client.c` (array `variables` in `main`) sends exactly
         * these variables, in this order, from the Steam client's environment. That file is native code that was not touched in this slice, so
         * the two lists are kept equal by hand: change both together.
         */
        @JvmField
        val BRIDGE_VARIABLES: List<String> = listOf(
            "FEX_TSOENABLED", "FEX_VECTORTSOENABLED", "FEX_MEMCPYSETTSOENABLED",
            "FEX_HALFBARRIERTSOENABLED", "FEX_X87REDUCEDPRECISION", "FEX_MULTIBLOCK",
            "FEX_DYNAMICL1CACHE", "FEX_SMCCHECKS", "FEX_DISABLEL2CACHE", "FEX_DYNAMICL1CACHEINCREASECOUNTHEURISTIC", "FEX_DYNAMICL1CACHEDECREASECOUNTHEURISTIC",
            "TU_DEBUG", "MESA_VK_WSI_DEBUG", "MESA_SHADER_CACHE_DISABLE", "MESA_SHADER_CACHE_MAX_SIZE", "LD_LIBRARY_PATH",
        )

        /** The game of a Steam app id the bridge may start (its adapter's or the table's), or null: the bridge refuses unknown games. */
        @JvmStatic
        fun bridgeGame(appId: String): SteamBridgeGame? = SteamBridgeGames[appId]
    }
}
