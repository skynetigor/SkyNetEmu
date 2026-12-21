package com.skynetemu.games.metroexodus

import com.skynetemu.app.launch.linux.SteamBridgeInputs
import com.skynetemu.app.launch.linux.SteamBridgePlanner
import com.skynetemu.app.launch.linux.SteamBridgeVariant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the Steam bridge plans for Metro Exodus on each variant: the Box64 route's libraries and process variables, and that the FEX route is left as it was. */
class MetroExodusBridgePlanTest {
    private val game = MetroExodusAdapter.steamBridgeGame()
    private val names = listOf(
        "libskysysv_x64.so", "libskyplatform_x64.so", "libskysockets_x64.so", "libskyshim_x64.so", "libcefnosb_x64.so", "libskypathmap_x64.so",
        "libskymetrofix_x64.so", "libskyglob_x64.so", "libskysigsys.so",
    )

    /** The session's own guest preloads, as the Steam client's session hands them over. */
    private val session = mapOf("BOX64_LD_PRELOAD" to "/a/libskyshim_x64.so:/a/libcefnosb_x64.so")

    private fun inputs(variant: SteamBridgeVariant) = SteamBridgeInputs(
        variant = variant, game = game, command = listOf("/g/Metro Exodus/MetroExodus"), overrides = emptyMap(), sessionEnv = session,
        extraEnvText = null, assets = names.associateWith { "/a/$it" }, home = "/h", gameRoot = "/g/Metro Exodus",
        executable = "/g/Metro Exodus/MetroExodus", steam = "/h/.local/share/Steam", directory = "/f/linux-session/direct-fex", rt = "/rt",
        filesDir = "/f", imageFsRoot = "/i", sessionShmDir = "/shm", rootfsDir = "/rootfs", emulatorBinary = null, fexConfigJson = null,
        scoutPresent = emptySet(), realFilesInTheWay = emptySet(), sniper = emptyMap(),
    )

    @Test fun box64NeedsItsOwnLibrariesAndBuild() {
        val required = SteamBridgePlanner.requiredAssets(SteamBridgeVariant.BOX64_BIONIC, game)
        assertTrue(required.containsAll(listOf("libskysysv_x64.so", "libskymetrofix_x64.so", "libskyglob_x64.so", "libskysigsys.so")))
        assertEquals("box64-bionic-main", game.box64Binary)
    }

    @Test fun box64LeavesOutTheSessionsGamepadAndCefShims() {
        val plan = SteamBridgePlanner.plan(inputs(SteamBridgeVariant.BOX64_BIONIC))
        assertFalse(plan.childEnvironment["BOX64_LD_PRELOAD"]!!.contains("libskyshim_x64"))
        assertFalse(plan.childEnvironment["BOX64_LD_PRELOAD"]!!.contains("libcefnosb_x64"))
    }

    @Test fun box64PreloadsTheGameLibrariesBeforeTheSharedMemoryShim() {
        val plan = SteamBridgePlanner.plan(inputs(SteamBridgeVariant.BOX64_BIONIC))
        assertEquals("/a/libskymetrofix_x64.so:/a/libskyglob_x64.so:/a/libskysysv_x64.so", plan.childEnvironment["BOX64_LD_PRELOAD"])
        // the FEX route's SDL redirection must not reach Box64 (its path does not exist there)
        assertFalse(plan.childEnvironment.containsKey("SDL_DYNAMIC_API"))
        assertEquals("1", plan.childEnvironment["DISABLE_VK_LAYER_VALVE_steam_fossilize_1"])
    }

    @Test fun box64ProcessGetsTheSigsysHandlerAndItsVariables() {
        val arguments = SteamBridgePlanner.plan(inputs(SteamBridgeVariant.BOX64_BIONIC)).arguments
        assertTrue(arguments.contains("LD_PRELOAD=/a/libskysigsys.so"))
        assertTrue(arguments.contains("SKY_SIGSYS_ROBUST_LIST=1"))
        assertTrue(arguments.contains("BOX64_SSE_FLUSHTO0=1"))
    }

    @Test fun fexKeepsItsSdlRedirectionAndGetsNoBox64Variables() {
        val plan = SteamBridgePlanner.plan(inputs(SteamBridgeVariant.FEX_BIONIC))
        assertEquals("/usr/lib/x86_64-linux-gnu/libSDL2-2.0.so.0", plan.childEnvironment["SDL_DYNAMIC_API"])
        assertTrue(plan.childPreload.contains("/a/libskymetrofix_x64.so"))
        assertFalse(plan.childPreload.contains("/a/libskyglob_x64.so"))
        assertFalse(plan.arguments.any { it.startsWith("LD_PRELOAD=") || it.startsWith("SKY_SIGSYS") })
        // the session's own value is passed through untouched
        assertEquals("/a/libskyshim_x64.so:/a/libcefnosb_x64.so", plan.childEnvironment["BOX64_LD_PRELOAD"])
        assertFalse(SteamBridgePlanner.requiredAssets(SteamBridgeVariant.FEX_BIONIC, game).contains("libskysigsys.so"))
    }
}
