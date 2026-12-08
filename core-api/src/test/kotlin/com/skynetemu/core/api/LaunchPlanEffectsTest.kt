package com.skynetemu.core.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The parts of the plan added for the first vertical slice: child environment, overrides, unset, effects as data, mode, directory. */
class LaunchPlanEffectsTest {
    private val ctx = object : LaunchContext {
        override val settings: SettingsView = SettingsResolver(emptyList())
    }

    private fun c(plugin: String, phase: LaunchPhase, order: Int, step: (LaunchPlanBuilder) -> Unit) =
        Contribution(
            PluginId(plugin),
            Extension.LaunchContribution(phase, order, LaunchStep { _, plan -> step(plan) }, critical = false),
        )

    @Test
    fun childEnvironmentIsASeparateEnvironment() {
        val plan = LaunchPlanBuilder().runContributions(
            ctx,
            listOf(
                c("a", LaunchPhase.ENVIRONMENT, 0) { it.setEnv("HOME", "/host"); it.setChildEnv("HOME", "/guest") },
                c("b", LaunchPhase.ENVIRONMENT, 1) { it.addChildPreload("libg.so"); it.addPreload("libh.so") },
            ),
        ).build()
        assertEquals(mapOf("HOME" to "/host"), plan.environment)
        assertEquals(mapOf("HOME" to "/guest"), plan.childEnvironment)
        assertEquals(listOf("libg.so"), plan.childPreload)
        assertEquals(listOf("libh.so"), plan.preload)
        assertEquals(PluginId("a"), plan.provenance.childEnvironment["HOME"]!!.plugin)
        assertEquals(PluginId("b"), plan.provenance.childPreload["libg.so"]!!.plugin)
        assertTrue(plan.conflicts.isEmpty())
    }

    @Test
    fun anOverrideIsListedAndNotAConflict() {
        val plan = LaunchPlanBuilder().runContributions(
            ctx,
            listOf(
                c("base", LaunchPhase.ENVIRONMENT, 0) { it.setEnv("LD_LIBRARY_PATH", "/lib") },
                c("fex", LaunchPhase.ENVIRONMENT, 1) { it.overrideEnv("LD_LIBRARY_PATH", "/tls:" + it.env("LD_LIBRARY_PATH")) },
            ),
        ).build()
        assertEquals("/tls:/lib", plan.environment["LD_LIBRARY_PATH"])
        assertTrue(plan.conflicts.isEmpty())
        assertEquals(listOf("LD_LIBRARY_PATH"), plan.overrides.map { it.name })
        assertEquals(listOf("base", "fex"), plan.overrides.single().writes.map { it.writer.plugin.value })
        assertEquals(PluginId("fex"), plan.provenance.environment["LD_LIBRARY_PATH"]!!.plugin)
        plan.requireNoConflicts()
    }

    @Test
    fun aPlainSecondWriteStaysAConflictEvenAfterAnOverride() {
        val plan = LaunchPlanBuilder().runContributions(
            ctx,
            listOf(
                c("a", LaunchPhase.ENVIRONMENT, 0) { it.setEnv("V", "1") },
                c("b", LaunchPhase.ENVIRONMENT, 1) { it.overrideEnv("V", "2") },
                c("c", LaunchPhase.ENVIRONMENT, 2) { it.setEnv("V", "3") },
            ),
        ).build()
        assertEquals(listOf("V"), plan.conflicts.map { it.name })
        assertTrue(plan.overrides.isEmpty())
    }

    @Test
    fun unsetRemovesTheEntryAndAWriteAfterItIsANewLastEntry() {
        val plan = LaunchPlanBuilder().runContributions(
            ctx,
            listOf(
                c("base", LaunchPhase.ENVIRONMENT, 0) { it.setEnv("A", "1"); it.setEnv("LD_PRELOAD", "x"); it.setEnv("B", "2") },
                c("pre", LaunchPhase.ENVIRONMENT, 1) { it.unsetEnv("LD_PRELOAD"); it.unsetEnv("ABSENT"); it.setEnv("LD_PRELOAD", "y") },
            ),
        ).build()
        assertEquals(listOf("A", "B", "LD_PRELOAD"), plan.environment.keys.toList())
        assertEquals("y", plan.environment["LD_PRELOAD"])
        assertTrue(plan.conflicts.isEmpty() && plan.overrides.isEmpty())
        assertEquals(listOf(PlanUnset(PlanSlot.ENVIRONMENT, "LD_PRELOAD", Writer(PluginId("pre"), LaunchPhase.ENVIRONMENT, 1))), plan.unsets)
    }

    @Test
    fun theEnvironmentViewWritesThroughTheActiveWriter() {
        val plan = LaunchPlanBuilder().runContributions(
            ctx,
            listOf(
                c("base", LaunchPhase.ENVIRONMENT, 0) { it.setEnv("VK_LAYER_PATH", "/a:/r/x"); it.setEnv("KEEP", "1") },
                c("layers", LaunchPhase.PRELOAD_AND_LAYERS, 0) {
                    val view = it.environmentView()
                    assertEquals("1", view["KEEP"])
                    assertNull(view["NEW"])
                    view["NEW"] = "n"
                    view["VK_LAYER_PATH"] = "/a"
                    view.remove("KEEP")
                    assertTrue(view.containsKey("NEW") && !view.containsKey("KEEP"))
                    assertEquals(setOf("VK_LAYER_PATH", "NEW"), view.keys)
                },
            ),
        ).build()
        assertEquals(mapOf("VK_LAYER_PATH" to "/a", "NEW" to "n"), plan.environment)
        assertEquals(listOf("VK_LAYER_PATH"), plan.overrides.map { it.name })
        assertEquals(listOf("KEEP"), plan.unsets.map { it.name })
        assertEquals(PluginId("layers"), plan.provenance.environment["NEW"]!!.plugin)
    }

    @Test
    fun effectsModeDirectoryAndHooksAreDataWithTheirWriter() {
        val plan = LaunchPlanBuilder().runContributions(
            ctx,
            listOf(
                c("files", LaunchPhase.PREPARE_FILES, 0) {
                    it.addEffect(PlanEffect.CreateDirectory("/d"))
                    it.addEffect(PlanEffect.WriteFile("/d/f", "text"))
                },
                c("cmd", LaunchPhase.COMMAND, 0) {
                    it.setMode("m"); it.setWorkingDirectory("/w"); it.addHook("server", "started by the launcher")
                },
            ),
        ).build()
        assertEquals(listOf(PlanEffect.CreateDirectory("/d"), PlanEffect.WriteFile("/d/f", "text")), plan.effects.map { it.effect })
        assertEquals(PluginId("files"), plan.effects.first().writer.plugin)
        assertEquals("m", plan.mode)
        assertEquals("/w", plan.workingDirectory)
        assertEquals(PluginId("cmd"), plan.provenance.workingDirectory!!.plugin)
        assertEquals(listOf("server"), plan.hooks.map { it.name })
    }

    @Test
    fun theLinkDeleteAndBestEffortEffectsAreDataAndTheArgumentsCanBeRead() {
        val plan = LaunchPlanBuilder().runContributions(
            ctx,
            listOf(
                c("a", LaunchPhase.PREPARE_FILES, 0) {
                    it.addEffect(PlanEffect.BestEffort(PlanEffect.CreateSymlink("/l", "t")))
                    it.addEffect(PlanEffect.DeleteTree("/d"))
                },
                c("b", LaunchPhase.COMMAND, 0) {
                    it.addArgument("x")
                    it.addArgument("y")
                    assertEquals(listOf("x", "y"), it.argumentsSnapshot())
                },
            ),
        ).build()
        assertEquals(
            listOf<PlanEffect>(PlanEffect.BestEffort(PlanEffect.CreateSymlink("/l", "t")), PlanEffect.DeleteTree("/d")),
            plan.effects.map { it.effect },
        )
        assertEquals(listOf("x", "y"), plan.arguments)
    }
}
