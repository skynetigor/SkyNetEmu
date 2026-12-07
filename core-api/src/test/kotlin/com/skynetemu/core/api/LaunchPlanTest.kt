package com.skynetemu.core.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchPlanTest {
    private val ctx = object : LaunchContext {
        override val settings: SettingsView = SettingsResolver(emptyList())
    }

    private fun c(plugin: String, phase: LaunchPhase, order: Int, step: (LaunchPlanBuilder) -> Unit) =
        Contribution(
            PluginId(plugin),
            Extension.LaunchContribution(phase, order, LaunchStep { _, plan -> step(plan) }, critical = false),
        )

    @Test
    fun phasesRunInDeclaredOrderThenOrderThenPluginId() {
        val log = ArrayList<String>()
        fun mark(name: String, plugin: String, phase: LaunchPhase, order: Int) = c(plugin, phase, order) { log += name }
        val all = listOf(
            mark("cleanup", "a", LaunchPhase.CLEANUP, 0),
            mark("env-b-1", "b", LaunchPhase.ENVIRONMENT, 1),
            mark("env-a-1", "a", LaunchPhase.ENVIRONMENT, 1),
            mark("env-z-0", "z", LaunchPhase.ENVIRONMENT, 0),
            mark("resolve", "m", LaunchPhase.RESOLVE, 9),
            mark("command", "m", LaunchPhase.COMMAND, 0),
        )
        LaunchPlanBuilder().runContributions(ctx, all)
        assertEquals(listOf("resolve", "env-z-0", "env-a-1", "env-b-1", "command", "cleanup"), log)
    }

    @Test
    fun orderingDoesNotDependOnInputOrder() {
        val items = listOf(
            c("c", LaunchPhase.ENVIRONMENT, 0) { it.setEnv("K1", "c") },
            c("a", LaunchPhase.ENVIRONMENT, 0) { it.setEnv("K2", "a") },
            c("b", LaunchPhase.PRELOAD_AND_LAYERS, 0) { it.addPreload("libb.so") },
            c("a", LaunchPhase.COMMAND, 0) { it.addArgument("--x") },
        )
        val expected = LaunchPlanBuilder().runContributions(ctx, items).build()
        repeat(10) { seed ->
            val shuffled = items.shuffled(java.util.Random(seed.toLong()))
            val plan = LaunchPlanBuilder().runContributions(ctx, shuffled).build()
            assertEquals(expected, plan)
            assertEquals(expected.environment.keys.toList(), plan.environment.keys.toList())
        }
    }

    @Test
    fun provenanceNamesTheWriterOfEveryEntry() {
        val plan = LaunchPlanBuilder().runContributions(
            ctx,
            listOf(
                c("alpha", LaunchPhase.ENVIRONMENT, 2) { it.setEnv("VAR", "1") },
                c("beta", LaunchPhase.PRELOAD_AND_LAYERS, 0) { it.addPreload("libbeta.so") },
                c("gamma", LaunchPhase.COMMAND, 0) { it.addArgument("--fast"); it.addArgument("--quiet") },
            ),
        ).build()
        assertEquals(mapOf("VAR" to "1"), plan.environment)
        assertEquals(Writer(PluginId("alpha"), LaunchPhase.ENVIRONMENT, 2), plan.provenance.environment["VAR"])
        assertEquals(listOf("libbeta.so"), plan.preload)
        assertEquals(PluginId("beta"), plan.provenance.preload["libbeta.so"]!!.plugin)
        assertEquals(listOf("--fast", "--quiet"), plan.arguments)
        assertEquals(listOf(PluginId("gamma"), PluginId("gamma")), plan.provenance.arguments.map { it.plugin })
        assertTrue(plan.conflicts.isEmpty())
        plan.requireNoConflicts()
    }

    @Test
    fun twoWritersOfTheSameVariableAreReported() {
        val plan = LaunchPlanBuilder().runContributions(
            ctx,
            listOf(
                c("b", LaunchPhase.ENVIRONMENT, 0) { it.setEnv("SHARED", "from-b") },
                c("a", LaunchPhase.ENVIRONMENT, 0) { it.setEnv("SHARED", "from-a") },
                c("a", LaunchPhase.ENVIRONMENT, 1) { it.setEnv("OWN", "x") },
            ),
        ).build()
        assertEquals(1, plan.conflicts.size)
        val conflict = plan.conflicts.single()
        assertEquals(PlanSlot.ENVIRONMENT, conflict.slot)
        assertEquals("SHARED", conflict.name)
        assertEquals(listOf("a", "b"), conflict.writes.map { it.writer.plugin.value })
        assertEquals(listOf("from-a", "from-b"), conflict.writes.map { it.value })
        // the plan still holds the last writer's value, but the conflict is visible, never silent
        assertEquals("from-b", plan.environment["SHARED"])
        assertEquals(PluginId("b"), plan.provenance.environment["SHARED"]!!.plugin)
        val error = assertThrows(IllegalStateException::class.java) { plan.requireNoConflicts() }
        assertTrue(error.message!!.contains("SHARED"))
        assertTrue(error.message!!.contains("a, b"))
    }

    @Test
    fun twoWritersOfTheSamePreloadEntryAreReported() {
        val plan = LaunchPlanBuilder().runContributions(
            ctx,
            listOf(
                c("a", LaunchPhase.PRELOAD_AND_LAYERS, 0) { it.addPreload("libx.so") },
                c("b", LaunchPhase.PRELOAD_AND_LAYERS, 0) { it.addPreload("libx.so"); it.addPreload("liby.so") },
            ),
        ).build()
        assertEquals(listOf("libx.so", "liby.so"), plan.preload)
        assertEquals(listOf(PlanSlot.PRELOAD), plan.conflicts.map { it.slot })
        assertEquals("libx.so", plan.conflicts.single().name)
        assertEquals(PluginId("a"), plan.provenance.preload["libx.so"]!!.plugin)
    }

    @Test
    fun aPluginOverwritingItsOwnVariableIsNotAConflict() {
        val plan = LaunchPlanBuilder().runContributions(
            ctx,
            listOf(
                c("a", LaunchPhase.ENVIRONMENT, 0) { it.setEnv("V", "first") },
                c("a", LaunchPhase.COMMAND, 0) { it.setEnv("V", "second") },
            ),
        ).build()
        assertTrue(plan.conflicts.isEmpty())
        assertEquals("second", plan.environment["V"])
        assertEquals(LaunchPhase.COMMAND, plan.provenance.environment["V"]!!.phase)
    }

    @Test
    fun writingWithoutAnActiveWriterFails() {
        val builder = LaunchPlanBuilder()
        assertThrows(IllegalStateException::class.java) { builder.setEnv("A", "b") }
        assertThrows(IllegalStateException::class.java) { builder.addPreload("x") }
        assertThrows(IllegalStateException::class.java) { builder.addArgument("x") }
    }

    @Test
    fun invalidNamesAreRejected() {
        val w = Writer(PluginId("a"), LaunchPhase.ENVIRONMENT, 0)
        LaunchPlanBuilder().asWriter(w) {
            assertThrows(IllegalArgumentException::class.java) { setEnv("", "v") }
            assertThrows(IllegalArgumentException::class.java) { setEnv("A=B", "v") }
            assertThrows(IllegalArgumentException::class.java) { addPreload("") }
        }
    }

    @Test
    fun writerIsClearedAfterAFailingStep() {
        val builder = LaunchPlanBuilder()
        val boom = c("a", LaunchPhase.ENVIRONMENT, 0) { error("step failed") }
        assertThrows(IllegalStateException::class.java) { builder.runContributions(ctx, listOf(boom)) }
        // the next contribution can run: the failed one did not leave itself active
        builder.runContributions(ctx, listOf(c("b", LaunchPhase.ENVIRONMENT, 0) { it.setEnv("OK", "1") }))
        assertEquals("1", builder.build().environment["OK"])
    }

    @Test
    fun planIsAnImmutableSnapshot() {
        val builder = LaunchPlanBuilder()
        val w = Writer(PluginId("a"), LaunchPhase.ENVIRONMENT, 0)
        builder.asWriter(w) { setEnv("A", "1") }
        val first = builder.build()
        builder.asWriter(w) { setEnv("B", "2") }
        assertEquals(mapOf("A" to "1"), first.environment)
    }
}
