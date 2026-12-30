package com.skynetemu.games.beamng.renderer

import com.skynetemu.app.games.DxvkNeed
import com.skynetemu.app.games.GameRenderer
import com.skynetemu.app.games.GameRenderers
import com.skynetemu.app.games.NeedState
import com.skynetemu.app.games.RendererChoice
import com.skynetemu.app.games.Vkd3dNeed
import com.skynetemu.app.games.WindowsGameLaunch
import com.skynetemu.games.beamng.BeamNgAdapter

/**
 * BeamNG's renderers on Windows and its `-gfx` argument. Native Linux builds have Vulkan only, so there is nothing to choose there.
 *
 * By version: Vulkan since 0.28 (the oldest one this app knows to start with it), Direct3D 12 since 0.39 (BeamNG's documentation), Direct3D 11 in all.
 */
object BeamNgRenderers : GameRenderers {
    const val VULKAN = "vk"
    const val DIRECTX_11 = "dx11"
    const val DIRECTX_12 = "d3d12"

    private const val VULKAN_SINCE = 28
    private const val DIRECTX_12_SINCE = 39

    /** What the game takes after `-gfx`: its words for the renderers, and the ones that are none (tested: `dx` and `dx12` stop the game at start-up). */
    private val WORDS = mapOf("vk" to VULKAN, "vulkan" to VULKAN, "dx11" to DIRECTX_11, "d3d11" to DIRECTX_11, "d3d12" to DIRECTX_12)
    private val OTHER_WORDS = setOf("null", "debug", "breadcrumbs")

    private val ARGUMENT = Regex("(?<!\\S)-gfx(?:[ \\t]+(?!-)(\\S+))?(?!\\S)", RegexOption.IGNORE_CASE)

    /** The ids for a build. [minor] is the 34 of 0.34, null when it is not known. */
    internal fun ids(arm64: Boolean, minor: Int?): List<String> = listOfNotNull(
        VULKAN.takeIf { arm64 || minor == null || minor >= VULKAN_SINCE },
        DIRECTX_11,
        DIRECTX_12.takeIf { arm64 || (minor ?: 0) >= DIRECTX_12_SINCE },
    )

    /** Vulkan for ARM64. For x64 Direct3D 11, the default up to 0.38; later versions would start with Direct3D 12, which needs a wrapper that is off by default. */
    internal fun autoId(arm64: Boolean, minor: Int?, dxvk: Boolean): String = when {
        arm64 -> VULKAN
        (minor ?: 0) >= DIRECTX_12_SINCE && !dxvk -> VULKAN
        else -> DIRECTX_11
    }

    /** Whether the game's own default is not [autoId], so that it has to be told. */
    private fun mustSay(arm64: Boolean, minor: Int?) = arm64 || (minor ?: 0) >= DIRECTX_12_SINCE

    private fun isArm64(launch: WindowsGameLaunch) = launch.program.name.equals(BeamNgAdapter.ARM64_PROGRAM, ignoreCase = true)

    private fun minor(launch: WindowsGameLaunch): Int? = launch.context?.let { BeamNgAdapter.windowsMinorVersion(it, launch.program) }

    private fun renderer(id: String, arm64: Boolean) = when (id) {
        VULKAN -> GameRenderer(VULKAN, "Vulkan")
        // Wine's own shader compiler cannot build BeamNG's shaders. The x64 builds bring Microsoft's; the ARM64 one does not.
        DIRECTX_11 -> GameRenderer(DIRECTX_11, "DirectX 11", if (arm64) listOf(DxvkNeed, MicrosoftShaderCompiler) else listOf(DxvkNeed))
        else -> GameRenderer(DIRECTX_12, "DirectX 12", listOf(Vkd3dNeed))
    }

    override fun choices(launch: WindowsGameLaunch): List<GameRenderer> {
        val arm64 = isArm64(launch)
        return ids(arm64, minor(launch)).map { renderer(it, arm64) }
    }

    override fun auto(launch: WindowsGameLaunch): String {
        val context = launch.context
        val shortcut = launch.shortcut
        val dxvk = context == null || shortcut == null || DxvkNeed.state(context, shortcut) == NeedState.Ready
        return autoId(isArm64(launch), minor(launch), dxvk)
    }

    override fun chosen(arguments: String): RendererChoice {
        val word = (ARGUMENT.find(arguments) ?: return RendererChoice.Auto).groupValues[1]
        WORDS[word.lowercase()]?.let { return RendererChoice.Chosen(it) }
        return if (word.lowercase() in OTHER_WORDS) RendererChoice.Chosen(word) else RendererChoice.Invalid("-gfx $word".trim())
    }

    override fun withRenderer(arguments: String, id: String?): String {
        val found = ARGUMENT.find(arguments)
        val argument = id?.let { "-gfx $it" }.orEmpty()
        if (found == null) return listOf(arguments.trimEnd(), argument).filter { it.isNotBlank() }.joinToString(" ")
        if (argument.isNotEmpty()) return arguments.replaceRange(found.range, argument)
        return listOf(arguments.substring(0, found.range.first).trimEnd(), arguments.substring(found.range.last + 1).trimStart()).filter { it.isNotEmpty() }.joinToString(" ")
    }

    /** The arguments of a start: a renderer the person chose stays; with none, or one the game does not know, the game is told the automatic one. */
    fun launchArguments(launch: WindowsGameLaunch, arguments: String): String {
        if (chosen(launch.inlineArguments) != RendererChoice.Auto || chosen(arguments) is RendererChoice.Chosen) return arguments
        return withRenderer(arguments, if (mustSay(isArm64(launch), minor(launch))) auto(launch) else null)
    }
}
