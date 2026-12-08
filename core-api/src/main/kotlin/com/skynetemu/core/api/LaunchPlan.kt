package com.skynetemu.core.api

import java.util.EnumMap

/** Ordered phases of a launch (6c). The pipeline runs them in declaration order. */
enum class LaunchPhase { RESOLVE, PREPARE_FILES, ENVIRONMENT, PRELOAD_AND_LAYERS, COMMAND, SESSION_START, SESSION_END, CLEANUP }

/** Read-only view of what a step may look at. Widened by the launch pipeline phase (container, shortcut, device facts). */
interface LaunchContext {
    val settings: SettingsView

    /** The game being launched, when the pipeline knows it (a game adapter reads it); null by default. */
    val game: com.skynetemu.core.api.games.GameRef? get() = null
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

/**
 * The lists of a plan that entries are written to. [ENVIRONMENT] and [PRELOAD] belong to the launched process itself;
 * [CHILD_ENVIRONMENT] and [CHILD_PRELOAD] to a program that process starts and configures (for example an emulator that
 * hands an environment to the program it runs), which is a separate environment with its own names.
 */
enum class PlanSlot { ENVIRONMENT, PRELOAD, CHILD_ENVIRONMENT, CHILD_PRELOAD }

/** One value written by one writer. [override]: the writer knowingly replaced what an earlier writer had set. */
data class PlanWrite(val writer: Writer, val value: String, val override: Boolean = false)

/** [writer] removed [name] from [slot] (the entry is then written again, if at all, as a new entry at the end). */
data class PlanUnset(val slot: PlanSlot, val name: String, val writer: Writer)

/** A change to the file system the plan asks for, as data. Nothing in :core-api performs it; an executor does, in list order. */
sealed interface PlanEffect {
    /** Creates [path] and its missing parents; nothing happens when it exists. */
    data class CreateDirectory(val path: String) : PlanEffect

    /** Writes [text] as UTF-8, replacing the file. */
    data class WriteFile(val path: String, val text: String) : PlanEffect

    /** Copies [source] over [target]. */
    data class CopyFile(val source: String, val target: String) : PlanEffect

    /** Makes [link] a symbolic link to [target], replacing a link or file that is there; nothing happens when it already points there. */
    data class EnsureSymlink(val link: String, val target: String) : PlanEffect

    /** Creates [link] pointing at [target] (the text is stored as given, so it may be relative); fails when anything is at [link]. */
    data class CreateSymlink(val link: String, val target: String) : PlanEffect

    /** Deletes [path] and, when it is a folder (not a link to one), everything below it; nothing happens when it is missing. */
    data class DeleteTree(val path: String) : PlanEffect

    /** Deletes everything inside the folder [path] (links are removed, never followed) and keeps the folder; nothing happens when it is no folder. Fails when something cannot be deleted. */
    data class ClearDirectory(val path: String) : PlanEffect

    /** Creates [path] as an empty file when nothing is there; an existing file is left as it is (it is NOT truncated). Fails when the file cannot be created. */
    data class CreateFileIfMissing(val path: String) : PlanEffect

    /**
     * Performs [effect], but a failure is not an error: the launch goes on without it. When [diagnostic] is set, the executor reports the
     * failure as a warning "[diagnostic]: [failure text]" to its reporter (the old code warned for some of these and stayed silent for others).
     */
    data class BestEffort(val effect: PlanEffect, val diagnostic: String? = null) : PlanEffect
}

/** An effect and the writer that asked for it. */
data class PlannedEffect(val writer: Writer, val effect: PlanEffect)

/** Work somebody else performs around the launch ([writer]'s phase says when), recorded so the plan is the one place that lists it. */
data class PlannedHook(val writer: Writer, val name: String, val detail: String)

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
    val childEnvironment: Map<String, Writer> = emptyMap(),
    val childPreload: Map<String, Writer> = emptyMap(),
    val workingDirectory: Writer? = null,
    val mode: Writer? = null,
)

/** The result of planning a launch: data only, so it can be compared in golden tests. */
data class LaunchPlan(
    val environment: Map<String, String>,
    val preload: List<String>,
    val arguments: List<String>,
    val provenance: PlanProvenance,
    val conflicts: List<PlanConflict>,
    /** The environment of a program the launched process starts (see [PlanSlot.CHILD_ENVIRONMENT]). */
    val childEnvironment: Map<String, String> = emptyMap(),
    val childPreload: List<String> = emptyList(),
    val workingDirectory: String? = null,
    /** A label for the kind of session the plan describes; the launcher reads it. */
    val mode: String? = null,
    val effects: List<PlannedEffect> = emptyList(),
    val hooks: List<PlannedHook> = emptyList(),
    /** Entries that a later writer replaced on purpose (not [conflicts]): every write, in run order. */
    val overrides: List<PlanConflict> = emptyList(),
    val unsets: List<PlanUnset> = emptyList(),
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
 * variable, or adding a preload entry another plugin already added, is a [PlanConflict], unless it used an `override`
 * method, which declares the replacement intended (listed in [LaunchPlan.overrides], not in [LaunchPlan.conflicts]).
 * `unset` removes an entry; writing it again then appends it as a new entry. Arguments are an ordered list and never
 * conflict. Entries keep the position of their first write, as in a linked map. Not thread safe. Exceptions from a step
 * propagate: failure isolation belongs to the pipeline.
 */
class LaunchPlanBuilder {
    private val slots = EnumMap<PlanSlot, LinkedHashMap<String, MutableList<PlanWrite>>>(PlanSlot::class.java)
        .also { m -> PlanSlot.values().forEach { m[it] = LinkedHashMap() } }
    private val arguments = ArrayList<Pair<Writer, String>>()
    private val effects = ArrayList<PlannedEffect>()
    private val hooks = ArrayList<PlannedHook>()
    private val unsets = ArrayList<PlanUnset>()
    private var workingDirectory: Pair<Writer, String>? = null
    private var mode: Pair<Writer, String>? = null
    private var current: Writer? = null

    fun setEnv(name: String, value: String) = putEnv(PlanSlot.ENVIRONMENT, name, value, false)
    fun overrideEnv(name: String, value: String) = putEnv(PlanSlot.ENVIRONMENT, name, value, true)
    fun unsetEnv(name: String) = unset(PlanSlot.ENVIRONMENT, name)
    fun setChildEnv(name: String, value: String) = putEnv(PlanSlot.CHILD_ENVIRONMENT, name, value, false)
    fun overrideChildEnv(name: String, value: String) = putEnv(PlanSlot.CHILD_ENVIRONMENT, name, value, true)
    fun unsetChildEnv(name: String) = unset(PlanSlot.CHILD_ENVIRONMENT, name)

    fun addPreload(entry: String) {
        require(entry.isNotEmpty()) { "empty preload entry" }
        record(PlanSlot.PRELOAD, entry, entry, false)
    }

    fun addChildPreload(entry: String) {
        require(entry.isNotEmpty()) { "empty preload entry" }
        record(PlanSlot.CHILD_PRELOAD, entry, entry, false)
    }

    fun addArgument(argument: String) {
        arguments += writer() to argument
    }

    /** Where the program runs; the last writer wins and is recorded. */
    fun setWorkingDirectory(path: String) {
        workingDirectory = writer() to path
    }

    fun setMode(label: String) {
        mode = writer() to label
    }

    fun addEffect(effect: PlanEffect) {
        effects += PlannedEffect(writer(), effect)
    }

    fun addHook(name: String, detail: String) {
        hooks += PlannedHook(writer(), name, detail)
    }

    /** The command words added so far, in order. */
    fun argumentsSnapshot(): List<String> = arguments.map { it.second }

    /** The value now in the process environment, or null. Reading needs no writer. */
    fun env(name: String): String? = slots.getValue(PlanSlot.ENVIRONMENT)[name]?.last()?.value
    fun childEnv(name: String): String? = slots.getValue(PlanSlot.CHILD_ENVIRONMENT)[name]?.last()?.value

    /** A copy of the process environment as built so far, in entry order. */
    fun environmentSnapshot(): Map<String, String> = snapshot(PlanSlot.ENVIRONMENT)
    fun childEnvironmentSnapshot(): Map<String, String> = snapshot(PlanSlot.CHILD_ENVIRONMENT)

    /**
     * The process environment as a map that writes through the active writer: `put` is an `override` when the entry exists and a
     * plain write otherwise, `remove` is an `unset`. For code that edits a map in place; its reads and writes are current.
     */
    fun environmentView(): MutableMap<String, String> = View(PlanSlot.ENVIRONMENT)

    /** Like [environmentView], for the environment of the program the launched process starts ([PlanSlot.CHILD_ENVIRONMENT]). */
    fun childEnvironmentView(): MutableMap<String, String> = View(PlanSlot.CHILD_ENVIRONMENT)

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
        val overrides = ArrayList<PlanConflict>()
        val values = EnumMap<PlanSlot, LinkedHashMap<String, String>>(PlanSlot::class.java)
        val writers = EnumMap<PlanSlot, LinkedHashMap<String, Writer>>(PlanSlot::class.java)
        for (slot in PlanSlot.values()) {
            val v = LinkedHashMap<String, String>()
            val w = LinkedHashMap<String, Writer>()
            val isEnv = slot == PlanSlot.ENVIRONMENT || slot == PlanSlot.CHILD_ENVIRONMENT
            for ((name, writes) in slots.getValue(slot)) {
                // an environment variable's owner is the last write; a preload entry's is the first one
                v[name] = writes.last().value
                w[name] = (if (isEnv) writes.last() else writes.first()).writer
                if (writes.size > 1) {
                    val c = PlanConflict(slot, name, writes.toList())
                    if (writes.drop(1).all { it.override }) overrides += c else conflicts += c
                }
            }
            values[slot] = v
            writers[slot] = w
        }
        return LaunchPlan(
            environment = values.getValue(PlanSlot.ENVIRONMENT),
            preload = values.getValue(PlanSlot.PRELOAD).keys.toList(),
            arguments = arguments.map { it.second },
            provenance = PlanProvenance(
                writers.getValue(PlanSlot.ENVIRONMENT),
                writers.getValue(PlanSlot.PRELOAD),
                arguments.map { it.first },
                writers.getValue(PlanSlot.CHILD_ENVIRONMENT),
                writers.getValue(PlanSlot.CHILD_PRELOAD),
                workingDirectory?.first,
                mode?.first,
            ),
            conflicts = conflicts,
            childEnvironment = values.getValue(PlanSlot.CHILD_ENVIRONMENT),
            childPreload = values.getValue(PlanSlot.CHILD_PRELOAD).keys.toList(),
            workingDirectory = workingDirectory?.second,
            mode = mode?.second,
            effects = effects.toList(),
            hooks = hooks.toList(),
            overrides = overrides,
            unsets = unsets.toList(),
        )
    }

    private fun writer(): Writer = checkNotNull(current) { "no active writer: write through runContributions or asWriter" }

    private fun putEnv(slot: PlanSlot, name: String, value: String, override: Boolean) {
        require(name.isNotEmpty() && '=' !in name && '\u0000' !in name) { "invalid variable name '$name'" }
        record(slot, name, value, override)
    }

    private fun snapshot(slot: PlanSlot): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for ((name, writes) in slots.getValue(slot)) out[name] = writes.last().value
        return out
    }

    private fun unset(slot: PlanSlot, name: String) {
        val who = writer()
        if (slots.getValue(slot).remove(name) != null) unsets += PlanUnset(slot, name, who)
    }

    private fun record(slot: PlanSlot, name: String, value: String, override: Boolean) {
        val who = writer()
        val writes = slots.getValue(slot).getOrPut(name) { ArrayList() }
        val mine = writes.indexOfFirst { it.writer.plugin == who.plugin }
        if (mine >= 0) writes.removeAt(mine)
        writes += PlanWrite(who, value, override)
    }

    private inner class View(private val slot: PlanSlot) : AbstractMutableMap<String, String>() {
        override val entries: MutableSet<MutableMap.MutableEntry<String, String>>
            get() = snapshot(slot).entries.mapTo(LinkedHashSet()) { java.util.AbstractMap.SimpleEntry(it.key, it.value) }

        override fun get(key: String): String? = slots.getValue(slot)[key]?.last()?.value
        override fun containsKey(key: String): Boolean = slots.getValue(slot).containsKey(key)

        override fun put(key: String, value: String): String? {
            val old = get(key)
            putEnv(slot, key, value, old != null)
            return old
        }

        override fun remove(key: String): String? {
            val old = get(key)
            if (old != null) unset(slot, key)
            return old
        }
    }
}
