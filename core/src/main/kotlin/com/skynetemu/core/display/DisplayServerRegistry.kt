package com.skynetemu.core.display

import com.skynetemu.core.api.PlatformId
import com.skynetemu.core.api.display.DisplayServerDeclaration
import com.skynetemu.core.api.display.DisplayServerPlugin
import com.skynetemu.core.api.routing.DisplayServerId

/**
 * The display servers each path declares, from explicit declarations. It never names a server or a path. Construction fails on a
 * server declared twice on one path.
 */
class DisplayServerRegistry(declarations: Map<PlatformId, List<DisplayServerDeclaration>>) {
    private val byPath: Map<PlatformId, List<DisplayServerDeclaration>> = declarations.mapValues { it.value.toList() }

    init {
        for ((path, list) in byPath) {
            val ids = HashSet<String>()
            for (d in list) check(ids.add(d.server.id.value)) { "display server ${d.server.id} is declared twice on $path" }
        }
    }

    fun declarations(path: PlatformId): List<DisplayServerDeclaration> = byPath[path].orEmpty()

    /** The servers [path] offers (declared with an integration), in declaration order. */
    fun servers(path: PlatformId): List<DisplayServerPlugin> = declarations(path).filter { it.supported }.map { it.server }

    /** The declaration for [id] on [path], supported or not; null when the path does not list it. */
    fun find(path: PlatformId, id: DisplayServerId): DisplayServerDeclaration? =
        declarations(path).firstOrNull { it.server.id.value == id.value }

    /** The server [id] on [path]; fails with the declared reason when the path does not offer it. */
    fun require(path: PlatformId, id: DisplayServerId): DisplayServerPlugin {
        val d = find(path, id)
        check(d != null && d.supported) {
            "display server $id is not available on $path" + (d?.unsupportedReason?.takeIf { it.isNotEmpty() }?.let { ": $it" } ?: "")
        }
        return d.server
    }
}
