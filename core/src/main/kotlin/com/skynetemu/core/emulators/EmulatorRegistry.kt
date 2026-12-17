package com.skynetemu.core.emulators

import com.skynetemu.core.api.PlatformId
import com.skynetemu.core.api.PluginId
import com.skynetemu.core.api.emulators.EmulatorDeclaration
import com.skynetemu.core.api.emulators.EmulatorPlugin
import com.skynetemu.core.api.routing.EmulatorId

/**
 * The emulators each path declares, from explicit declarations. It never names an emulator or a path. Construction fails on a
 * duplicate plugin id, a duplicate emulator id on one path, a missing dependency, or two conflicting emulators on one path.
 */
class EmulatorRegistry(declarations: Map<PlatformId, List<EmulatorDeclaration>>) {
    private val byPath: Map<PlatformId, List<EmulatorDeclaration>> = declarations.mapValues { it.value.toList() }

    init {
        for ((path, list) in byPath) {
            val pluginIds = HashSet<PluginId>()
            val emulatorIds = HashSet<EmulatorId>()
            for (d in list) {
                check(pluginIds.add(d.emulator.id)) { "emulator ${d.emulator.id} is declared twice on $path" }
                check(emulatorIds.add(d.emulator.emulatorId)) { "emulator id ${d.emulator.emulatorId} is declared twice on $path" }
                check(d.emulator.guestIsas.isNotEmpty()) { "emulator ${d.emulator.id} on $path runs no instruction set" }
            }
            for (d in list) {
                val e = d.emulator
                for (dep in e.dependsOn) check(dep in pluginIds) { "emulator ${e.id} on $path depends on undeclared $dep" }
                for (other in e.conflictsWith) check(other !in pluginIds) { "emulator ${e.id} on $path conflicts with declared $other" }
            }
        }
    }

    fun declarations(path: PlatformId): List<EmulatorDeclaration> = byPath[path].orEmpty()

    /** The emulators [path] offers (declared with an integration), in declaration order. */
    fun emulators(path: PlatformId): List<EmulatorPlugin> = declarations(path).filter { it.supported }.map { it.emulator }

    /** The declaration for [id] on [path], supported or not; null when the path does not list it. */
    fun find(path: PlatformId, id: EmulatorId): EmulatorDeclaration? = declarations(path).firstOrNull { it.emulator.emulatorId == id }

    /** The emulator [path] offers for the id a container or shortcut stores, or null. */
    fun emulator(path: PlatformId, id: EmulatorId): EmulatorPlugin? = find(path, id)?.takeIf { it.supported }?.emulator
}
