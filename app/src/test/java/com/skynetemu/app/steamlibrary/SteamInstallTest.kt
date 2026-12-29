package com.skynetemu.app.steamlibrary

import com.winlator.cmod.linux.SteamAppInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SteamInstallTest {
    @get:Rule val temp = TemporaryFolder()

    private fun node(vararg pairs: Pair<String, Any>): Map<String, Any> = linkedMapOf(*pairs)

    /** An app with a Windows depot, a Linux depot, a shared depot, a DLC depot and a German-only depot; two branches. */
    private fun info(): SteamAppInfo {
        fun depot(os: String?, lang: String?, dlc: String?, gid: String, size: String): Map<String, Any> {
            val config = LinkedHashMap<String, Any>()
            if (os != null) config["oslist"] = os
            if (lang != null) config["language"] = lang
            val d = LinkedHashMap<String, Any>()
            d["config"] = config
            if (dlc != null) d["dlcappid"] = dlc
            d["manifests"] = node("public" to node("gid" to gid, "size" to size, "download" to "10"), "beta" to node("gid" to gid + "9", "size" to size, "download" to "10"))
            return d
        }
        val depots = LinkedHashMap<String, Any>()
        depots["101"] = depot("windows", null, null, "1001", "500")
        depots["102"] = depot("linux", null, null, "1002", "400")
        depots["103"] = depot(null, null, null, "1003", "50")
        depots["104"] = depot("windows", null, "777", "1004", "70")
        depots["105"] = depot("windows", "german", null, "1005", "30")
        depots["branches"] = node("public" to node("buildid" to "55"), "beta" to node("buildid" to "60", "pwdrequired" to "0"))
        val app = node("common" to node("name" to "Test Game"), "config" to node("installdir" to "Test Game Dir"), "depots" to depots)
        return SteamAppInfo.fromTree(4242, app)
    }

    @Test fun theSelectionTakesTheDepotsOfOnePlatformAndLanguageAndSkipsDlcNotOwned() {
        val root = temp.newFolder()
        val windows = SteamInstallPlanner.plan(info(), "windows", "public", "english", setOf(4242L), root) as SteamInstallPlan
        assertEquals(listOf(101L, 103L), windows.picks.map { it.depot })
        assertEquals(550, windows.installBytes)
        val withDlc = SteamInstallPlanner.plan(info(), "windows", "public", "english", setOf(4242L, 777L), root) as SteamInstallPlan
        assertEquals(listOf(101L, 103L, 104L), withDlc.picks.map { it.depot })
        val linux = SteamInstallPlanner.plan(info(), "linux", "beta", "english", null, root) as SteamInstallPlan
        assertEquals(listOf("10029", "10039"), linux.picks.map { it.manifest })
        assertEquals(60, linux.buildId)
    }

    @Test fun platformsAreTheOnesTheDepotsNameAndTheFolderIsUnderSteamappsCommon() {
        assertEquals(listOf("windows", "linux"), SteamInstallPlanner.platforms(info()))
        val plan = SteamInstallPlanner.plan(info(), "windows", "public", "english", null, File("/lib")) as SteamInstallPlan
        assertEquals(File("/lib/steamapps/common/Test Game Dir"), plan.folder)
        assertEquals(File("/lib/steamapps/appmanifest_4242.acf"), plan.manifestFile)
    }

    @Test fun anAppWithOnlyNeutralDepotsTakesItsPlatformsFromTheStorePage() {
        fun app(oslist: String?): SteamAppInfo {
            val depot = LinkedHashMap<String, Any>()
            depot["manifests"] = node("public" to node("gid" to "1", "size" to "5", "download" to "5"))
            val common = LinkedHashMap<String, Any>(); common["name"] = "N"; if (oslist != null) common["oslist"] = oslist
            return SteamAppInfo.fromTree(9, node("common" to common, "depots" to node("11" to depot, "branches" to node("public" to node("buildid" to "1")))))
        }
        assertEquals(listOf("windows"), SteamInstallPlanner.platforms(app("windows,macos")))
        assertEquals(listOf("windows", "linux"), SteamInstallPlanner.platforms(app("windows,linux")))
        assertEquals(listOf("windows", "linux"), SteamInstallPlanner.platforms(app(null)))
    }

    /** An app whose only depot is platform-neutral, with the store's platform list and Steam's launch entries (platform, bitness) as given. */
    private fun neutralApp(oslist: String?, vararg launch: Pair<String?, String?>): SteamAppInfo {
        val depot = LinkedHashMap<String, Any>()
        depot["manifests"] = node("public" to node("gid" to "1", "size" to "5", "download" to "5"))
        val common = LinkedHashMap<String, Any>(); common["name"] = "N"; if (oslist != null) common["oslist"] = oslist
        val launchNode = LinkedHashMap<String, Any>()
        launch.forEachIndexed { index, (os, arch) ->
            val config = LinkedHashMap<String, Any>(); if (os != null) config["oslist"] = os; if (arch != null) config["osarch"] = arch
            launchNode[index.toString()] = node("executable" to "game$index", "config" to config)
        }
        val config = LinkedHashMap<String, Any>(); config["installdir"] = "N"; if (launch.isNotEmpty()) config["launch"] = launchNode
        return SteamAppInfo.fromTree(9, node("common" to common, "config" to config, "depots" to node("11" to depot, "branches" to node("public" to node("buildid" to "1")))))
    }

    @Test fun steamsLaunchEntriesDecideWhichPlatformsAreOfferedForANeutralDepotApp() {
        // The store says Linux too, but Steam only knows how to start the Windows build (Spacewar's case): Linux is not offered.
        assertEquals(listOf("windows"), SteamInstallPlanner.platforms(neutralApp("windows,linux", "windows" to null)))
        assertEquals(listOf("windows", "linux"), SteamInstallPlanner.platforms(neutralApp("windows,linux", "windows" to null, "linux" to "64")))
        assertEquals(listOf("linux"), SteamInstallPlanner.platforms(neutralApp("windows,linux", "linux" to "32")))
        // An entry that names no platform is for all of them.
        assertEquals(listOf("windows", "linux"), SteamInstallPlanner.platforms(neutralApp("windows,linux", null to null)))
        // No launch data at all: the store's list decides, as before.
        assertEquals(listOf("windows", "linux"), SteamInstallPlanner.platforms(neutralApp("windows,linux")))
    }

    @Test fun launchEntriesNeverNarrowThePlatformsToNothing() {
        // The store lists Windows only but the launch entries are for Linux and macOS: nothing would be left, so the store's list stays.
        assertEquals(listOf("windows"), SteamInstallPlanner.platforms(neutralApp("windows", "linux" to null, "macos" to null)))
    }

    @Test fun launchEntriesAreReadWithPlatformAndBitness() {
        val info = neutralApp("windows,linux", "windows" to null, "linux" to "32")
        assertEquals(2, info.launch.size)
        assertEquals("32", info.launch[1].osArch)
        assertTrue(info.hasLaunchFor("windows")); assertTrue(info.hasLaunchFor("linux")); assertFalse(info.hasLaunchFor("macos"))
        assertTrue(neutralApp("windows").hasLaunchFor("macos")) // no entries: nothing is known
    }

    @Test fun aGameSomethingElseInstalledKeepsItsPlaceAndAnUnknownBranchHasNoFiles() {
        val root = temp.newFolder()
        File(root, "steamapps").mkdirs()
        File(root, "steamapps/appmanifest_4242.acf").writeText("x")
        assertEquals("4242-windows-public-55", (SteamInstallPlanner.plan(info(), "windows", "public", "english", null, root) as SteamInstallPlan).copyId)
        assertTrue(SteamInstallPlanner.plan(info(), "windows", "nope", "english", null, temp.newFolder()) is SteamInstallRefusal)
    }

    @Test fun theManifestTextIsAWellFormedAcfAndEscapesQuotes() {
        val text = SteamAppManifest.text(4242, "A \"Game\"", "dir", 60, "beta", "english", listOf(InstalledDepot(101, "1001", 500)), 500, 76561198440318675L, 1700000000)
        assertTrue(text.startsWith("\"AppState\"\n{\n"))
        assertTrue(text.contains("\"appid\"\t\t\"4242\""))
        assertTrue(text.contains("\"name\"\t\t\"A \\\"Game\\\"\""))
        assertTrue(text.contains("\"StateFlags\"\t\t\"4\""))
        assertTrue(text.contains("\"101\"\n\t\t{\n\t\t\t\"manifest\"\t\t\"1001\""))
        assertTrue(text.contains("\"BetaKey\"\t\t\"beta\""))
        assertEquals(text.count { it == '{' }, text.count { it == '}' })
    }

    @Test fun anInstallDownloadsThenWritesTheManifestAndAFailureWritesNothing() {
        val root = temp.newFolder()
        val plan = SteamInstallPlanner.plan(info(), "windows", "public", "english", setOf(4242L), root) as SteamInstallPlan
        var request: DepotEngine.DepotRequest? = null
        val engine = object : DepotEngine {
            override fun download(request: DepotEngine.DepotRequest, progress: DepotEngine.DepotProgress): DepotEngine.Handle {
                lastRequest = request
                progress.onBytes(550, 550)
                progress.onFinished(!fail, if (fail) "boom" else null)
                return object : DepotEngine.Handle { override fun cancel() {} }
            }
            var fail = false
            var lastRequest: DepotEngine.DepotRequest? = null
        }
        var result: Pair<Boolean, String?>? = null
        val listener = object : SteamInstaller.Listener {
            override fun onMessage(message: String) {}
            override fun onBytes(done: Long, total: Long) {}
            override fun onFinished(ok: Boolean, error: String?) { result = ok to error }
        }
        engine.fail = true
        SteamInstaller(engine, 1L) { 1700000000 }.install(plan, listener)
        assertEquals(false to "boom", result)
        assertTrue(!plan.manifestFile.exists())
        engine.fail = false
        SteamInstaller(engine, 76561198440318675L) { 1700000000 }.install(plan, listener)
        request = engine.lastRequest
        assertEquals(true to null, result)
        assertEquals(listOf(101, 103), request!!.depots)
        assertEquals(listOf(1001L, 1003L), request.manifests)
        assertTrue(plan.manifestFile.readText().contains("\"LastUpdated\"\t\t\"1700000000\""))
        assertTrue(plan.folder.isDirectory)
    }
}
