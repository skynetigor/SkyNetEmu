package com.winlator.cmod.ui.library

import com.skynetemu.app.downloads.DownloadEntry
import com.skynetemu.app.downloads.DownloadState
import com.skynetemu.app.steamlibrary.InstalledSteamGame
import com.skynetemu.app.steamlibrary.OwnedGame
import com.skynetemu.app.steamlibrary.SteamDownloadTask
import com.skynetemu.app.steamlibrary.SteamGame
import com.skynetemu.app.steamlibrary.SteamGameRecord
import com.skynetemu.app.steamlibrary.SteamGames
import com.skynetemu.app.steamlibrary.SteamInstallPlan
import com.skynetemu.app.steamlibrary.SteamSetup
import com.winlator.cmod.linux.DepotSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What the library's lists show of the Steam games: one tile for each, wherever it is. */
class SteamTabItemsTest {
    private fun item(name: String, steam: Boolean = false, manual: Boolean = false, last: Long = 0, steamApp: Long = 0, client: Boolean = false, game: Long = 0, icon: String? = null) =
        LibraryItem("/p/$name", "/p/$name", name, "c", null, null, icon, null, false, last, steam, "", client, manual, false, null, steamApp, steamGameId = game)

    private val owned = listOf(OwnedGame(1, "Zebra", listOf("linux")), OwnedGame(2, "Alpha", listOf("windows")), OwnedGame(3, "Installed One", listOf("windows")))

    private fun game(appId: Long, name: String, vararg copies: Pair<String, Long>, problem: Boolean = false): SteamGame = SteamGames.build(
        appId, name, copies.map { (copy, build) -> InstalledSteamGame(appId, name, name, 1, "windows", File("/l/$copy"), File("/l/$copy.acf"), copy, "public", build, "", mapOf(1L to "$build"), name, build) },
        if (problem) emptyList() else copies.map { (copy, _) -> SteamSetup(appId, copy, "windows", "/p/$name$copy") }, SteamGameRecord(version = "public@${copies.first().second}"),
        problems = if (problem) mapOf("$appId|" to "No program") else emptyMap())!!

    private fun download(appId: Long, copy: String, title: String, state: DownloadState): DownloadEntry {
        val plan = SteamInstallPlan(appId, title, "dir", 1, "windows", "public", "english", listOf(DepotSelection.pick(1, "2", 10)), File("/lib"), copy, title)
        val task = SteamDownloadTask(plan)
        return DownloadEntry(task.id, task.provider, task.itemKey, task.title, 10, state, 0, 0, task)
    }

    @Test fun aGameWithSeveralVersionsIsOneTileAndPlaysItsDefault() {
        val tiles = SteamTiles.grouped(listOf(item("My tool", manual = true), item("Game", manual = true, steamApp = 5), item("Game7", manual = true, steamApp = 5, icon = "/i/x.user.png")), listOf(game(5, "Game", "" to 4, "7" to 9)))
        assertEquals(listOf("Game", "My tool"), tiles.map { it.name })
        val tile = tiles.first()
        assertEquals("the default, not the newest", "/p/Game", tile.runs)
        assertEquals(2, tile.versionCount)
        assertTrue(tile.hasChoice && tile.opensPage && !tile.isPage)
        assertEquals("art chosen for another version is the game's", "/i/x.user.png", tile.iconPath)
        assertFalse("a Steam game is not a custom one", filterLibraryItems(tiles, LibraryFilter.Custom, "").any { it.steamGameId != 0L })
    }

    @Test fun aSecondSetupOfTheSameGameIsNotOneMoreGame() {
        val tiles = SteamTiles.grouped(listOf(item("Game", steamApp = 5), item("left over", steamApp = 5), item("other", steamApp = 6)), listOf(game(5, "Game", "" to 4)))
        assertEquals(listOf("Game", "other"), tiles.map { it.name })
    }

    @Test fun onlyADefaultThatCannotStartMarksTheTile() {
        assertTrue(steamGameItem(game(5, "Game", "" to 4, problem = true), emptyMap()).problem)
        val second = SteamGames.build(5, "Game", listOf("" to 4L, "7" to 9L).map { (copy, build) -> InstalledSteamGame(5, "Game", "Game", 1, "windows", File("/l/$copy"), File("/l/a"), copy, "public", build, "", mapOf(1L to "$build")) },
            listOf(SteamSetup(5, "", "windows", "/p/Game")), SteamGameRecord(version = "public@4"), problems = mapOf("5|7" to "No program"))!!
        assertFalse(steamGameItem(second, emptyMap()).problem)
    }

    @Test fun everyOwnedGameIsInOneListOnly() {
        val here = listOf(item("Installed One", steam = true, steamApp = 3, game = 3, last = 2), item("Client", steam = true, client = true), item("Newer", steam = true, steamApp = 9, game = 9).copy(installedAt = 7), item("Mine", manual = true))
        val shown = filterLibraryItems(here + ownedLibraryItems(owned, setOf(3, 9)), LibraryFilter.Steam, "")
        assertEquals(listOf("Client", "Newer", "Installed One", "Alpha", "Zebra"), shown.map { it.name })
        assertEquals("the search covers both", listOf("Alpha"), filterLibraryItems(here + ownedLibraryItems(owned, setOf(3)), LibraryFilter.Steam, "alp").map { it.name })
    }

    @Test fun aFirstDownloadIsATileThatBecomesTheGames() {
        val tiles = withDownloads(emptyList(), listOf(download(6, "", "Game", DownloadState.Running("", 1, 10)), download(7, "", "Gone", DownloadState.Cancelled), download(1070560, "", "Runtime", DownloadState.Queued)))
        assertEquals(listOf("Game"), tiles.map { it.name })
        assertTrue(tiles.single().isPage)
        assertEquals("the same tile when it is installed", steamGameItem(game(6, "Game", "" to 1), emptyMap()).id, tiles.single().id)
        val done = download(6, "", "Game", DownloadState.Done(1))
        assertEquals("until the library has it", 1, withDownloads(emptyList(), listOf(done)).size)
        assertEquals("", withDownloads(listOf(item("Game", steam = true, game = 6)), listOf(done)).single().downloadId)
    }

    @Test fun aFurtherDownloadIsOnTheGamesTileAndTheRunningOneIsShown() {
        val tile = withDownloads(listOf(item("Game", steam = true, game = 6, steamApp = 6)), listOf(download(6, "6-a", "A", DownloadState.Paused(1, 10)), download(6, "6-b", "B", DownloadState.Running("", 1, 10)), download(6, "6-c", "C", DownloadState.Queued))).single()
        assertEquals("steam:6:6-b", tile.downloadId)
        assertFalse("it can be played meanwhile", tile.isPage)
        val shown = filterLibraryItems(listOf(item("Other", steam = true, game = 8, last = 99), tile, tile.copy(id = "n", steamGameId = 0, name = "New")), LibraryFilter.Steam, "")
        assertEquals(listOf("New", "Game", "Other"), shown.map { it.name })
    }
}
