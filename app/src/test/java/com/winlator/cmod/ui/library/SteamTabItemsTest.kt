package com.winlator.cmod.ui.library

import com.skynetemu.app.downloads.DownloadEntry
import com.skynetemu.app.downloads.DownloadState
import com.skynetemu.app.steamlibrary.OwnedGame
import com.skynetemu.app.steamlibrary.SteamDownloadTask
import com.skynetemu.app.steamlibrary.SteamInstallPlan
import com.winlator.cmod.linux.DepotSelection
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class SteamTabItemsTest {
    private fun item(name: String, steam: Boolean = false, manual: Boolean = false, last: Long = 0, steamApp: Long = 0, client: Boolean = false) =
        LibraryItem(name, "/p/$name", name, "c", null, null, null, null, false, last, steam, "", client, manual, false, null, steamApp, 0)

    private val owned = listOf(OwnedGame(1, "Zebra", listOf("linux")), OwnedGame(2, "Alpha", listOf("windows")), OwnedGame(3, "Installed One", listOf("windows")))

    @Test fun aNewlyInstalledGameComesBeforeGamesPlayedEarlier() {
        val items = listOf(item("Old", steam = true, last = 50, steamApp = 1), item("New", steam = true, steamApp = 2).copy(installedAt = 70), item("Now", steam = true, last = 90, steamApp = 4))
        assertEquals(listOf("Now", "New", "Old"), filterLibraryItems(items, LibraryFilter.Steam, "").map { it.name })
    }

    @Test fun everyOwnedGameHasATileThatKnowsWhetherItIsInstalled() {
        val installed = item("Installed One", steam = true, steamApp = 3)
        val tiles = ownedLibraryItems(owned, listOf(installed))
        assertEquals(listOf("Zebra", "Alpha", "Installed One"), tiles.map { it.name })
        assertEquals(listOf(1L, 2L, 3L), tiles.map { it.ownedAppId })
        assertEquals(listOf(false, false, true), tiles.map { it.ownedInstalled })
        assertEquals("steam-owned:1", tiles[0].shortcutPath)
    }

    @Test fun theSteamTabListsInstalledGamesFirstByLastPlayedThenTheOthersByName() {
        val items = listOf(
            item("Old", steam = true, last = 5, steamApp = 10), item("Recent", steam = true, last = 50, steamApp = 11),
            item("Client", steam = true, client = true), item("Never B", steam = true, steamApp = 12), item("Never A", steam = true, steamApp = 13),
        )
        val all = items + ownedLibraryItems(owned, items)
        val shown = filterLibraryItems(all, LibraryFilter.Steam, "")
        assertEquals(listOf("Client", "Recent", "Old", "Never A", "Never B", "Alpha", "Installed One", "Zebra"), shown.map { it.name })
    }

    @Test fun gamesNotInstalledAreOnlyInTheSteamTabAndTheOthersAreUnchanged() {
        val items = listOf(item("Mine", manual = true), item("Steam game", steam = true, steamApp = 10))
        val all = items + ownedLibraryItems(owned, items)
        // The library only adds owned tiles for the Steam tab (LibraryRoot), but even if they were passed, All and Custom would not change their meaning:
        assertEquals(listOf("Mine"), filterLibraryItems(items, LibraryFilter.Custom, "").map { it.name })
        assertEquals(listOf("Mine", "Steam game"), filterLibraryItems(items, LibraryFilter.All, "").map { it.name })
        assertEquals(listOf("Steam game"), filterLibraryItems(items, LibraryFilter.Steam, "").map { it.name })
        assertEquals(4, filterLibraryItems(all, LibraryFilter.Steam, "").size)
    }

    private fun download(appId: Long, copy: String, title: String, state: DownloadState): DownloadEntry {
        val plan = SteamInstallPlan(appId, title, "dir", 1, "windows", "public", "english", listOf(DepotSelection.pick(1, "2", 10)), File("/lib"), copy, title)
        val task = SteamDownloadTask(plan)
        return DownloadEntry(task.id, task.provider, task.itemKey, task.title, 10, state, 0, 0, task)
    }

    @Test fun aDownloadHasATileInTheInstalledListUntilItsGameIsThere() {
        val installed = item("Game", steam = true, steamApp = 5, last = 9)
        val second = download(5, "5-windows-public-2", "Game (Windows)", DownloadState.Running("", 1, 10))
        val tiles = downloadLibraryItems(listOf(second, download(6, "", "Gone", DownloadState.Cancelled), download(1070560, "", "Runtime", DownloadState.Queued)), listOf(installed))
        assertEquals(listOf("Game (Windows)"), tiles.map { it.name })
        assertEquals("steam-download:steam:5:5-windows-public-2", tiles.single().shortcutPath)
        // In front of the installed games, which come before the owned ones.
        val shown = filterLibraryItems(listOf(installed) + tiles + ownedLibraryItems(owned, listOf(installed)), LibraryFilter.Steam, "")
        assertEquals(listOf("Game (Windows)", "Game", "Alpha"), shown.take(3).map { it.name })
        // Complete and with a shortcut: the game's own tile stands for it.
        val done = download(5, "5-windows-public-2", "Game (Windows)", DownloadState.Done(1))
        assertEquals(1, downloadLibraryItems(listOf(done), listOf(installed)).size)
        assertEquals(0, downloadLibraryItems(listOf(done), listOf(installed, installed.copy(id = "2", steamCopyId = "5-windows-public-2"))).size)
    }
}
