package com.skynetemu.app.launch

import com.skynetemu.core.api.LaunchPlan
import com.skynetemu.core.api.PlanEffect
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Paths
import java.nio.file.StandardCopyOption

/**
 * Performs the file effects of a [LaunchPlan], in list order, and nothing else: the plan's command, environment and hooks are
 * data for the launcher. This is the only place the launch-plan pattern touches the file system, so a test can point it at a
 * temporary directory and a plan can be inspected without ever running it.
 */
object PlanExecutor {
    /** Told about a tolerated failure that the plan asked to have reported (the edge decides the log tag, level and error reporting). */
    fun interface FailureReporter {
        fun warn(message: String)
    }

    @JvmStatic
    @Throws(IOException::class)
    fun apply(plan: LaunchPlan) {
        for (planned in plan.effects) apply(planned.effect)
    }

    @Throws(IOException::class)
    fun apply(effect: PlanEffect) = apply(effect, null)

    @Throws(IOException::class)
    fun apply(effect: PlanEffect, reporter: FailureReporter?) {
        when (effect) {
            is PlanEffect.CreateDirectory -> Files.createDirectories(File(effect.path).toPath())
            is PlanEffect.WriteFile -> Files.write(File(effect.path).toPath(), effect.text.toByteArray(StandardCharsets.UTF_8))
            is PlanEffect.CopyFile ->
                Files.copy(File(effect.source).toPath(), File(effect.target).toPath(), StandardCopyOption.REPLACE_EXISTING)
            is PlanEffect.CreateSymlink -> Files.createSymbolicLink(File(effect.link).toPath(), Paths.get(effect.target))
            is PlanEffect.DeleteTree -> deleteTree(File(effect.path))
            is PlanEffect.ClearDirectory -> clearDirectory(File(effect.path))
            is PlanEffect.CreateFileIfMissing -> File(effect.path).createNewFile()
            is PlanEffect.BestEffort ->
                try {
                    apply(effect.effect, reporter)
                } catch (failure: Exception) {
                    // tolerated by the plan: the launch goes on; reported only when the plan names a diagnostic (the old code's warnings)
                    if (effect.diagnostic != null) reporter?.warn(effect.diagnostic + ": " + failureText(effect.effect, failure))
                }
            is PlanEffect.EnsureSymlink -> {
                val link = File(effect.link).toPath()
                val target = Paths.get(effect.target)
                if (Files.isSymbolicLink(link) && Files.readSymbolicLink(link) == target) return
                Files.deleteIfExists(link)
                Files.createSymbolicLink(link, target)
            }
        }
    }

    /** The failure text as the old code printed it: `Os.symlink` failures read "symlink failed: EACCES (Permission denied)". */
    private fun failureText(effect: PlanEffect, failure: Exception): String? {
        if (effect is PlanEffect.CreateSymlink) when (failure) {
            is java.nio.file.FileAlreadyExistsException -> return "symlink failed: EEXIST (File exists)"
            is java.nio.file.AccessDeniedException -> return "symlink failed: EACCES (Permission denied)"
            is java.nio.file.NoSuchFileException -> return "symlink failed: ENOENT (No such file or directory)"
        }
        return failure.message
    }

    /** Like the old `FileUtils.clear`: everything inside goes (links are removed, never followed), the folder stays; a path that is no folder is fine. */
    private fun clearDirectory(folder: File) {
        if (!folder.isDirectory) return
        folder.listFiles()?.forEach { child ->
            val path = child.toPath()
            if (child.isDirectory && !Files.isSymbolicLink(path)) clearDirectory(child)
            if (!child.delete()) throw IOException("Cannot delete " + child)
        }
    }

    /** Like the old `FileUtils.delete`: a link is removed, never followed; folders are emptied first. Missing paths are fine. */
    private fun deleteTree(file: File) {
        val path = file.toPath()
        if (Files.isDirectory(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            file.listFiles()?.forEach { deleteTree(it) }
        }
        Files.deleteIfExists(path)
    }
}
