package com.skynetemu.app.steamlibrary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class SteamCloudSyncTest {
    @get:Rule val temp = TemporaryFolder()

    private class FakeCloud(val files: MutableMap<String, ByteArray> = HashMap(), val times: MutableMap<String, Long> = HashMap(), var failList: Boolean = false) : CloudEngine {
        var change = 19L
        val uploads = ArrayList<String>()
        override fun cloudList(appId: Int): CloudListing {
            if (failList) throw IOException("offline")
            return CloudListing(change, files.map { (n, b) -> CloudFile(n, SteamCloudSync.sha1(b), b.size, times[n] ?: 1_000_000L, false) })
        }
        override fun cloudDownload(appId: Int, file: CloudFile): ByteArray = files[file.name]!!
        override fun cloudUpload(appId: Int, files: List<CloudUpload>) { for (f in files) { this.files[f.name] = f.bytes; times[f.name] = f.timeMillis; uploads.add(f.name) } }
    }

    private fun sync(cloud: CloudEngine, app: File) = SteamCloudSync(cloud, 203160, app)
    private fun remote(app: File, name: String) = File(app, "remote/$name")
    private fun local(app: File, name: String, text: String, millis: Long = 5_000_000L) { val f = remote(app, name); f.parentFile!!.mkdirs(); f.writeText(text); f.setLastModified(millis) }

    @Test fun aFreshProfileTheGameJustMadeNeverReplacesTheCloudSaves() {
        val app = temp.newFolder()
        local(app, "profile.macdat", "empty-stub")
        val cloud = FakeCloud(mutableMapOf("profile.macdat" to "my-real-profile".toByteArray(), "save1.macdat" to "my-save".toByteArray()))
        val result = sync(cloud, app).beforeGame()
        assertEquals("my-real-profile", remote(app, "profile.macdat").readText())
        assertEquals("my-save", remote(app, "save1.macdat").readText())
        assertTrue("the stub is kept in a backup", result.backedUp.contains("profile.macdat"))
        assertTrue(File(app, "skynet-cloud-backup").walkTopDown().any { it.isFile && it.readText() == "empty-stub" })
        assertTrue("nothing was uploaded over the cloud", cloud.uploads.isEmpty())
    }

    @Test fun savesPlayedAfterTheSyncGoUpAndTheCloudIsNotTouchedBefore() {
        val app = temp.newFolder()
        val cloud = FakeCloud(mutableMapOf("save1.macdat" to "v1".toByteArray()))
        sync(cloud, app).beforeGame()
        local(app, "save1.macdat", "v2-played", 9_000_000L)
        val after = sync(cloud, app).afterGame()
        assertEquals(listOf("save1.macdat"), after.uploaded)
        assertEquals("v2-played", String(cloud.files["save1.macdat"]!!))
    }

    @Test fun afterTheGameNothingIsEverTakenFromTheCloud() {
        val app = temp.newFolder()
        local(app, "profile.macdat", "stub")
        val cloud = FakeCloud(mutableMapOf("profile.macdat" to "cloud-copy".toByteArray()))
        val after = sync(cloud, app).afterGame()          // never synced here: a first sync with differing files is left for the next start
        assertEquals("stub", remote(app, "profile.macdat").readText())
        assertEquals("cloud-copy", String(cloud.files["profile.macdat"]!!))
        assertTrue(after.uploaded.isEmpty())
    }

    @Test fun aNewerCloudFileIsTakenAtTheNextStart() {
        val app = temp.newFolder()
        val cloud = FakeCloud(mutableMapOf("save1.macdat" to "v1".toByteArray()))
        sync(cloud, app).beforeGame()
        cloud.files["save1.macdat"] = "v2-from-another-device".toByteArray()
        val result = sync(cloud, app).beforeGame()
        assertEquals(listOf("save1.macdat"), result.downloaded)
        assertEquals("v2-from-another-device", remote(app, "save1.macdat").readText())
    }

    @Test fun whenBothSidesChangedTheNewerWinsAndTheOtherIsKept() {
        val app = temp.newFolder()
        val cloud = FakeCloud(mutableMapOf("save1.macdat" to "v1".toByteArray()), mutableMapOf("save1.macdat" to 2_000_000L))
        sync(cloud, app).beforeGame()
        cloud.files["save1.macdat"] = "cloud-v2".toByteArray(); cloud.times["save1.macdat"] = 3_000_000L
        local(app, "save1.macdat", "local-v2", 8_000_000L)
        val result = sync(cloud, app).beforeGame()
        assertEquals("local-v2", String(cloud.files["save1.macdat"]!!))
        assertTrue(result.backedUp.any { it.startsWith("save1.macdat") })
        assertTrue(File(app, "skynet-cloud-backup").walkTopDown().any { it.isFile && it.readText() == "cloud-v2" })
    }

    @Test fun anUnreachableCloudChangesNothing() {
        val app = temp.newFolder()
        local(app, "save1.macdat", "mine")
        val cloud = FakeCloud(failList = true)
        try { sync(cloud, app).beforeGame(); throw AssertionError("should fail") } catch (e: IOException) { }
        assertEquals("mine", remote(app, "save1.macdat").readText())
    }

    @Test fun theIndexTheLibraryReadsGetsAnEntryForEachSyncedFile() {
        val app = temp.newFolder()
        File(app, "remotecache.vdf").writeText("\"203160\"\n{\n\t\"ChangeNumber\"\t\t\"0\"\n\t\"OSType\"\t\t\"-203\"\n\t\"profile.macdat\"\n\t{\n\t\t\"root\"\t\t\"0\"\n\t\t\"sha\"\t\t\"x\"\n\t\t\"syncstate\"\t\t\"3\"\n\t}\n}\n")
        val cloud = FakeCloud(mutableMapOf("profile.macdat" to "real".toByteArray(), "save1.macdat" to "save".toByteArray()))
        sync(cloud, app).beforeGame()
        val index = RemoteCacheVdf.read(File(app, "remotecache.vdf"))
        assertEquals("19", index.changeNumber)
        assertEquals("-203", index.osType)
        assertEquals(setOf("profile.macdat", "save1.macdat"), index.entries.keys)
        assertEquals(SteamCloudSync.sha1("real".toByteArray()), index.entries["profile.macdat"]!!["sha"])
        assertEquals("1", index.entries["profile.macdat"]!!["syncstate"])
    }

    @Test fun namesThatLeaveTheFolderAreIgnored() {
        val app = temp.newFolder()
        val cloud = FakeCloud(mutableMapOf("../evil" to "x".toByteArray(), "/abs" to "x".toByteArray(), "ok.dat" to "y".toByteArray()))
        sync(cloud, app).beforeGame()
        assertTrue(File(app, "remote/ok.dat").isFile)
        assertFalse(File(app, "evil").exists())
    }

    @Test fun theRulesInOnePlace() {
        fun cf(sha: String) = CloudFile("a", sha, 1, 100, false)
        assertEquals(CloudAction.DOWNLOAD, CloudRules.decide(cf("c"), null, 0, 0, null, false))
        assertEquals(CloudAction.NONE, CloudRules.decide(cf("c"), null, 0, 0, null, true))
        assertEquals(CloudAction.UPLOAD, CloudRules.decide(null, "l", 5, 3, null, true))
        assertEquals(CloudAction.NONE, CloudRules.decide(null, "l", 5, 0, null, false))
        assertEquals(CloudAction.NONE, CloudRules.decide(cf("x"), "x", 5, 3, "x", false))
        assertEquals(CloudAction.DOWNLOAD, CloudRules.decide(cf("c"), "l", 5, 3, "l", false))
        assertEquals(CloudAction.UPLOAD, CloudRules.decide(cf("c"), "l", 5, 3, "c", false))
        assertEquals(CloudAction.SKIP, CloudRules.decide(cf("c"), "l", 5, 0, "c", false))
        assertEquals(CloudAction.DOWNLOAD_KEEPING_LOCAL, CloudRules.decide(cf("c"), "l", 5, 3, null, false))
    }
}
