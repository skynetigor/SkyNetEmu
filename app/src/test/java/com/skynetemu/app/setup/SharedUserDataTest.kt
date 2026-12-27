package com.skynetemu.app.setup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class SharedUserDataTest {
    @get:Rule val temp = TemporaryFolder()

    /** A layout like the app's: <home>/xuser-N/.wine/drive_c/users/xuser and <home>/userdata-shared. */
    private fun prefix(home: File, n: Int): File = File(home, "xuser-$n/.wine/drive_c/users/xuser").apply {
        for (f in SharedUserData.FOLDERS) File(this, f.relative).mkdirs()
        File(this, "Desktop").mkdirs()
    }

    private fun write(file: File, text: String, time: Long? = null) { file.parentFile.mkdirs(); file.writeText(text); time?.let { file.setLastModified(it) } }

    @Test fun theSaveFoldersBecomeRelativeLinksToTheSharedFolderAndKeepTheirFiles() {
        val home = temp.newFolder(); val shared = File(home, "userdata-shared"); val user = prefix(home, 2)
        write(File(user, "Documents/My Games/Game/save1.dat"), "progress")
        write(File(user, "AppData/Local/Studio/config.ini"), "x=1")
        write(File(user, "Desktop/shortcut.lnk"), "stays")
        val r = SharedUserData.link(user, shared, "2")
        assertEquals(5, r.linked); assertTrue(r.problems.isEmpty())
        for (f in SharedUserData.FOLDERS) {
            val link = File(user, f.relative).toPath()
            assertTrue(f.relative, Files.isSymbolicLink(link))
            assertFalse("relative: " + Files.readSymbolicLink(link), Files.readSymbolicLink(link).isAbsolute)
        }
        assertEquals("progress", File(user, "Documents/My Games/Game/save1.dat").readText())
        assertEquals("progress", File(shared, "Documents/My Games/Game/save1.dat").readText())
        assertEquals("x=1", File(shared, "AppData-Local/Studio/config.ini").readText())
        // Desktop and the rest of the profile stay in the prefix.
        assertFalse(Files.isSymbolicLink(File(user, "Desktop").toPath()))
        assertEquals("stays", File(user, "Desktop/shortcut.lnk").readText())
    }

    @Test fun twoEnvironmentsSeeTheSameFilesAndRepeatingChangesNothing() {
        val home = temp.newFolder(); val shared = File(home, "userdata-shared")
        val a = prefix(home, 2); val b = prefix(home, 3)
        write(File(a, "Saved Games/Game/slot1"), "from a")
        SharedUserData.link(a, shared, "2"); SharedUserData.link(b, shared, "3")
        assertEquals("from a", File(b, "Saved Games/Game/slot1").readText())
        write(File(b, "Documents/notes.txt"), "from b")
        assertEquals("from b", File(a, "Documents/notes.txt").readText())
        val again = SharedUserData.link(a, shared, "2")
        assertEquals(0, again.linked); assertEquals(0, again.merged)
    }

    @Test fun aFileInBothPlacesKeepsTheNewerAndNothingIsLost() {
        val home = temp.newFolder(); val shared = File(home, "userdata-shared"); val user = prefix(home, 2)
        write(File(shared, "Documents/slot.sav"), "old shared", 1_000_000)
        write(File(user, "Documents/slot.sav"), "newer in the prefix", 5_000_000)
        write(File(user, "Documents/other.sav"), "only here")
        val r = SharedUserData.link(user, shared, "2")
        assertEquals(1, r.kept)
        assertEquals("newer in the prefix", File(shared, "Documents/slot.sav").readText())
        assertEquals("old shared", File(shared, "Documents/slot.sav.from-2").readText())
        assertEquals("only here", File(shared, "Documents/other.sav").readText())
        // And the other way: the shared one is newer.
        val user2 = prefix(home, 3)
        write(File(shared, "Documents/slot2.sav"), "newer shared", 9_000_000)
        write(File(user2, "Documents/slot2.sav"), "older prefix", 2_000_000)
        SharedUserData.link(user2, shared, "3")
        assertEquals("newer shared", File(shared, "Documents/slot2.sav").readText())
        assertEquals("older prefix", File(shared, "Documents/slot2.sav.from-3").readText())
    }

    @Test fun identicalFilesAreNotConflicts() {
        val home = temp.newFolder(); val shared = File(home, "userdata-shared"); val user = prefix(home, 2)
        write(File(shared, "Documents/a.txt"), "same"); write(File(user, "Documents/a.txt"), "same")
        val r = SharedUserData.link(user, shared, "2")
        assertEquals(0, r.kept)
        assertFalse(File(shared, "Documents/a.txt.from-2").exists())
    }

    @Test fun aMissingFolderIsMadeAsALink() {
        val home = temp.newFolder(); val shared = File(home, "userdata-shared")
        val user = File(home, "xuser-4/.wine/drive_c/users/xuser").apply { mkdirs() }
        val r = SharedUserData.link(user, shared, "4")
        assertEquals(5, r.linked)
        File(user, "AppData/LocalLow/G/x.bin").also { it.parentFile.mkdirs(); it.writeText("1") }
        assertEquals("1", File(shared, "AppData-LocalLow/G/x.bin").readText())
    }

    @Test fun deletingAnEnvironmentLeavesTheSharedFilesAlone() {
        val home = temp.newFolder(); val shared = File(home, "userdata-shared"); val user = prefix(home, 2)
        write(File(user, "Documents/keep.sav"), "keep me")
        SharedUserData.link(user, shared, "2")
        // What the app's FileUtils.delete does: a directory that is a link is removed as a link, never followed.
        fun delete(f: File) {
            if (f.isDirectory && !Files.isSymbolicLink(f.toPath())) f.listFiles()?.forEach(::delete)
            f.delete()
        }
        delete(File(home, "xuser-2"))
        assertFalse(File(home, "xuser-2").exists())
        assertEquals("keep me", File(shared, "Documents/keep.sav").readText())
    }

    @Test fun aNonFolderInTheWayIsReportedNotOverwritten() {
        val home = temp.newFolder(); val shared = File(home, "userdata-shared")
        val user = File(home, "xuser-2/.wine/drive_c/users/xuser").apply { mkdirs() }
        write(File(user, "Documents"), "a file where a folder should be")
        val r = SharedUserData.link(user, shared, "2")
        assertEquals(1, r.problems.size)
        assertEquals("a file where a folder should be", File(user, "Documents").readText())
        assertEquals(4, r.linked)
    }
}
