package com.skynetemu.app.steamlibrary

import com.winlator.cmod.linux.SteamAcf
import com.winlator.cmod.linux.SteamAppInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Several installed versions of one game: where they go, that they stay apart, and that only the right files are deleted. */
class SteamCopiesTest {
    @get:Rule val temp = TemporaryFolder()
    private val library by lazy { temp.newFolder() }

    private fun node(vararg pairs: Pair<String, Any>): Map<String, Any> = linkedMapOf(*pairs)

    /** App 7 "Game" with a Windows and a Linux depot on "public" ([build], manifests ending in it) and "beta". */
    private fun info(build: Int = 1): SteamAppInfo {
        fun depot(os: String, base: String) = node("config" to node("oslist" to os), "manifests" to node(
            "public" to node("gid" to "$base$build", "size" to "100", "download" to "50"), "beta" to node("gid" to "${base}9", "size" to "100", "download" to "50")))
        return SteamAppInfo.fromTree(7, node("common" to node("name" to "Game"), "config" to node("installdir" to "Game Dir"),
            "depots" to node("71" to depot("windows", "10"), "72" to depot("linux", "20"), "branches" to node("public" to node("buildid" to "$build"), "beta" to node("buildid" to "9")))))
    }

    private fun plan(platform: String, branch: String = "public", build: Int = 1) = SteamInstallPlanner.plan(info(build), platform, branch, "english", null, library)

    private fun install(result: SteamPlanResult): SteamInstallPlan {
        val plan = result as SteamInstallPlan
        SteamInstaller(object : DepotEngine {
            override fun download(request: DepotEngine.DepotRequest, progress: DepotEngine.DepotProgress): DepotEngine.Handle {
                File(request.directory, "data.bin").writeBytes(ByteArray(10))
                progress.onFinished(true, null)
                return object : DepotEngine.Handle { override fun cancel() {} }
            }
        }, 1).install(plan, object : SteamInstaller.Listener {
            override fun onMessage(message: String) {}
            override fun onBytes(done: Long, total: Long) {}
            override fun onFinished(ok: Boolean, error: String?) { assertTrue(error, ok) }
        })
        return plan
    }

    @Test fun theFirstCopyHasSteamsPlaceAndFurtherOnesTheirOwnWithTheGamesFolderName() {
        val linux = install(plan("linux"))
        assertEquals("", linux.copyId); assertEquals("Game", linux.title)
        val windows = install(plan("windows"))
        assertEquals("7-windows-public-1", windows.copyId)
        assertEquals("Game (Windows)", windows.title)
        assertEquals(File(library, "copies/7-windows-public-1/steamapps/common/Game Dir"), windows.folder)
        val beta = install(plan("windows", "beta"))
        assertEquals("Game (beta)", beta.title)
        val newer = install(plan("windows", build = 2))
        assertEquals("a newer build of the same branch is a further copy", "Game (build 2)", newer.title)
        assertEquals(listOf("", "7-windows-beta-9", "7-windows-public-1", "7-windows-public-2"), SteamUninstaller.copies(library, 7).map { it.copyId })
        assertEquals(4, SteamUninstaller.all(library).size)
    }

    @Test fun aVersionThatIsInstalledIsNotOfferedAgain() {
        install(plan("linux")); install(plan("windows"))
        assertEquals("", (plan("linux") as SteamAlreadyInstalled).copy.copyId)
        assertEquals("7-windows-public-1", (plan("windows") as SteamAlreadyInstalled).copy.copyId)
    }

    @Test fun filesThatHoldBothPlatformsCanBeInstalledForEach() {
        val shared = SteamAppInfo.fromTree(7, node("common" to node("name" to "Game"), "config" to node("installdir" to "Game Dir"),
            "depots" to node("71" to node("manifests" to node("public" to node("gid" to "1", "size" to "100"))), "branches" to node("public" to node("buildid" to "1")))))
        fun plan(platform: String) = SteamInstallPlanner.plan(shared, platform, "public", "english", null, library)
        val windows = install(plan("windows"))
        File(windows.folder, "game.exe").writeBytes(ByteArray(128).also { it[0] = 'M'.code.toByte(); it[1] = 'Z'.code.toByte() })
        assertTrue("no Linux program: it would be the same game again", plan("linux") is SteamAlreadyInstalled)
        File(windows.folder, "game").writeBytes(byteArrayOf(0x7f, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2, 1, 1, 0) + ByteArray(56).also { it[10] = 0x3e })
        assertEquals("7-linux-public-1", (plan("linux") as SteamInstallPlan).copyId)
        assertTrue(plan("windows") is SteamAlreadyInstalled)
    }

    @Test fun deletingOneCopyLeavesTheOthersAndTheFreePlaceIsUsedAgain() {
        val main = install(plan("linux")); val windows = install(plan("windows"))
        assertTrue(SteamUninstaller.uninstall(library, 7, false, windows.copyId) is UninstallResult.Done)
        assertFalse(windows.root.exists()); assertTrue(main.folder.isDirectory)
        install(plan("windows"))
        assertTrue(SteamUninstaller.uninstall(library, 7, false) is UninstallResult.Done)
        assertFalse(main.folder.exists())
        assertEquals(listOf("7-windows-public-1"), SteamUninstaller.copies(library, 7).map { it.copyId })
        assertEquals("", (plan("linux") as SteamInstallPlan).copyId)
    }

    @Test fun aFolderThatAnotherGameUsesIsNeitherSharedNorDeleted() {
        val main = install(plan("linux"))
        File(library, "steamapps/appmanifest_8.acf").writeText(SteamAppManifest.text(8, "Sequel", "Game Dir", 1, "public", "english", emptyList(), 1, 1, 1, "linux"))
        assertTrue(SteamUninstaller.uninstall(library, 7, false) is UninstallResult.Done)
        assertTrue("the other game's files stay", File(main.folder, "data.bin").exists())
        assertNotEquals("", (plan("linux") as SteamInstallPlan).copyId)
    }

    @Test fun aStoppedDownloadGoesOnWithItsOwnFilesAndAnotherVersionGoesElsewhere() {
        val first = plan("linux") as SteamInstallPlan
        SteamUnfinished.write(first, 40, 100)
        val back = SteamUnfinished.all(library).single()
        assertEquals(40, back.done); assertEquals("", back.error)
        assertEquals(first.files, back.plan.files); assertEquals(first.folder, back.plan.folder); assertEquals(first.buildId, back.plan.buildId)
        assertEquals("the same version goes on", "", (plan("linux") as SteamInstallPlan).copyId)
        assertEquals("another one is not mixed in", "7-windows-public-1", (plan("windows") as SteamInstallPlan).copyId)
        assertEquals("nor a newer build", "7-linux-public-2", (plan("linux", build = 2) as SteamInstallPlan).copyId)
    }

    @Test fun discardDeletesAnUnfinishedDownloadButNeverACompleteGame() {
        val main = install(plan("linux"))
        val other = plan("windows") as SteamInstallPlan
        other.folder.mkdirs(); File(other.folder, "part.bin").writeText("x"); SteamUnfinished.write(other)
        assertTrue(SteamUnfinished.discard(other))
        assertFalse(other.root.exists())
        // Stopped after the game was complete (its tools were still coming).
        SteamUnfinished.write(main)
        assertTrue(SteamUnfinished.discard(main))
        assertTrue(File(main.folder, "data.bin").exists())
        assertEquals(1, SteamUninstaller.copies(library, 7).size)
        // The app went away between the last byte and the record: the game is complete, not paused.
        SteamUnfinished.write(main)
        assertTrue(SteamUnfinished.all(library).isEmpty())
    }

    @Test fun filesOfADownloadWithoutARecordAreUsedOnlyWhenTheyAreOfTheSameVersion() {
        val noted = File(library, "steamapps/common/Game Dir/.DepotDownloader").apply { mkdirs() }
        File(noted, "72_201.manifest").writeText("x")
        assertEquals("", (plan("linux") as SteamInstallPlan).copyId)
        assertEquals("7-windows-public-1", (plan("windows") as SteamInstallPlan).copyId)
        assertEquals(noted.parentFile, SteamUnfinished.leftover(library, 7, "Game Dir"))
        assertNull(SteamUnfinished.leftover(library, 7, ".."))
    }

    @Test fun anOlderVersionOfTheRegistryIsItsManifestsAndKeepsItsName() {
        install(plan("windows"))
        val old = SteamVersionChoice("", "1.0 (2020)", "v1", mapOf(71L to "555"), 900)
        val result = SteamInstallPlanner.plan(info(), "windows", old, "english", null, library) as SteamInstallPlan
        assertEquals(mapOf(71L to "555"), result.files)
        assertEquals(900, result.installBytes)
        assertEquals("7-windows-v-v1", result.copyId); assertEquals("Game (1.0 (2020))", result.title)
        install(result)
        assertEquals("1.0 (2020)", SteamUninstaller.find(library, 7, result.copyId)!!.versionLabel)
        assertTrue(SteamInstallPlanner.plan(info(), "windows", old, "english", null, library) is SteamAlreadyInstalled)
    }

    @Test fun copyIdsAreSafeFolderNamesAndDifferentForDifferentBranches() {
        val odd = SteamCopies.id(7, "linux", "../my beta", 1)
        assertTrue(odd, SteamCopies.valid(odd))
        assertNotEquals(SteamCopies.id(7, "linux", "a b", 1), SteamCopies.id(7, "linux", "a_b", 1))
        for (bad in listOf("", "..", "7-../x", "x-1", "7-a/b")) assertFalse(bad, SteamCopies.valid(bad))
        assertNull(SteamUninstaller.find(library, 7, "7-../../x"))
    }

    @Test fun theRecordIsReadWithEscapesAndItsDepots() {
        val acf = SteamAcf.parse(SteamAppManifest.text(1, "A \"B\" \\ C", "d", 5, "beta", "english", listOf(InstalledDepot(11, "22", 3), InstalledDepot(12, "23", 3)), 6, 1, 1, "linux"))
        assertEquals("A \"B\" \\ C", acf.value("name"))
        assertEquals("beta", acf.value("betakey"))
        assertEquals(mapOf(11L to "22", 12L to "23"), acf.depots())
    }
}
