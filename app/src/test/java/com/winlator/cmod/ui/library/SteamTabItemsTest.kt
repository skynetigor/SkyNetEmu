package com.winlator.cmod.ui.library

import com.skynetemu.app.steamlibrary.OwnedGame
import org.junit.Assert.assertEquals
import org.junit.Test

class SteamTabItemsTest {
    private fun item(name: String, steam: Boolean = false, manual: Boolean = false, last: Long = 0, steamApp: Long = 0, client: Boolean = false) =
        LibraryItem(name, "/p/$name", name, "c", null, null, null, null, false, last, steam, "", client, manual, false, null, steamApp, 0)

    private val owned = listOf(OwnedGame(1, "Zebra", listOf("linux")), OwnedGame(2, "Alpha", listOf("windows")), OwnedGame(3, "Installed One", listOf("windows")))

    @Test fun ownedGamesWithoutAShortcutBecomeGreyTiles() {
        val installed = item("Installed One", steam = true, steamApp = 3)
        val tiles = ownedLibraryItems(owned, listOf(installed))
        assertEquals(listOf("Zebra", "Alpha"), tiles.map { it.name })
        assertEquals(listOf(1L, 2L), tiles.map { it.ownedAppId })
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
}
