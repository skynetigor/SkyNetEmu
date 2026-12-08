package com.skynetemu.app.launch

import com.skynetemu.core.api.PlanEffect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** The effects added for the Android-libc launches: a link that must not replace anything, deleting a tree, and tolerated failures. */
class PlanExecutorEffectsTest {
    @Rule @JvmField val tmp = TemporaryFolder()

    @Test
    fun createSymlinkStoresTheTextAndFailsWhenSomethingIsThere() {
        val link = File(tmp.root, "l")
        PlanExecutor.apply(PlanEffect.CreateSymlink(link.path, "rel/target"))
        assertEquals("rel/target", Files.readSymbolicLink(link.toPath()).toString())
        assertThrows(IOException::class.java) { PlanExecutor.apply(PlanEffect.CreateSymlink(link.path, "other")) }
        assertEquals("rel/target", Files.readSymbolicLink(link.toPath()).toString())
    }

    @Test
    fun deleteTreeEmptiesFoldersAndRemovesLinksWithoutFollowingThem() {
        val outside = tmp.newFolder("outside")
        File(outside, "keep").writeText("x")
        val tree = tmp.newFolder("tree")
        File(tree, "a/b").mkdirs()
        File(tree, "a/b/f").writeText("y")
        Files.createSymbolicLink(File(tree, "toOutside").toPath(), outside.toPath())
        PlanExecutor.apply(PlanEffect.DeleteTree(tree.path))
        assertFalse(tree.exists())
        assertTrue(File(outside, "keep").isFile)
        PlanExecutor.apply(PlanEffect.DeleteTree(File(tmp.root, "missing").path))
    }

    @Test
    fun aBestEffortEffectNeverFails() {
        val missingParent = File(tmp.root, "nope/file")
        assertThrows(IOException::class.java) { PlanExecutor.apply(PlanEffect.WriteFile(missingParent.path, "x")) }
        PlanExecutor.apply(PlanEffect.BestEffort(PlanEffect.WriteFile(missingParent.path, "x")))
        assertFalse(missingParent.exists())
        val ok = File(tmp.root, "ok")
        PlanExecutor.apply(PlanEffect.BestEffort(PlanEffect.WriteFile(ok.path, "y")))
        assertEquals("y", ok.readText())
    }

    @Test
    fun aFailedBestEffortLinkIsReportedWithTheOldTextWhenThePlanNamesADiagnostic() {
        val warnings = ArrayList<String>()
        val reporter = PlanExecutor.FailureReporter { warnings.add(it) }
        val link = File(tmp.root, "icudtl.dat")
        link.writeText("in the way")
        PlanExecutor.apply(PlanEffect.BestEffort(PlanEffect.CreateSymlink(link.path, "bin/icudtl.dat"), "Cannot link ${link.path}"), reporter)
        // the old code: "Cannot link " + link + ": " + ErrnoException.getMessage()
        assertEquals(listOf("Cannot link ${link.path}: symlink failed: EEXIST (File exists)"), warnings)
        // without a diagnostic the failure stays silent, and a success reports nothing
        PlanExecutor.apply(PlanEffect.BestEffort(PlanEffect.CreateSymlink(link.path, "x")), reporter)
        val fresh = File(tmp.root, "fresh")
        PlanExecutor.apply(PlanEffect.BestEffort(PlanEffect.CreateSymlink(fresh.path, "x"), "Cannot link ${fresh.path}"), reporter)
        assertEquals(1, warnings.size)
        assertTrue(Files.isSymbolicLink(fresh.toPath()))
        // a plain write that fails, reported the same way
        val missing = File(tmp.root, "nope/file")
        PlanExecutor.apply(PlanEffect.BestEffort(PlanEffect.WriteFile(missing.path, "x"), "Cannot write"), reporter)
        assertEquals(2, warnings.size)
        assertTrue(warnings[1].startsWith("Cannot write: "))
        // no reporter: still tolerated
        PlanExecutor.apply(PlanEffect.BestEffort(PlanEffect.CreateSymlink(link.path, "x"), "Cannot link"))
    }
}
