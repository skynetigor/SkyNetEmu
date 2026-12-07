package com.skynetemu.core.api

/** Ordered phases of a launch (6c). The pipeline runs them in declaration order. */
enum class LaunchPhase { RESOLVE, PREPARE_FILES, ENVIRONMENT, PRELOAD_AND_LAYERS, COMMAND, SESSION_START, SESSION_END, CLEANUP }

/** Read-only view of what a step may look at. Widened by the launch pipeline phase (container, shortcut, device facts). */
interface LaunchContext {
    val settings: SettingsView
}

/** One small, testable unit of launch work. It writes only through the builder, so every write has an owner. */
fun interface LaunchStep {
    fun apply(context: LaunchContext, plan: LaunchPlanBuilder)
}

/** Who wrote a value: the plugin and the phase and order of the contribution. */
data class Writer(val plugin: PluginId, val phase: LaunchPhase, val order: Int)

/** A launch contribution together with the plugin that declared it. */
data class Contribution(val plugin: PluginId, val extension: Extension.LaunchContribution) {
    val writer: Writer get() = Writer(plugin, extension.phase, extension.order)

    companion object {
        /** The deterministic run order: phase, then order, then plugin id. Equal keys keep their input order. */
        val ORDER: Comparator<Contribution> =
            compareBy<Contribution>({ it.extension.phase.ordinal }, { it.extension.order }, { it.plugin })
    }
}

enum class PlanSlot { ENVIRONMENT, PRELOAD }

/** One value written by one writer. */
data class PlanWrite(val writer: Writer, val value: String)

/** Two or more different plugins wrote the same [slot] entry ([name]: the variable name, or the preload entry). */
data class PlanConflict(val slot: PlanSlot, val name: String, val writes: List<PlanWrite>)

/** Which writer is responsible for each entry of the plan. */
data class PlanProvenance(
    /** The writer whose value is in the plan, per variable (the last one in run order when there was a conflict). */
    val environment: Map<String, Writer>,
    /** The first writer of each preload entry. */
    val preload: Map<String, Writer>,
    /** The writer of each argument, in the order of [LaunchPlan.arguments]. */
    val arguments: List<Writer>,
)

/** The result of planning a launch: data only, so it can be compared in golden tests. */
data class LaunchPlan(
    val environment: Map<String, String>,
    val preload: List<String>,
    val arguments: List<String>,
    val provenance: PlanProvenance,
    val conflicts: List<PlanConflict>,
) {
    /** Throws when two plugins wrote the same entry, instead of letting the last one win silently. */
    fun requireNoConflicts() {
        check(conflicts.isEmpty()) {
            "launch plan conflicts: " + conflicts.joinToString("; ") { c ->
                "${c.slot} ${c.name} written by ${c.writes.joinToString { it.writer.plugin.value }}"
            }
        }
    }
}

/**
 * Collects a launch plan and records who wrote what. Writes are only possible while a [Writer] is active, which
 * [runContributions] sets for each contribution in the deterministic order, or [asWriter] for direct use in tests.
 *
 * Rules: a plugin writing the same variable twice replaces its own value (no conflict); a second plugin writing the same
 * variable, or adding a preload entry another plugin already added, is a [PlanConflict]. Arguments are an ordered
 * list and never conflict. Not thread safe. Exceptions from a step propagate: failure isolation belongs to the pipeline.
 */
class LaunchPlanBuilder {
    private val environment = LinkedHashMap<String, MutableList<PlanWrite>>()
    private val preload = LinkedHashMap<String, MutableList<PlanWrite>>()
    private val arguments = ArrayList<Pair<Writer, String>>()
    private var current: Writer? = null

    fun setEnv(name: String, value: String) {
        require(name.isNotEmpty() && '=' !in name && '\u0000' !in name) { "invalid variable name '$name'" }
        record(environment, name, value)
    }

    fun addPreload(entry: String) {
        require(entry.isNotEmpty()) { "empty preload entry" }
        record(preload, entry, entry)
    }

    fun addArgument(argument: String) {
        arguments += writer() to argument
    }

    /** Runs [block] with [writer] as the owner of every write inside it. */
    fun <R> asWriter(writer: Writer, block: LaunchPlanBuilder.() -> R): R {
        check(current == null) { "a writer is already active" }
        current = writer
        try {
            return block()
        } finally {
            current = null
        }
    }

    /** Runs the steps in [Contribution.ORDER], each as its own writer. */
    fun runContributions(context: LaunchContext, contributions: Collection<Contribution>): LaunchPlanBuilder {
        for (c in contributions.sortedWith(Contribution.ORDER)) {
            asWriter(c.writer) { c.extension.step.apply(context, this) }
        }
        return this
    }

    fun build(): LaunchPlan {
        val conflicts = ArrayList<PlanConflict>()
        val env = LinkedHashMap<String, String>()
        val envWriters = LinkedHashMap<String, Writer>()
        for ((name, writes) in environment) {
            val last = writes.last()
            env[name] = last.value
            envWriters[name] = last.writer
            if (writes.size > 1) conflicts += PlanConflict(PlanSlot.ENVIRONMENT, name, writes.toList())
        }
        val preloadWriters = LinkedHashMap<String, Writer>()
        for ((entry, writes) in preload) {
            preloadWriters[entry] = writes.first().writer
            if (writes.size > 1) conflicts += PlanConflict(PlanSlot.PRELOAD, entry, writes.toList())
        }
        return LaunchPlan(
            environment = env,
            preload = preload.keys.toList(),
            arguments = arguments.map { it.second },
            provenance = PlanProvenance(envWriters, preloadWriters, arguments.map { it.first }),
            conflicts = conflicts,
        )
    }

    private fun writer(): Writer = checkNotNull(current) { "no active writer: write through runContributions or asWriter" }

    private fun record(slot: MutableMap<String, MutableList<PlanWrite>>, name: String, value: String) {
        val who = writer()
        val writes = slot.getOrPut(name) { ArrayList() }
        val mine = writes.indexOfFirst { it.writer.plugin == who.plugin }
        if (mine >= 0) writes.removeAt(mine)
        writes += PlanWrite(who, value)
    }
}
