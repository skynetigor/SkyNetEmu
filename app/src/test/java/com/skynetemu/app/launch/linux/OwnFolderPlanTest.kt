package com.skynetemu.app.launch.linux

import com.skynetemu.core.api.LaunchPlan
import com.skynetemu.core.api.PlanEffect
import com.skynetemu.games.cs2.Cs2Adapter
import com.skynetemu.games.dide.DideAdapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A game from a folder of the person's own gets what its adapter names, and nothing of Steam. */
class OwnFolderPlanTest {
    private val scout = "/f/linux-scout/SteamLinuxRuntime/steam-runtime"

    private fun plan(variant: SteamBridgeVariant, game: SteamBridgeGame, overrides: Map<String, String> = emptyMap()): LaunchPlan = SteamBridgePlanner.plan(
        SteamBridgeInputs(
            variant = variant, game = game.copy(steamIpc = false), command = listOf("/sdcard/G/x", "-arg"), overrides = overrides, sessionEnv = mapOf("DISPLAY" to ":0"),
            extraEnvText = null, assets = SteamBridgePlanner.requiredAssets(variant, game, true).plus(game.hostPreloads).associateWith { "/a/$it" }, home = "/h",
            gameRoot = "/sdcard/G", executable = "/sdcard/G/x", steam = "/h/.local/share/Steam", directory = "/f/own", rt = "", filesDir = "/f", imageFsRoot = "/i",
            sessionShmDir = null, rootfsDir = "/r", scoutPresent = game.legacyLibraries.map { "$scout/$it" }.toSet(), realFilesInTheWay = emptySet(),
            sniper = emptyMap(), ownFolder = true, scout = scout,
        ),
    )

    private fun everything(plan: LaunchPlan) =
        (plan.arguments + plan.childEnvironment.map { it.key + "=" + it.value } + plan.childPreload + SteamBridgePlanner.libraryPath(plan)).joinToString("\n")

    @Test fun nothingOfSteamIsInTheStart() {
        for (variant in SteamBridgeVariant.entries) {
            val plan = plan(variant, DideAdapter.steamBridgeGame())
            val text = everything(plan)
            for (word in listOf("SteamAppId", "SteamGameId", "STEAM_COMPAT", "linux64", ".steam")) assertFalse("$variant $word", text.contains(word))
            val links = plan.effects.map { it.effect }.filterIsInstance<PlanEffect.EnsureSymlink>()
            assertEquals(DideAdapter.steamBridgeGame().legacyLibraries.map { "$scout/$it" }, links.map { it.target })
        }
    }

    @Test fun theGameGetsItsLibrariesAndMemoryOfItsOwn() {
        val plan = plan(SteamBridgeVariant.FEX_BIONIC, DideAdapter.steamBridgeGame())
        assertEquals("/sdcard/G:/f/own/legacy", SteamBridgePlanner.libraryPath(plan))
        assertTrue("/a/libskyshm_x64.so" in plan.childPreload)
        assertEquals("/f/own/tmp", plan.childEnvironment["SKY_PATHMAP_TMP"])
        assertEquals(listOf("-arg"), plan.arguments)
    }

    @Test fun theShortcutsVariablesWinOverTheGames() {
        val game = Cs2Adapter.steamBridgeGame()
        assertEquals("1", plan(SteamBridgeVariant.FEX_BIONIC, game).childEnvironment["FEX_TSOENABLED"])
        assertEquals("0", plan(SteamBridgeVariant.FEX_BIONIC, game, mapOf("FEX_TSOENABLED" to "0")).childEnvironment["FEX_TSOENABLED"])
    }
}
