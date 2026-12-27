package com.skynetemu.app.steamlibrary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SteamLibraryDataTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun theOwnedCacheRoundTripsForItsAccountOnly() {
        val cache = SteamOwnedCache(File(temp.root, "sub/owned.json"))
        assertNull(cache.load(1))
        cache.save(OwnedSnapshot(1, 1234, setOf(10L, 20L, 30L), listOf(OwnedGame(10, "Ten \"Quoted\"", listOf("linux", "windows")), OwnedGame(20, "Twenty", listOf("windows")))))
        val back = cache.load(1)!!
        assertEquals(1234, back.updatedMillis)
        assertEquals(setOf(10L, 20L, 30L), back.ownedIds)
        assertEquals(listOf("Ten \"Quoted\"", "Twenty"), back.games.map { it.name })
        assertEquals(listOf("linux", "windows"), back.games[0].platforms)
        assertNull("another account has nothing cached", cache.load(2))
        cache.clear()
        assertNull(cache.load(1))
    }

    @Test fun aBrokenCacheFileIsNothingCached() {
        val file = File(temp.root, "owned.json").apply { writeText("{not json") }
        assertNull(SteamOwnedCache(file).load(1))
    }

    private fun library(platform: String?, installDir: String = "Game Dir"): File {
        val root = temp.newFolder()
        if (installDir != "..") {
            File(root, "steamapps/common/$installDir/data").mkdirs()
            File(root, "steamapps/common/$installDir/data/a.bin").writeBytes(ByteArray(1000))
            File(root, "steamapps/common/$installDir/b.bin").writeBytes(ByteArray(500))
        } else File(root, "steamapps").mkdirs()
        File(root, "steamapps/appmanifest_42.acf").writeText(SteamAppManifest.text(42, "The Game", installDir, 7, "public", "english", emptyList(), 1500, 1, 1, platform ?: ""))
        return root
    }

    @Test fun uninstallDeletesTheFolderAndTheManifestOfAGameTheAppInstalled() {
        val root = library("windows")
        val game = SteamUninstaller.find(root, 42)!!
        assertEquals("The Game", game.name)
        assertEquals("windows", game.platform)
        val result = SteamUninstaller.uninstall(root, 42, downloading = false) as UninstallResult.Done
        assertEquals(1500, result.freedBytes)
        assertFalse(File(root, "steamapps/common/Game Dir").exists())
        assertFalse(File(root, "steamapps/appmanifest_42.acf").exists())
        assertNull(SteamUninstaller.find(root, 42))
    }

    @Test fun uninstallRefusesAGameTheSteamClientInstalledAndADownloadInProgress() {
        val client = library(null)
        assertTrue(SteamUninstaller.uninstall(client, 42, false) is UninstallResult.Refused)
        assertTrue("the files stay", File(client, "steamapps/common/Game Dir/b.bin").exists())
        val ours = library("linux")
        assertTrue(SteamUninstaller.uninstall(ours, 42, downloading = true) is UninstallResult.Refused)
        assertNotNull(SteamUninstaller.find(ours, 42))
    }

    @Test fun uninstallNeverLeavesTheLibraryThroughTheInstallDir() {
        val root = library("linux", installDir = "..")
        assertNull(SteamUninstaller.find(root, 42))
    }

    @Test fun allListsOnlyTheGamesTheAppInstalledByName() {
        val root = temp.newFolder()
        fun add(id: Long, name: String, platform: String) {
            File(root, "steamapps/common/$name").mkdirs()
            File(root, "steamapps/appmanifest_$id.acf").writeText(SteamAppManifest.text(id, name, name, 1, "public", "english", emptyList(), 10, 1, 1, platform))
        }
        add(2, "Zeta", "linux"); add(1, "Alpha", "windows"); add(3, "Client Game", "")
        assertEquals(listOf("Alpha", "Zeta"), SteamUninstaller.all(root).map { it.name })
        assertEquals(emptyList<InstalledSteamGame>(), SteamUninstaller.all(File(root, "nothing")))
    }
}
