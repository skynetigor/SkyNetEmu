package com.skynetemu.core.features

import com.skynetemu.core.api.PlatformId
import com.skynetemu.core.api.PluginId
import com.skynetemu.core.api.Requirement
import com.skynetemu.core.api.features.FeatureDeclaration
import com.skynetemu.core.api.features.UpscalerAvailability
import com.skynetemu.core.api.features.UpscalerPlugin

/**
 * The features each path declares, from explicit declarations. It never names a feature or a path. Construction fails on a
 * duplicate id, a missing dependency, two conflicting features on one path, or a fallback that is not declared on the same path.
 */
class FeatureRegistry(declarations: Map<PlatformId, List<FeatureDeclaration>>) {
    private val byPath: Map<PlatformId, List<FeatureDeclaration>> = declarations.mapValues { it.value.toList() }

    init {
        for ((path, list) in byPath) {
            val ids = HashSet<PluginId>()
            for (d in list) check(ids.add(d.feature.id)) { "feature ${d.feature.id} is declared twice on $path" }
            for (d in list) {
                val f = d.feature
                for (dep in f.dependsOn) check(dep in ids) { "feature ${f.id} on $path depends on undeclared $dep" }
                for (other in f.conflictsWith) check(other !in ids) { "feature ${f.id} on $path conflicts with declared $other" }
                if (f is UpscalerPlugin) f.fallback?.let { check(it in ids) { "fallback $it of ${f.id} is not declared on $path" } }
            }
        }
    }

    fun declarations(path: PlatformId): List<FeatureDeclaration> = byPath[path].orEmpty()

    /** The declaration for [id] on [path], supported or not; null when the path does not list it. */
    fun find(path: PlatformId, id: PluginId): FeatureDeclaration? = declarations(path).firstOrNull { it.feature.id == id }

    /** The upscalers [path] offers (declared with an integration), in declaration order. */
    fun upscalers(path: PlatformId): List<UpscalerPlugin> =
        declarations(path).filter { it.supported }.mapNotNull { it.feature as? UpscalerPlugin }

    /** The upscaler [path] offers for an integer persisted by earlier builds, or null. */
    fun upscalerByLegacyMode(path: PlatformId, mode: Int): UpscalerPlugin? =
        upscalers(path).firstOrNull { it.legacyFilterMode == mode }

    /** Whether [plugin] is usable on [path] when the game provides [provided]; the reason when it is not. */
    fun availability(path: PlatformId, plugin: UpscalerPlugin, provided: Set<Requirement>): UpscalerAvailability {
        val declaration = find(path, plugin.id)
        if (declaration == null || !declaration.supported)
            return UpscalerAvailability(plugin, false, declaration?.unsupportedReason.orEmpty())
        val missing = plugin.requires - provided
        return if (missing.isEmpty()) UpscalerAvailability(plugin, true, "")
        else UpscalerAvailability(plugin, false, plugin.unavailableText.ifEmpty { "needs " + missing.joinToString(", ") { it.name } })
    }

    /** The upscaler used instead of [plugin] on [path], from its declared fallback; null when it has none or the path lacks it. */
    fun fallbackFor(path: PlatformId, plugin: UpscalerPlugin): UpscalerPlugin? =
        plugin.fallback?.let { id -> upscalers(path).firstOrNull { it.id == id } }
}
