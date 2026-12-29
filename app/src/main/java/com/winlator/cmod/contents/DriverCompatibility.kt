package com.winlator.cmod.contents

import java.util.Locale

/** The kind of GPU a renderer string names. [ADRENO] has Turnip and the other adrenotools drivers, [XCLIPSE] has RADV and [MALI] PanVK (see RendererDriverCatalog for
 * which ones Auto uses); every other named GPU runs on the phone's own driver. */
enum class GpuFamily(val tag: String) { ADRENO("adreno"), MALI("mali"), POWERVR("powervr"), XCLIPSE("xclipse"), OTHER("other"), UNKNOWN("unknown") }

/** A GPU as far as driver compatibility goes: its family, its model ("840", "g68" for a Mali) and for an Adreno the generation (8). */
data class GpuClass(val family: GpuFamily, val model: String = "") {
    /** The first digit of an Adreno model: 6 for 650, 7 for 750, 8 for 840; 0 when there is no model. */
    val generation: Int get() = model.firstOrNull()?.takeIf { it.isDigit() }?.digitToInt() ?: 0
}

/** How a driver stands against the GPU: tagged for it, nothing known (the name is no evidence against it), or ruled out. */
enum class DriverFit { FITS, UNTESTED, NO }

/**
 * What the registry says a driver is for: [gpus] are models ("840") or generations ("8xx") of the family, [family] the GPU family
 * (`adreno` when the entry does not say). An entry with no [gpus] is untagged.
 */
data class DriverTags(val gpus: List<String>, val family: String = "adreno") {
    val tagged: Boolean get() = gpus.isNotEmpty()
}

/**
 * Which drivers fit the GPU of this device. Pure: no Android, so every rule is a unit test. The data is the registry's tags; for a driver with none the
 * name is read (`hintGenerations`) as a fallback, and only where the name is explicit about the generation.
 */
object DriverCompatibility {
    private val ADRENO = Regex("\\badreno\\s*(?:\\(tm\\)\\s*)?([0-9]{3,4})(?:v[0-9]+)?\\b", RegexOption.IGNORE_CASE)
    private val XCLIPSE = Regex("\\bxclipse\\s*(?:\\(tm\\)\\s*)?([0-9]{3,4})\\b", RegexOption.IGNORE_CASE)
    private val MALI = Regex("\\b(?:mali|immortalis)-(g[0-9]{1,3})\\b", RegexOption.IGNORE_CASE)
    private val XCLIPSE_DRIVER = Regex("radv|radeon|xclipse", RegexOption.IGNORE_CASE)
    private val MALI_DRIVER = Regex("panvk|panfrost|mali", RegexOption.IGNORE_CASE)

    /** The GPU a Vulkan renderer string names ("Adreno (TM) 840", "Mali-G720-Immortalis MC12", "PowerVR ...", "Samsung Xclipse 940"). Empty or "unknown" is [GpuFamily.UNKNOWN]. */
    @JvmStatic
    fun gpuClass(renderer: String?): GpuClass {
        val name = renderer.orEmpty().trim().lowercase(Locale.ROOT)
        if (name.isEmpty() || name.contains("unknown")) return GpuClass(GpuFamily.UNKNOWN)
        return when {
            name.contains("adreno") -> GpuClass(GpuFamily.ADRENO, ADRENO.find(renderer.orEmpty())?.groupValues?.get(1).orEmpty())
            name.contains("mali") || name.contains("immortalis") -> GpuClass(GpuFamily.MALI, MALI.find(renderer.orEmpty())?.groupValues?.get(1).orEmpty().lowercase(Locale.ROOT))
            name.contains("powervr") -> GpuClass(GpuFamily.POWERVR)
            name.contains("xclipse") -> GpuClass(GpuFamily.XCLIPSE, XCLIPSE.find(renderer.orEmpty())?.groupValues?.get(1).orEmpty())
            else -> GpuClass(GpuFamily.OTHER)
        }
    }

    /** Whether a driver's name or library says it is one for [family]: a RADV build for Xclipse, a PanVK one for Mali. Adreno drivers are judged by [fit]. */
    @JvmStatic
    fun namesDriverFor(family: GpuFamily, name: String): Boolean = when (family) {
        GpuFamily.XCLIPSE -> XCLIPSE_DRIVER.containsMatchIn(name)
        GpuFamily.MALI -> MALI_DRIVER.containsMatchIn(name)
        else -> false
    }

    /** What the settings call the kind of driver a GPU without Turnip has in the catalog. */
    @JvmStatic
    fun driverType(family: GpuFamily): String = when (family) {
        GpuFamily.XCLIPSE -> "RADV"
        GpuFamily.MALI -> "PanVK"
        else -> "System"
    }

    /** Turnip supports Adreno 6xx and newer; an older Adreno (or one without a readable model) is not ruled out by generation here. */
    private const val FIRST_TURNIP_GENERATION = 6

    /**
     * The generations a driver's name says it is for, empty when it does not say. Only explicit names count: "Gen8", "A8xx" (Adreno 8xx builds) and the
     * generation suffix of a proprietary package ("v863.1_a7xx"). A Turnip build called "a6xx fix" fixes a6xx and is not limited to it, so it says nothing.
     */
    @JvmStatic
    fun hintGenerations(name: String): Set<Int> {
        val lower = name.lowercase(Locale.ROOT)
        if (Regex("gen[_ -]?8|a830|a8xx").containsMatchIn(lower)) return setOf(8)
        if (Regex("^v\\d{3}").containsMatchIn(lower)) {
            if (lower.contains("a6xx")) return setOf(6)
            if (lower.contains("a7xx")) return setOf(7)
        }
        return emptySet()
    }

    private fun tagMatches(tag: String, gpu: GpuClass): Boolean {
        val t = tag.trim().lowercase(Locale.ROOT)
        if (t.length == 3 && t[1] == 'x' && t[2] == 'x') return t[0].isDigit() && t[0].digitToInt() == gpu.generation
        return t == gpu.model.lowercase(Locale.ROOT)
    }

    /**
     * How [name] (with its registry [tags], when it has them) stands against [gpu]. A GPU that is not an Adreno fits only a driver tagged for its own
     * family (and model, when both are known); it also takes an untagged driver named as one for its family. An Adreno takes the tags first, then the name's generation, and an untagged driver the name says nothing about is [DriverFit.UNTESTED].
     */
    @JvmStatic
    fun fit(gpu: GpuClass, tags: DriverTags?, name: String): DriverFit {
        if (gpu.family == GpuFamily.UNKNOWN) return DriverFit.UNTESTED
        if (gpu.family != GpuFamily.ADRENO) {
            if (tags == null) return if (namesDriverFor(gpu.family, name)) DriverFit.UNTESTED else DriverFit.NO
            val model = !tags.tagged || gpu.model.isEmpty() || tags.gpus.any { tagMatches(it, gpu) }
            return if (tags.family.equals(gpu.family.tag, ignoreCase = true) && model) DriverFit.FITS else DriverFit.NO
        }
        if (tags != null && !tags.family.equals(GpuFamily.ADRENO.tag, ignoreCase = true)) return DriverFit.NO
        if (gpu.model.isNotEmpty() && gpu.generation < FIRST_TURNIP_GENERATION) return DriverFit.NO
        if (tags != null && tags.tagged) {
            if (gpu.model.isEmpty()) return DriverFit.UNTESTED
            return if (tags.gpus.any { tagMatches(it, gpu) }) DriverFit.FITS else DriverFit.NO
        }
        val hint = hintGenerations(name)
        if (hint.isNotEmpty() && gpu.generation != 0) return if (gpu.generation in hint) DriverFit.UNTESTED else DriverFit.NO
        return DriverFit.UNTESTED
    }

    /** The line shown under a driver in the list; empty for one that is tagged for this GPU. */
    @JvmStatic
    fun note(fit: DriverFit, testedOn: Boolean): String = when (fit) {
        DriverFit.FITS -> if (testedOn) "tested on your GPU" else ""
        DriverFit.UNTESTED -> "not tested on your GPU"
        DriverFit.NO -> "does not fit your GPU"
    }
}
