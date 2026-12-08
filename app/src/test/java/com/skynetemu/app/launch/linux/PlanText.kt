package com.skynetemu.app.launch.linux

import com.skynetemu.core.api.LaunchPlan
import com.skynetemu.core.api.PlanConflict
import com.skynetemu.core.api.PlanEffect
import com.skynetemu.core.api.Writer

/** A readable, stable text form of a [LaunchPlan] with its provenance, for golden files. */
object PlanText {
    private fun w(writer: Writer?): String = if (writer == null) "-" else "${writer.plugin}@${writer.phase}:${writer.order}"

    private fun conflict(c: PlanConflict): String =
        "${c.slot} ${c.name}: " + c.writes.joinToString(" -> ") { "${it.writer.plugin}${if (it.override) "(override)" else ""}=${it.value}" }

    private fun effect(x: PlanEffect): String = when (x) {
        is PlanEffect.CreateDirectory -> "mkdir " + x.path
        is PlanEffect.WriteFile -> "write " + x.path + " (" + x.text.length + " chars)\n      " + x.text.replace("\n", "\n      ").trimEnd()
        is PlanEffect.CopyFile -> "copy " + x.source + " -> " + x.target
        is PlanEffect.EnsureSymlink -> "link " + x.link + " -> " + x.target
        is PlanEffect.CreateSymlink -> "symlink-new " + x.link + " -> " + x.target
        is PlanEffect.DeleteTree -> "delete-tree " + x.path
        is PlanEffect.ClearDirectory -> "clear-directory " + x.path
        is PlanEffect.CreateFileIfMissing -> "touch " + x.path
        is PlanEffect.BestEffort -> "best-effort " + effect(x.effect)
    }

    fun render(plan: LaunchPlan): String {
        val o = StringBuilder()
        o.append("mode: ").append(plan.mode).append("   [").append(w(plan.provenance.mode)).append("]\n")
        o.append("workingDirectory: ").append(plan.workingDirectory).append("   [").append(w(plan.provenance.workingDirectory)).append("]\n")
        o.append("arguments (").append(plan.arguments.size).append("):\n")
        plan.arguments.forEachIndexed { i, a -> o.append("  ").append(i).append(' ').append(a).append("   [").append(w(plan.provenance.arguments[i])).append("]\n") }
        o.append("environment (").append(plan.environment.size).append("):\n")
        for ((k, v) in plan.environment) o.append("  ").append(k).append('=').append(v).append("   [").append(w(plan.provenance.environment[k])).append("]\n")
        o.append("childEnvironment (").append(plan.childEnvironment.size).append("):\n")
        for ((k, v) in plan.childEnvironment) o.append("  ").append(k).append('=').append(v).append("   [").append(w(plan.provenance.childEnvironment[k])).append("]\n")
        o.append("preload (").append(plan.preload.size).append("):\n")
        for (p in plan.preload) o.append("  ").append(p).append("   [").append(w(plan.provenance.preload[p])).append("]\n")
        o.append("childPreload (").append(plan.childPreload.size).append("):\n")
        for (p in plan.childPreload) o.append("  ").append(p).append("   [").append(w(plan.provenance.childPreload[p])).append("]\n")
        o.append("effects (").append(plan.effects.size).append("):\n")
        for (e in plan.effects) {
            o.append("  [").append(w(e.writer)).append("] ")
            o.append(effect(e.effect))
            o.append('\n')
        }
        o.append("hooks (").append(plan.hooks.size).append("):\n")
        for (h in plan.hooks) o.append("  [").append(w(h.writer)).append("] ").append(h.name).append(": ").append(h.detail).append('\n')
        o.append("unsets (").append(plan.unsets.size).append("):\n")
        for (u in plan.unsets) o.append("  ").append(u.slot).append(' ').append(u.name).append("   [").append(w(u.writer)).append("]\n")
        o.append("overrides (").append(plan.overrides.size).append("):\n")
        for (c in plan.overrides) o.append("  ").append(conflict(c)).append('\n')
        o.append("conflicts (").append(plan.conflicts.size).append("):\n")
        for (c in plan.conflicts) o.append("  ").append(conflict(c)).append('\n')
        return o.toString()
    }
}
