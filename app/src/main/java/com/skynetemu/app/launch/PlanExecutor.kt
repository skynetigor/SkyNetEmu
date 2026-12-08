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
    @JvmStatic
    @Throws(IOException::class)
    fun apply(plan: LaunchPlan) {
        for (planned in plan.effects) apply(planned.effect)
    }

    @Throws(IOException::class)
    fun apply(effect: PlanEffect) {
        when (effect) {
            is PlanEffect.CreateDirectory -> Files.createDirectories(File(effect.path).toPath())
            is PlanEffect.WriteFile -> Files.write(File(effect.path).toPath(), effect.text.toByteArray(StandardCharsets.UTF_8))
            is PlanEffect.CopyFile ->
                Files.copy(File(effect.source).toPath(), File(effect.target).toPath(), StandardCopyOption.REPLACE_EXISTING)
            is PlanEffect.CreateSymlink -> Files.createSymbolicLink(File(effect.link).toPath(), Paths.get(effect.target))
            is PlanEffect.DeleteTree -> deleteTree(File(effect.path))
            is PlanEffect.BestEffort ->
                try {
                    apply(effect.effect)
                } catch (ignored: Exception) {
                    // tolerated by the plan: the old code logged (or not) and went on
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

    /** Like the old `FileUtils.delete`: a link is removed, never followed; folders are emptied first. Missing paths are fine. */
    private fun deleteTree(file: File) {
        val path = file.toPath()
        if (Files.isDirectory(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            file.listFiles()?.forEach { deleteTree(it) }
        }
        Files.deleteIfExists(path)
    }
}
