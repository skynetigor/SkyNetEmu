package com.skynetemu.app.games

import android.content.Context
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.contents.ContentProfile
import com.winlator.cmod.contents.ContentsManager
import com.winlator.cmod.core.DefaultVersion
import com.winlator.cmod.core.DeviceInfo
import com.winlator.cmod.core.NativeArm64Wrappers
import com.winlator.cmod.core.StringUtils
import com.winlator.cmod.core.WineInfo
import com.winlator.cmod.ui.settings.DxvkAsyncMode
import com.winlator.cmod.ui.settings.dxvkAsyncMode
import com.winlator.cmod.ui.settings.installRuntimeComponent
import com.winlator.cmod.ui.settings.isDxvkCompatibleWithVkd3d
import com.winlator.cmod.ui.settings.isVkd3dEnabled
import com.winlator.cmod.ui.settings.loadSettingsCatalog
import com.winlator.cmod.ui.settings.readConfig
import com.winlator.cmod.ui.settings.writeConfig
import java.io.IOException

/** The DirectX wrapper settings of a shortcut (its own, else its container's), as the launch reads them. */
private class WrapperSettings(private val shortcut: Shortcut) {
    private val container: Container = shortcut.container
    val nativeArm64: Boolean = container.getExtra(WineInfo.NATIVE_ARM64_CONTAINER_KEY) == WineInfo.NATIVE_ARM64_CONTAINER_VALUE
    val usesDxvk: Boolean get() = StringUtils.parseIdentifier(shortcut.getExtra("dxwrapper", container.dxWrapper)).contains("dxvk", true)
    val dxvk: String get() = read("version")
    val vkd3d: String get() = read("vkd3dVersion")

    private fun config() = shortcut.getExtra("dxwrapperConfig", container.dxWrapperConfig)
    private fun read(key: String) = readConfig(config(), key, ',')

    /** Turns DXVK on with the wrapper settings it has; a container that never used it has none, and gets the defaults. */
    fun turnOnDxvk() {
        shortcut.putExtra("dxwrapper", Container.DEFAULT_DXWRAPPER)
        if (dxvk.isBlank()) shortcut.putExtra("dxwrapperConfig", Container.defaultDxWrapperConfig())
    }

    fun write(key: String, value: String) = shortcut.putExtra("dxwrapperConfig", writeConfig(config(), key, value, ','))

    fun writeDxvk(version: String) {
        write("version", version)
        val mode = dxvkAsyncMode(version)
        write("async", if (mode == DxvkAsyncMode.NONE) "0" else "1")
        write("asyncCache", if (mode == DxvkAsyncMode.GPL_ASYNC) "1" else "0")
    }
}

/** DXVK: DirectX 9 to 11 on Vulkan. A native ARM64 environment needs an ARM64 build of it. */
object DxvkNeed : RendererNeed {
    /** Builds made for one processor say so in their name; they are the first choice there and none elsewhere. */
    private val madeFor = Regex("sm\\d{4}", RegexOption.IGNORE_CASE)

    internal fun pick(versions: List<String>, installed: Set<String>, soc: String): String? {
        val fitting = versions.filter { v -> madeFor.find(v)?.let { soc.startsWith(it.value, ignoreCase = true) } ?: true }
        return fitting.sortedWith(compareByDescending<String> { it in installed }.thenByDescending { madeFor.containsMatchIn(it) }).firstOrNull()
    }

    private fun installedNative(context: Context): List<String> {
        val manager = ContentsManager(context).apply { syncContents() }
        return manager.getInstalledProfiles(ContentProfile.ContentType.CONTENT_TYPE_DXVK).orEmpty().map { it.verName }.distinct()
            .filter { NativeArm64Wrappers.isInstalledNative(context, manager, ContentProfile.ContentType.CONTENT_TYPE_DXVK, it) }
    }

    override fun state(context: Context, shortcut: Shortcut): NeedState {
        val s = WrapperSettings(shortcut)
        if (!s.nativeArm64) return if (s.usesDxvk) NeedState.Ready else NeedState.Missing("DXVK")
        val installed = installedNative(context)
        return when {
            s.usesDxvk && s.dxvk in installed -> NeedState.Ready
            installed.isNotEmpty() -> NeedState.Missing("DXVK for ARM64")
            else -> NeedState.Missing("DXVK for ARM64", DOWNLOAD)
        }
    }

    override suspend fun provide(context: Context, shortcut: Shortcut) {
        val s = WrapperSettings(shortcut)
        s.turnOnDxvk()
        if (!s.nativeArm64) return
        val installed = installedNative(context).toSet()
        val versions = if (installed.isEmpty()) loadSettingsCatalog(context, arm64 = true, nativeArm64 = true).dxvk.all else installed.toList()
        val version = pick(versions, installed, DeviceInfo.soc(context).model)
            ?: throw IOException("The list of DXVK builds could not be read. Check the internet connection and try again.")
        if (version !in installed && installRuntimeComponent(context, "DXVK", version) == null)
            throw IOException("DXVK $version could not be downloaded. Check the internet connection and try again.")
        s.writeDxvk(version)
        // The bundled VKD3D and DDraw wrappers are x86-64: a native ARM64 game cannot load them.
        s.write("vkd3dVersion", DefaultVersion.VKD3D)
        s.write("ddrawrapper", "none")
    }

    override fun launchProblem(context: Context, shortcut: Shortcut): String? {
        val s = WrapperSettings(shortcut)
        // Wine's own Direct3D 11 crashes in a native ARM64 game (a page fault in Wine); an x64 game may be started with it.
        if (!s.nativeArm64 || s.usesDxvk) return null
        return "DirectX 11 needs DXVK, which is off for this game. Choose DirectX 11 again under Renderer in the game's settings to turn it on, or choose another renderer."
    }

    /** About the size of the ARM64 builds in the component list (2.7 and 4.7 MB). */
    private const val DOWNLOAD = 5L shl 20
}

/** VKD3D: DirectX 12 on Vulkan. It needs DXVK 2 or newer beside it, and exists for x64 only. */
object Vkd3dNeed : RendererNeed {
    private const val BUNDLED = "2.14.1"
    private const val NO_ARM64 = "Not possible yet: VKD3D, which translates DirectX 12, has no ARM64 version."

    override fun state(context: Context, shortcut: Shortcut): NeedState {
        val s = WrapperSettings(shortcut)
        return when {
            s.nativeArm64 -> if (nativeInstalled(context, s.vkd3d)) NeedState.Ready else NeedState.Impossible(NO_ARM64)
            s.usesDxvk && isVkd3dEnabled(s.vkd3d) && isDxvkCompatibleWithVkd3d(s.dxvk) -> NeedState.Ready
            else -> NeedState.Missing("VKD3D")
        }
    }

    private fun nativeInstalled(context: Context, version: String): Boolean = isVkd3dEnabled(version) &&
        NativeArm64Wrappers.isInstalledNative(context, ContentsManager(context).apply { syncContents() }, ContentProfile.ContentType.CONTENT_TYPE_VKD3D, version)

    override suspend fun provide(context: Context, shortcut: Shortcut) {
        val s = WrapperSettings(shortcut)
        s.turnOnDxvk()
        if (!isVkd3dEnabled(s.vkd3d)) s.write("vkd3dVersion", BUNDLED)
        if (!isDxvkCompatibleWithVkd3d(s.dxvk)) s.writeDxvk(DXVK_2)
    }

    /** The bundled DXVK that has the DXGI VKD3D works with. */
    private const val DXVK_2 = "2.3.1"

    override fun launchProblem(context: Context, shortcut: Shortcut): String? = when (val state = state(context, shortcut)) {
        NeedState.Ready -> null
        is NeedState.Impossible -> "DirectX 12 cannot run in this environment. ${state.reason} Choose another renderer in the game's settings."
        is NeedState.Missing -> "DirectX 12 needs VKD3D, which is off for this game. Choose DirectX 12 again under Renderer in the game's settings to turn it on, or choose another renderer."
    }
}
