package com.skynetemu.app.steamlibrary

import com.winlator.cmod.linux.DepotSelection
import com.winlator.cmod.linux.SteamAppInfo
import `in`.dragonbra.javasteam.enums.EDepotFileFlag
import `in`.dragonbra.javasteam.types.ChunkData
import `in`.dragonbra.javasteam.types.DepotManifest
import `in`.dragonbra.javasteam.types.FileData
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.EnumSet

/** Updates: when there is one, what it changes, and that the game is whole wherever it stops. */
class SteamUpdateTest {
    @get:Rule val temp = TemporaryFolder()

    // ---- a game made of blocks of letters: one block is one chunk ----

    private val block = 16
    private fun content(blocks: String) = blocks.flatMap { c -> List(block) { c.code.toByte() } }.toByteArray()

    private fun file(name: String, blocks: String, vararg flags: EDepotFileFlag): FileData {
        val bytes = content(blocks)
        val chunks = blocks.indices.mapTo(ArrayList()) { i -> ChunkData(SteamUpdateStage.sha1(bytes.copyOfRange(i * block, (i + 1) * block)), 0, (i * block).toLong(), 7, block) }
        val set = EnumSet.noneOf(EDepotFileFlag::class.java).also { it.addAll(flags) }
        return FileData(name, SteamUpdateStage.sha1(name.lowercase().toByteArray()), chunks, set, bytes.size.toLong(), SteamUpdateStage.sha1(bytes), "")
    }

    private fun list(depot: Int, id: Long, vararg files: FileData) = DepotManifest().also { it.depotID = depot; it.manifestGID = id; it.files = arrayListOf(*files) }

    private fun save(folder: File, vararg lists: DepotManifest) {
        folder.mkdirs()
        for (l in lists) l.saveToFile(File(folder, "${l.depotID}_${l.manifestGID}.manifest").path)
    }

    private val library: File by lazy { temp.newFolder("lib") }
    private fun game(path: String) = File(library, "steamapps/common/Game/$path")
    private fun text(path: String) = String(game(path).readBytes()).toList().chunked(block).joinToString("") { it[0].toString() }

    private val oldList = list(11, 100, file("data", "", EDepotFileFlag.Directory), file("data/big.pak", "ABCDEF"), file("data/same.pak", "XYZ"), file("old/gone.txt", "G"),
        file("Readme.TXT", "R"), file("user.cfg", "U", EDepotFileFlag.UserConfig))
    // "N" was put in at the front, so every block of big.pak is somewhere else; "Q" is new too.
    private val newList = list(11, 200, file("data", "", EDepotFileFlag.Directory), file("data/big.pak", "NABCQF"), file("data/same.pak", "XYZ"), file("data/new/more.pak", "ZM"),
        file("readme.txt", "R"), file("user.cfg", "V", EDepotFileFlag.UserConfig), file("nothing.flag", ""))

    private fun install(): SteamInstallPlan {
        for (f in oldList.files) if (EDepotFileFlag.Directory !in f.flags) game(f.fileName).let { it.parentFile!!.mkdirs(); it.writeBytes(ByteArray(0)) }
        game("data/big.pak").writeBytes(content("ABCDEF")); game("data/same.pak").writeBytes(content("XYZ")); game("old/gone.txt").writeBytes(content("G"))
        game("Readme.TXT").writeBytes(content("R")); game("user.cfg").writeText("mine"); game("save.dat").writeText("my save")
        save(game(".DepotDownloader"), oldList)
        val before = SteamInstallPlan(7, "Game", "Game", 1, "windows", "public", "english", listOf(DepotSelection.pick(11, "100", 10)), library)
        SteamInstaller.writeRecord(before, "windows", 5, 1000)
        return SteamInstallPlan(7, "Game", "Game", 2, "windows", "public", "english", listOf(DepotSelection.pick(11, "200", 12)), library, update = SteamUpdateBase(1, mapOf(11L to "100")))
    }

    private fun installed() = SteamUninstaller.find(library, 7)!!

    /** What the downloader does: completes the files of the list it was given, and nothing else. */
    private fun downloads(request: DepotEngine.DepotRequest): List<String> {
        val given = DepotManifest.loadFromFile(File(request.directory, ".DepotDownloader/${request.depots.single()}_${request.manifests.single()}.manifest").path)!!
        for (f in given.files) {
            val blocks = newList.files.first { it.fileName == f.fileName }
            File(request.directory, f.fileName).let { it.parentFile!!.mkdirs(); it.writeBytes(content(mapOf("data/big.pak" to "NABCQF", "data/new/more.pak" to "ZM").getValue(blocks.fileName))) }
        }
        return given.files.map { it.fileName }
    }

    private fun stage(plan: SteamInstallPlan, stopped: () -> Boolean = { false }) = SteamUpdateStage(plan, stopped).also { s ->
        s.missingLists()?.let { save(File(it.directory, ".DepotDownloader"), newList) }
    }

    private fun build(plan: SteamInstallPlan): SteamUpdateStage {
        val stage = stage(plan)
        val diff = stage.compare()
        val left = stage.prepare(diff) { _, _ -> }
        stage.download(diff, left)?.let { downloads(it) }
        stage.check(diff) { _, _ -> }
        return stage
    }

    private fun assertNewBuild() {
        assertEquals("NABCQF", text("data/big.pak")); assertEquals("XYZ", text("data/same.pak")); assertEquals("ZM", text("data/new/more.pak")); assertEquals("R", text("Readme.TXT"))
        assertFalse(game("old").exists())
        assertEquals("the person's settings stay", "mine", game("user.cfg").readText())
        assertEquals("the game's own files stay", "my save", game("save.dat").readText())
        assertEquals(0L, game("nothing.flag").length()); assertTrue(game("nothing.flag").isFile)
        assertEquals(2L, installed().buildId); assertEquals(mapOf(11L to "200"), installed().manifests)
        assertEquals(listOf("11_200.manifest"), game(".DepotDownloader").list()!!.filter { it.endsWith(".manifest") })
        assertFalse(File(library, "steamapps/downloading").exists())
    }

    // ---- what changes ----

    @Test fun onlyChangedFilesAreTouchedAndChunksAreFoundWhereverTheyWere() {
        val plan = install()
        val diff = stage(plan).compare()
        assertEquals(listOf("data/big.pak", "data/new/more.pak"), diff.changed.map { it.path })
        assertEquals(listOf("old/gone.txt"), diff.removed.map { it.path })
        assertEquals(listOf("nothing.flag"), diff.empty.map { it.path })
        // N, Q and M are new; A, B, C, F moved and Z comes from another file.
        assertEquals(3 * 7L, diff.downloadBytes)
    }

    @Test fun anUpdateGivesTheNewBuildAndLeavesTheOldOneAloneUntilTheSwap() {
        val plan = install()
        val stage = stage(plan)
        val diff = stage.compare()
        assertEquals(21, stage.prepare(diff) { _, _ -> })
        val request = stage.download(diff, 21)!!
        assertArrayEquals(content("ABC"), File(request.directory, "data/big.pak").readBytes().copyOfRange(block, 4 * block))
        assertEquals("the downloader is told of the changed files only", listOf("data/big.pak", "data/new/more.pak"), downloads(request))
        stage.check(diff) { _, _ -> }
        assertEquals("ABCDEF", text("data/big.pak")); assertEquals(1L, installed().buildId); assertTrue(game("old/gone.txt").isFile)
        stage.swap(5, 2000)
        assertNewBuild()
    }

    @Test fun aFileThatIsNotRightIsFetchedAgainAndNothingIsSwapped() {
        val plan = install()
        val stage = stage(plan)
        val diff = stage.compare()
        val left = stage.prepare(diff) { _, _ -> }
        val request = stage.download(diff, left)!!
        downloads(request)
        val bad = File(request.directory, "data/big.pak").also { it.writeBytes(content("NABCQX")) }
        assertThrows(IOException::class.java) { stage.check(diff) { _, _ -> } }
        assertFalse(stage.ready); assertFalse(bad.exists()); assertEquals(1L, installed().buildId)
        build(plan).swap(5, 2000)
        assertNewBuild()
    }

    @Test fun aStoppedUpdateLeavesTheGameAsItIsAndGoesOn() {
        val plan = install()
        var calls = 0
        val stage = stage(plan) { ++calls > 3 }
        assertThrows(SteamUpdateStopped::class.java) { stage.prepare(stage.compare()) { _, _ -> } }
        assertEquals("ABCDEF", text("data/big.pak"))
        build(plan).swap(5, 2000)
        assertNewBuild()
    }

    @Test fun aSwapThatWasCutOffAnywhereIsFinished() {
        val plan = install()
        val stage = build(plan)
        // As if the app was killed after the first file was moved and the old one deleted.
        File(stage.folder, "swapping").writeText("")
        game("old/gone.txt").delete()
        assertTrue(File(stage.folder, "files/data/big.pak").renameTo(game("data/big.pak")))
        SteamUnfinished.write(plan)
        assertEquals("it is still to be finished", 1, SteamUnfinished.all(library).size)
        assertTrue(SteamUpdateStage(plan).begun)
        assertFalse("half in place it cannot be thrown away", SteamUnfinished.discard(plan))
        SteamUpdateStage(plan).swap(5, 2000)
        assertNewBuild()
        assertEquals("its record goes by itself", 0, SteamUnfinished.all(library).size)
        assertNull(SteamUnfinished.read(library, "", 7))
    }

    @Test fun cancellingDeletesOnlyWhatIsBesideTheGame() {
        val plan = install()
        val stage = build(plan)
        SteamUnfinished.write(plan)
        assertTrue(SteamUnfinished.discard(plan))
        assertFalse(stage.folder.exists()); assertNull(SteamUnfinished.read(library, "", 7))
        assertEquals("ABCDEF", text("data/big.pak")); assertEquals(1L, installed().buildId)
    }

    @Test fun anUpdateOfABuildThatIsNotThereAnyMoreIsDropped() {
        val plan = install()
        val stage = stage(plan)
        SteamUnfinished.write(plan)
        assertEquals(1, SteamUnfinished.all(library).size)
        SteamInstaller.writeRecord(SteamInstallPlan(7, "Game", "Game", 3, "windows", "public", "english", listOf(DepotSelection.pick(11, "300", 10)), library), "windows", 5, 3000)
        assertEquals(0, SteamUnfinished.all(library).size)
        assertFalse(stage.folder.exists())
    }

    @Test fun deletingTheGameTakesItsUpdateAlong() {
        val plan = install()
        val stage = build(plan)
        SteamUnfinished.write(plan)
        assertTrue(SteamUninstaller.uninstall(library, 7, false) is UninstallResult.Done)
        assertFalse(stage.folder.exists()); assertNull(SteamUnfinished.read(library, "", 7)); assertFalse(game("").exists())
    }

    @Test fun withoutTheOldListsTheInstalledFilesAreLookedInto() {
        val plan = install()
        game(".DepotDownloader").deleteRecursively()
        val stage = stage(plan)
        assertFalse(stage.quick)
        val diff = stage.compare()
        assertEquals("big.pak has the same size and other content", listOf("data/big.pak", "data/new/more.pak"), diff.changed.map { it.path })
        assertEquals("F is still at its place", 7 * 7L, stage.prepare(diff) { _, _ -> })
        assertEquals("what the old build had is not known", emptyList<String>(), diff.removed.map { it.path })
    }

    @Test fun aNameThatLeavesTheGamesFolderIsRefused() {
        assertThrows(IOException::class.java) { SteamUpdateDiff.merge(listOf(11L to list(11, 1, file("../other/x", "A")))) }
    }

    @Test fun theLastDepotHasTheLastWordAboutAFile() {
        val merged = SteamUpdateDiff.merge(listOf(1L to list(1, 1, file("a.txt", "A")), 2L to list(2, 1, file("A.TXT", "B"))))
        assertEquals(2L, merged.getValue("a.txt").depot)
    }

    // ---- when there is one ----

    private fun info(build: String, manifest: String, dlc: String? = null): SteamAppInfo {
        fun node(vararg p: Pair<String, Any>): Map<String, Any> = linkedMapOf(*p)
        val depots = LinkedHashMap<String, Any>()
        depots["11"] = node("config" to node("oslist" to "windows"), "manifests" to node("public" to node("gid" to manifest, "size" to "10", "download" to "5")))
        depots["12"] = node("config" to node("oslist" to "linux"), "manifests" to node("public" to node("gid" to "900$build", "size" to "10", "download" to "5")))
        if (dlc != null) depots["13"] = node("config" to node("oslist" to "windows"), "dlcappid" to dlc, "manifests" to node("public" to node("gid" to "77", "size" to "1", "download" to "1")))
        depots["branches"] = node("public" to node("buildid" to build), "beta" to node("buildid" to "99"))
        return SteamAppInfo.fromTree(7, node("common" to node("name" to "Game"), "config" to node("installdir" to "Game"), "depots" to depots))
    }

    private fun copy(build: Long, manifests: Map<Long, String>, branch: String = "public", version: String = "", id: String = "", title: String = "Game") =
        InstalledSteamGame(7, "Game", "Game", 10, "windows", File("/g"), File("/m"), id, branch, build, version, manifests, title)

    private fun update(info: SteamAppInfo, game: InstalledSteamGame, others: List<InstalledSteamGame> = emptyList(), owned: Set<Long> = setOf(7)) =
        SteamUpdateRules.plan(info, game, owned, others, File("/lib"))

    @Test fun onlyTheLatestPublicVersionFollowsSteam() {
        val old = mapOf(11L to "100")
        val plan = update(info("2", "200"), copy(1, old, id = "7-windows-public-1", title = "Game (build 1)"))!!
        assertEquals(mapOf(11L to "200"), plan.files); assertEquals(1L, plan.update!!.buildId); assertEquals(old, plan.update!!.manifests)
        assertEquals("the copy keeps its place", "7-windows-public-1", plan.copyId); assertEquals("Game (build 2)", plan.title)
        assertNull(update(info("2", "200"), copy(1, old, branch = "beta")))
        assertNull(update(info("2", "200"), copy(1, old, version = "0.39")))
    }

    @Test fun aNewBuildForAnotherPlatformIsNoUpdate() = assertNull(update(info("2", "100"), copy(1, mapOf(11L to "100"))))

    @Test fun aBoughtDlcIsAnUpdateOfTheSameBuild() {
        val game = copy(1, mapOf(11L to "100"))
        assertNull(update(info("1", "100", dlc = "8"), game))
        assertEquals(setOf(11L, 13L), update(info("1", "100", dlc = "8"), game, owned = setOf(7, 8))!!.files.keys)
        assertNull("another choice of depots for the same build is none", update(info("1", "100"), copy(1, mapOf(11L to "100", 14L to "5"))))
    }

    @Test fun aBuildThatIsInstalledBesideItIsNotOffered() =
        assertNull(update(info("2", "200"), copy(1, mapOf(11L to "100")), listOf(copy(2, mapOf(11L to "200"), id = "7-windows-public-2"))))

    @Test fun theRecordOfAnUpdateIsReadBackAsItWas() {
        val plan = install()
        SteamUnfinished.write(plan, 5, 21)
        val back = SteamUnfinished.read(library, "", 7)!!
        assertEquals(plan.files, back.plan.files); assertEquals(plan.update!!.manifests, back.plan.update!!.manifests); assertEquals(1L, back.plan.update!!.buildId); assertEquals(5L, back.done)
    }

    @Test fun theDefaultGoesOverToTheNewBuild() {
        val record = SteamGameRecord(version = "public@1", platforms = mapOf("public@1" to "windows-arm64", "beta@9" to "linux"), programs = mapOf("11:100" to emptyList()))
        val moved = SteamGames.moved(record, "public@1", "public@2", "11:100", keepOld = false)
        assertEquals("public@2", moved.version); assertEquals(mapOf("beta@9" to "linux", "public@2" to "windows-arm64"), moved.platforms); assertEquals(emptySet<String>(), moved.programs.keys)
        val kept = SteamGames.moved(record.copy(version = "beta@9"), "public@1", "public@2", "11:100", keepOld = true)
        assertEquals("beta@9", kept.version); assertNotNull(kept.platforms["public@1"]); assertEquals("windows-arm64", kept.platforms["public@2"])
    }

    @Test fun aPlaceThatAnUpdatedCopyKeepsIsNotGivenAway() {
        val id = "7-windows-public-1"
        assertEquals(id, SteamCopies.free(library, 7, id))
        File(library, "copies/$id/steamapps").mkdirs(); File(library, "copies/$id/steamapps/appmanifest_7.acf").writeText("x")
        assertEquals("$id-2", SteamCopies.free(library, 7, id))
        assertTrue(SteamCopies.valid("$id-2"))
    }
}
