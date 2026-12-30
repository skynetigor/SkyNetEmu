package com.skynetemu.games.beamng.renderer

import com.skynetemu.app.games.DirectXSetup
import com.skynetemu.app.games.WindowsGameLaunch
import com.skynetemu.games.beamng.BeamNgAdapter
import com.winlator.cmod.ui.settings.isDxvkCompatibleWithVkd3d
import java.io.IOException

/**
 * What BeamNG draws with on Windows: its `-gfx` argument. Nobody chooses it; it follows the "DX Wrapper" setting of the start. VKD3D there means Direct3D 12,
 * DXVK alone Direct3D 11, neither Vulkan. (VKD3D is only ever on together with DXVK, so it is asked first.) Native Linux builds have Vulkan only.
 *
 * By version: Vulkan since 0.28 (the oldest one this app knows to start with it), Direct3D 12 since 0.39 (BeamNG's documentation), Direct3D 11 in all.
 */
object BeamNgRenderers {
    const val VULKAN = "vk"
    const val DIRECTX_11 = "dx11"
    const val DIRECTX_12 = "d3d12"

    private const val VULKAN_SINCE = 28
    private const val DIRECTX_12_SINCE = 39

    /** What the game takes after `-gfx`: its words for the renderers, and the ones that are none (tested: `dx` and `dx12` stop the game at start-up). */
    private val WORDS = mapOf("vk" to VULKAN, "vulkan" to VULKAN, "dx11" to DIRECTX_11, "d3d11" to DIRECTX_11, "d3d12" to DIRECTX_12)
    private val OTHER_WORDS = setOf("null", "debug", "breadcrumbs")

    private val ARGUMENT = Regex("(?<!\\S)-gfx(?:[ \\t]+(?!-)(\\S+))?(?!\\S)", RegexOption.IGNORE_CASE)

    /** What the app itself wrote into every shortcut of the ARM64 build up to 0.2.4: not a person's choice. */
    private const val WRITTEN_BY_THE_APP = "-gfx vk -nosteam"

    /** The renderer for a build. [minor] is the 34 of 0.34, null when it is not known. */
    internal fun pick(arm64: Boolean, minor: Int?, directX: DirectXSetup): String = when {
        directX.vkd3d && (arm64 || (minor ?: 0) >= DIRECTX_12_SINCE) && isDxvkCompatibleWithVkd3d(directX.dxvkVersion) -> DIRECTX_12
        directX.dxvk -> DIRECTX_11
        arm64 || minor == null || minor >= VULKAN_SINCE -> VULKAN
        else -> DIRECTX_11
    }

    /** Whether a renderer a person typed can start with these settings. Wine's own Direct3D 11 crashes in the ARM64 build. */
    private fun runs(renderer: String, arm64: Boolean, directX: DirectXSetup) = when (renderer) {
        DIRECTX_11 -> directX.dxvk || !arm64 && !directX.none
        DIRECTX_12 -> directX.vkd3d
        else -> true
    }

    private fun isArm64(launch: WindowsGameLaunch) = launch.program.name.equals(BeamNgAdapter.ARM64_PROGRAM, ignoreCase = true)

    /** The game's word for the renderer [arguments] name, null when there is none or it is not one of the game's. */
    internal fun named(arguments: String): String? {
        val word = ARGUMENT.find(arguments)?.groupValues?.get(1)?.lowercase() ?: return null
        return WORDS[word] ?: word.takeIf { it in OTHER_WORDS }
    }

    /** [arguments] with the renderer [id]; the text around it stays as it is. */
    internal fun withRenderer(arguments: String, id: String): String {
        val found = ARGUMENT.find(arguments) ?: return listOf(arguments.trimEnd(), "-gfx $id").filter { it.isNotBlank() }.joinToString(" ")
        return arguments.replaceRange(found.range, "-gfx $id")
    }

    /** The arguments of a start. A renderer the person typed stays when it can start; one that cannot, or that the game does not know, is replaced. */
    fun launchArguments(launch: WindowsGameLaunch, arguments: String): String {
        if (ARGUMENT.containsMatchIn(launch.inlineArguments)) return arguments
        val arm64 = isArm64(launch)
        val typed = named(arguments).takeUnless { arm64 && arguments.trim() == WRITTEN_BY_THE_APP }
        if (typed != null && runs(typed, arm64, launch.directX)) return arguments
        val minor = launch.context?.let { BeamNgAdapter.windowsMinorVersion(it, launch.program) }
        return withRenderer(arguments, pick(arm64, minor, launch.directX))
    }

    /**
     * Sees to it that what [arguments] ask for can start, and returns the arguments to start with. The ARM64 build cannot use Direct3D 11 without Microsoft's
     * shader compiler: it is downloaded once, and when that does not work the game starts with Vulkan.
     */
    fun prepare(launch: WindowsGameLaunch, arguments: String, screen: WindowsGameLaunch.Screen): String {
        val typed = launch.shortcut?.getExtra("execArgs").orEmpty()
        val asked = ARGUMENT.find(typed)?.value
        if (asked != null && typed.trim() != WRITTEN_BY_THE_APP && ARGUMENT.find(arguments)?.value != asked)
            screen.note("\"$asked\" does not work with this game's DX Wrapper setting. It starts with ${name(named(arguments))}.")
        if (!isArm64(launch) || named(arguments) != DIRECTX_11) return arguments
        return try {
            MicrosoftShaderCompiler.install(launch) { screen.status("Downloading Microsoft's shader compiler…") }
            arguments
        } catch (e: IOException) {
            screen.note("${e.message} The game starts with Vulkan this time.")
            withRenderer(arguments, VULKAN)
        }
    }

    private fun name(id: String?) = when (id) {
        VULKAN -> "Vulkan"
        DIRECTX_11 -> "DirectX 11"
        DIRECTX_12 -> "DirectX 12"
        else -> id.orEmpty()
    }
}
