package com.skynetemu.app.steamlibrary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Which platforms a build runs on, and how versions, platforms and their defaults of one game are put together. */
class SteamGamesTest {
    @get:Rule val temp = TemporaryFolder()

    // ---- platforms ----

    private fun platforms(files: List<String>, starts: List<SteamStart>, windows: List<String> = emptyList(), linux: List<String> = emptyList(), branch: String = "public") =
        SteamPlatforms.find(files, starts, windows, linux, branch).associate { it.platform to it.path }

    @Test fun beamNgHasThreePlatformsAlthoughSteamNamesTwo() {
        val files = listOf("BeamNG.drive.exe", "Bin64\\BeamNG.drive.x64.exe", "Bin64\\console.x64.exe", "BinArm64\\BeamNG.drive.arm64.exe", "BinArm64\\console.arm64.exe",
            "BinArm64\\CrashSender.exe", "BinLinux\\BeamNG.drive.x64", "BinLinux\\crashReporter", "support.exe")
        val starts = listOf(SteamStart("BeamNG.drive.exe", "windows", "", "", "default"), SteamStart("BinLinux/BeamNG.drive.x64", "linux", "64", "", "default"))
        val expected = mapOf("linux" to "BinLinux/BeamNG.drive.x64", "windows" to "BeamNG.drive.exe", "windows-arm64" to "BinArm64/BeamNG.drive.arm64.exe")
        assertEquals("found by its name", expected, platforms(files, starts))
        assertEquals("by the registry alone", expected, platforms(files, emptyList(), listOf("BeamNG.drive.exe", "Bin64/BeamNG.drive.x64.exe", "BinArm64/BeamNG.drive.arm64.exe"), listOf("BinLinux/BeamNG.drive.x64")))
        assertEquals("an old build without it", setOf("linux", "windows"), platforms(files.filterNot { it.startsWith("BinArm64") }, starts).keys)
    }

    @Test fun helpersAndServersOfAnotherPlatformAreNoPlatform() {
        // Counter-Strike: Source for Windows has the Linux server beside the game; its 64-bit program comes first.
        val starts = listOf(SteamStart("cstrike.exe", "windows", "32"), SteamStart("cstrike.sh", "linux", "64"), SteamStart("cstrike_win64.exe", "windows", "64"), SteamStart("hl2.exe", "windows", "", "previous_build"))
        assertEquals(mapOf("windows" to "cstrike_win64.exe"), platforms(listOf("cstrike.exe", "cstrike_win64.exe", "srcds_linux", "hl2.exe"), starts))
        assertEquals("the branch's own", mapOf("windows" to "hl2.exe"), platforms(listOf("cstrike.exe", "hl2.exe"), starts, branch = "previous_build"))
        // Spacewar is a Linux game for Steam's store, and has no Linux program.
        assertEquals(mapOf("windows" to "SteamworksExample.exe"), platforms(listOf("SteamworksExample.exe", "steam_api.dll"), listOf(SteamStart("SteamWorksExample.exe"))))
    }

    @Test fun aPlatformWithDepotsOfItsOwnNeedsThem() {
        // Counter-Strike 2: the Linux download has a Windows helper in the common files; the Windows game is in depot 2347771.
        val own = mapOf("windows" to setOf(2347771L, 732L), "linux" to setOf(2347773L))
        val found = listOf(SteamProgram("linux", "game/cs2.sh"), SteamProgram("windows", "game/bin/win64/csgocfg.exe"), SteamProgram("windows-arm64", "x.exe"))
        assertEquals(listOf("linux"), SteamPlatforms.complete(found, setOf(2347770L, 2347773L), own).map { it.platform })
        assertEquals("one download for all has none", 3, SteamPlatforms.complete(found, setOf(284161L), emptyMap()).size)
    }

    @Test fun editorsAndOtherBranchesAreSkippedAndPathsAreComparedLoosely() {
        // Cossacks 3: most of its entries are tools or of the beta.
        val starts = listOf(SteamStart("config.exe", "windows", "", "", "config"), SteamStart("bin\\win64\\cossacks.exe", "windows", "64", "beta", "default"), SteamStart("editor", "linux", "", "", "editor"),
            SteamStart(".\\Cossacks.exe", "windows", "", "", "default"), SteamStart("./cossacks", "linux", "", "", "default"))
        val files = listOf("config.exe", "bin/win64/cossacks.exe", "editor", "cossacks.exe", "cossacks")
        assertEquals(mapOf("linux" to "cossacks", "windows" to "cossacks.exe"), platforms(files, starts))
        assertEquals("bin/win64/cossacks.exe", platforms(files, starts, branch = "beta")["windows"])
    }

    // ---- games ----

    private fun installed(copy: String, platform: String, build: Long, branch: String = "public", at: Long = build, manifests: Map<Long, String> = mapOf(1L to "$build$platform"), version: String = "") =
        InstalledSteamGame(7, "Game", "Game", 100, platform, File("/lib/$copy"), File("/lib/$copy.acf"), copy, branch, build, version, manifests, "Game", at)

    private fun setup(copy: String, platform: String, last: Long = 0, path: String = "/$copy/$platform", own: Boolean = false, favourite: Boolean = false) =
        SteamSetup(7, copy, platform, path, "env", last, favourite, own)

    private fun build(files: List<InstalledSteamGame>, setups: List<SteamSetup>, record: SteamGameRecord = SteamGameRecord(), names: Map<String, String> = emptyMap()) =
        SteamGames.build(7, "Game", files, setups, record, names)

    @Test fun oneInstallRunsOnEveryPlatformItHasAProgramFor() {
        val game = installed("", "linux", 5)
        val record = SteamGameRecord(programs = mapOf(SteamGames.filesKey(game.manifests) to listOf(SteamProgram("windows-arm64", "a.exe"), SteamProgram("linux", "l"), SteamProgram("windows", "w.exe"))))
        val version = build(listOf(game), listOf(setup("", "linux")), record)!!.versions.single()
        assertEquals(listOf("Linux", "Windows", "Windows ARM64"), version.ways.map { it.label })
        assertEquals("linux", version.defaultWay.id)
        assertNull("made when it is used", version.way("windows")!!.setup)
        assertEquals("w.exe", version.way("windows")!!.program)
    }

    @Test fun onlyTheDownloadedPlatformIsSetUpWithoutBeingAskedFor() {
        val game = installed("", "linux", 5)
        val programs = mapOf(SteamGames.filesKey(game.manifests) to listOf(SteamProgram("linux", "l"), SteamProgram("windows", "w.exe"), SteamProgram("windows-arm64", "a.exe")))
        fun coming(setups: List<SteamSetup>, problems: Map<String, String> = emptyMap()) =
            SteamGames.build(7, "Game", listOf(game), setups, SteamGameRecord(programs = programs), emptyMap(), problems)!!.versions.single().ways.filter { it.comesByItself }.map { it.id }
        assertEquals(listOf("linux"), coming(emptyList()))
        assertEquals("it is there", emptyList<String>(), coming(listOf(setup("", "linux"))))
        assertEquals("known not to work", emptyList<String>(), coming(emptyList(), mapOf(game.key to "no")))
    }

    @Test fun separateDownloadsOfOneBuildAreOneVersionAndDifferentBuildsAreTwo() {
        val files = listOf(installed("", "linux", 5), installed("7-w", "windows", 5), installed("7-old", "windows", 4))
        val game = build(files, listOf(setup("", "linux"), setup("7-w", "windows"), setup("7-old", "windows", last = 9)))!!
        assertEquals(listOf(5L, 4L), game.versions.map { it.buildId })
        assertEquals(listOf("" to "linux", "7-w" to "windows"), game.versions[0].ways.map { it.copyId to it.platform })
        assertEquals("first time: the one played last", 4L, game.default.buildId)
    }

    @Test fun theDefaultStaysWhateverIsPlayedOrInstalled() {
        val old = installed("", "linux", 4)
        var record = SteamGameRecord()
        record = SteamGames.settled(build(listOf(old), listOf(setup("", "linux")), record)!!, record)
        val both = listOf(old, installed("7-n", "windows", 9))
        val played = build(both, listOf(setup("", "linux"), setup("7-n", "windows", last = 99)), record)!!
        assertEquals(4L, played.default.buildId)
        val after = SteamGames.settled(played, record)
        assertSame("nothing new to write the second time", after, SteamGames.settled(build(both, listOf(setup("", "linux", 500), setup("7-n", "windows", 99)), after)!!, after))
    }

    @Test fun aDefaultIsABuildAndNotAFolderThatIsUsedAgain() {
        val record = SteamGameRecord(version = "public@4")
        // Build 4 was in the main folder and is gone; build 2 is there now, and 9 was played last.
        val game = build(listOf(installed("", "linux", 2), installed("7-n", "linux", 9)), listOf(setup("", "linux", 1), setup("7-n", "linux", 5)), record)!!
        assertEquals(9L, game.default.buildId)
        assertEquals("else the one installed last", 9L, build(listOf(installed("", "linux", 2), installed("7-n", "linux", 9)), emptyList(), record)!!.default.buildId)
    }

    @Test fun aDefaultPlatformIsKeptPerVersionAndAMissingOneIsReplaced() {
        val files = listOf(installed("", "linux", 5), installed("7-w", "windows", 5), installed("7-o", "linux", 4))
        val record = SteamGameRecord(version = "public@5", platforms = mapOf("public@5" to "windows", "public@4" to "windows-arm64"))
        val game = build(files, listOf(setup("", "linux", 9), setup("7-w", "windows")), record)!!
        assertEquals("windows", game.versions[0].defaultWay.id)
        assertEquals("linux", game.versions[1].defaultWay.id)
    }

    @Test fun aSetupOfThePersonsOwnServesItsPlatformAndAFurtherOneStaysReachable() {
        val game = installed("", "linux", 5)
        val own = setup("", "windows-arm64", last = 3, path = "/own", own = true)
        assertEquals("/own", build(listOf(game), listOf(setup("", "linux"), own))!!.versions.single().way("windows-arm64")!!.setup!!.path)
        val both = build(listOf(game), listOf(own, setup("", "windows-arm64", path = "/app"), setup("", "linux")))!!.versions.single()
        assertEquals("/app", both.way("windows-arm64")!!.setup!!.path)
        assertEquals("Windows ARM64 (env)", both.way("windows-arm64:/own")!!.label)
    }

    @Test fun aGameOfTheOldClientIsAVersionToo() {
        val game = build(emptyList(), listOf(setup("", "linux", favourite = true)))!!
        assertEquals(listOf("Installed by Steam"), game.versions.map { it.label })
        assertTrue(game.versions.single().files.isEmpty())
        assertTrue("its favourite is taken over", game.favourite)
        assertNull(build(emptyList(), emptyList()))
    }

    @Test fun versionsAreNamedByWhatIsKnownAndToldApartOnlyWhenNeeded() {
        val a = installed("", "linux", 5); val b = installed("7-b", "linux", 4, "beta"); val c = installed("7-c", "linux", 3, version = "0.34"); val d = installed("7-d", "linux", 2)
        assertEquals(listOf("Latest (build 5)", "beta", "0.34", "Latest (build 2)"), build(listOf(a, b, c, d), emptyList())!!.versions.map { it.label })
        val names = listOf(a, b).associate { SteamGames.filesKey(it.manifests) to "1.2" }
        assertEquals(listOf("1.2", "1.2 (beta)"), build(listOf(a, b), emptyList(), names = names)!!.versions.map { it.label })
    }

    @Test fun recordsAreReadBackAndADamagedFileIsAnEmptyOne() {
        val file = File(temp.newFolder(), "steam-games.json")
        val record = SteamGameRecord(true, "public@5", mapOf("public@5" to "windows"), listOf(SteamStart("a.exe", "windows", "64", "beta", "default")), mapOf("1:2" to listOf(SteamProgram("windows", "a.exe"))), mapOf("windows" to setOf(5L)))
        SteamGameRecords(file).update(7) { record }
        assertEquals(record, SteamGameRecords(file).get(7))
        assertEquals(SteamGameRecord(), SteamGameRecords(file).get(8))
        file.writeText("{oops")
        assertEquals(SteamGameRecord(), SteamGameRecords(file).get(7))
    }
}
