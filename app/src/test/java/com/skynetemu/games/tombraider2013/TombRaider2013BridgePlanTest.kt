package com.skynetemu.games.tombraider2013

import com.skynetemu.app.launch.linux.SteamBridgeInputs
import com.skynetemu.app.launch.linux.SteamBridgePlanner
import com.skynetemu.app.launch.linux.SteamBridgeVariant
import com.skynetemu.core.api.PlanEffect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A 32-bit Steam game on bionic: only 32-bit guest libraries, Steam's 32-bit client library, and OpenGL on the GPU as the chosen card. */
class TombRaider2013BridgePlanTest {
    private val game = TombRaider2013Adapter.steamBridgeGame()
    private val assets = SteamBridgePlanner.requiredAssets(SteamBridgeVariant.FEX_BIONIC, game)

    private fun plan(vendor: String) = SteamBridgePlanner.plan(SteamBridgeInputs(
        variant = SteamBridgeVariant.FEX_BIONIC, game = game, command = listOf("/g/Tomb Raider/bin/TombRaider"), overrides = emptyMap(),
        sessionEnv = mapOf("SKY_FEX_GL_VENDOR" to vendor), extraEnvText = null, assets = assets.associateWith { "/a/$it" }, home = "/h", gameRoot = "/g/Tomb Raider",
        executable = "/g/Tomb Raider/bin/TombRaider", steam = "/h/.local/share/Steam", directory = "/f/direct-fex", rt = "/rt", filesDir = "/f", imageFsRoot = "/i",
        sessionShmDir = "/shm", rootfsDir = "/rootfs", scoutPresent = game.legacyLibraries.map { "/h/.local/share/Steam/steamapps/common/SteamLinuxRuntime/steam-runtime/$it" }.toSet(),
        realFilesInTheWay = emptySet(), sniper = emptyMap(), clientLibraries = "/h/.skynet/steamhost/x86",
    ))

    @Test fun onlyThe32BitLibrariesAreUsed() {
        assertTrue(assets.none { it.endsWith("_x64.so") })
        assertTrue("libskyhostlow.so" in assets)
        assertTrue(plan("nvidia").childPreload.none { it.endsWith("_x64.so") })
        val links = plan("nvidia").effects.map { it.effect }.filterIsInstance<PlanEffect.EnsureSymlink>().associate { it.link to it.target }
        assertEquals("/h/.skynet/steamhost/x86", links["/f/direct-fex/home/.steam/sdk32"])
    }

    @Test fun openGlRunsOnTheGpuAsTheChosenCard() {
        val nvidia = plan("nvidia").childEnvironment
        assertEquals("zink", nvidia["GALLIUM_DRIVER"])
        assertEquals("4.6COMPAT", nvidia["MESA_GL_VERSION_OVERRIDE"])
        assertEquals("NVIDIA Corporation", nvidia["force_gl_vendor"])
        assertEquals(null, plan("mesa").childEnvironment["force_gl_vendor"])
    }
}
