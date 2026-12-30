package com.winlator.cmod.core

import android.content.Context
import com.winlator.cmod.contents.ContentProfile
import com.winlator.cmod.contents.ContentsManager
import java.io.File

/**
 * Which DirectX wrappers a native Windows ARM64 game (a pure ARM64 process, not ARM64EC and not x86_64) can use.
 *
 * Wine's built-in WineD3D is always usable. DXVK and VKD3D are DLLs that replace the built-in ones in the prefix, and a
 * pure ARM64 process can only load ARM64 images: the x86_64 builds the app bundles and the ARM64EC builds (PE machine
 * 0x8664 with EC metadata) cannot be loaded, so they must never be offered or applied for such a game.
 */
object NativeArm64Wrappers {
    private val nativeName = Regex("(arm64|aarch64)(?!ec)", RegexOption.IGNORE_CASE)

    /**
     * Whether a DXVK/VKD3D version name says "native ARM64" (not ARM64EC). Such a build holds pure ARM64 DLLs: it is only for a
     * native Windows ARM64 container and must be hidden from the x86_64 and ARM64EC lists, where it would replace working DLLs
     * with ones the process cannot load.
     */
    @JvmStatic
    fun isNativeName(version: String): Boolean = nativeName.containsMatchIn(version)

    /** Machines a pure ARM64 process can load. ARM64X carries an ARM64 view. */
    @JvmStatic
    fun loadable(architecture: WindowsExecutable.Architecture): Boolean =
        architecture == WindowsExecutable.Architecture.ARM64 || architecture == WindowsExecutable.Architecture.ARM64X

    /**
     * Whether a DXVK/VKD3D build is native ARM64. [installedMachines] are the PE machines of the build's system32 DLLs when it
     * is installed (the files decide, a name may lie), or null when it is only listed in the registry (only its name is known:
     * "arm64" or "aarch64" but not "arm64ec"). An installed build with no system32 DLLs is not a native build.
     */
    @JvmStatic
    fun isNativeBuild(version: String, installedMachines: List<WindowsExecutable.Architecture>?): Boolean {
        if (installedMachines != null) return installedMachines.isNotEmpty() && installedMachines.all(::loadable)
        return isNativeName(version)
    }

    private fun isNoVkd3d(version: String) = version.isBlank() || version.equals("None", ignoreCase = true)

    /**
     * Why a native ARM64 launch must not start with these settings, or null when it may. [isInstalledNative] says whether a
     * build ("DXVK" or "VKD3D" and its version) is installed and native ARM64; an uninstalled one would fall back to the bundled
     * x86_64/ARM64EC archive.
     */
    @JvmStatic
    fun launchProblem(
        dxwrapper: String,
        dxvkVersion: String,
        vkd3dVersion: String,
        nativeWinComponents: Boolean,
        isInstalledNative: (type: String, version: String) -> Boolean
    ): String? {
        if (nativeWinComponents) {
            return "A Windows ARM64 game cannot use Windows components set to Native (Windows): they are x86/x64 DLLs. " +
                "Set them to Builtin (Wine), or use the Windows ARM64 preset."
        }
        if (dxwrapper.equals("wined3d", ignoreCase = true) || dxwrapper.equals("none", ignoreCase = true)) return null
        if (!dxwrapper.contains("dxvk", ignoreCase = true)) {
            return "Use the Windows ARM64 preset with Wine builtin DLLs. The selected DirectX wrapper contains x86/x64 DLLs."
        }
        if (dxvkVersion.isBlank()) {
            return "No DXVK version is selected. Choose a native ARM64 DXVK build in the DX wrapper settings, or use WineD3D."
        }
        if (!isInstalledNative("DXVK", dxvkVersion)) {
            return "DXVK $dxvkVersion is not an installed native ARM64 build. A Windows ARM64 game cannot load the x86_64 or " +
                "ARM64EC builds. Install a native ARM64 DXVK build in Settings > Components, or use WineD3D."
        }
        if (!isNoVkd3d(vkd3dVersion) && !isInstalledNative("VKD3D", vkd3dVersion)) {
            return "VKD3D $vkd3dVersion is not an installed native ARM64 build. Choose None, install a native ARM64 VKD3D build " +
                "in Settings > Components, or use WineD3D."
        }
        return null
    }

    /** PE machines of an installed DXVK/VKD3D build's system32 DLLs (read from the files, never from the name). */
    @JvmStatic
    fun installedMachines(context: Context, profile: ContentProfile): List<WindowsExecutable.Architecture> {
        val installDir = runCatching { ContentsManager.getInstallDir(context, profile).canonicalFile }.getOrNull()
            ?: return emptyList()
        return profile.fileList.orEmpty()
            .filter { it.target.startsWith("\${system32}/") && it.target.endsWith(".dll", ignoreCase = true) }
            .map { file ->
                val source = runCatching { File(installDir, file.source).canonicalFile }.getOrNull()
                if (source != null && source.path.startsWith(installDir.path + File.separator)) WindowsExecutable.detect(source)
                else WindowsExecutable.Architecture.UNKNOWN
            }
    }

    /** The newest installed build with this version name, or null. */
    @JvmStatic
    fun installedProfile(manager: ContentsManager, type: ContentProfile.ContentType, version: String): ContentProfile? =
        manager.getInstalledProfiles(type).filter { it.verName == version }.maxByOrNull { it.verCode }

    /** True when the build is installed and its DLLs are native ARM64. */
    @JvmStatic
    fun isInstalledNative(context: Context, manager: ContentsManager, type: ContentProfile.ContentType, version: String): Boolean {
        val profile = installedProfile(manager, type, version) ?: return false
        return isNativeBuild(version, installedMachines(context, profile))
    }

    /** The DX wrapper entries of a native ARM64 environment: DXVK+VKD3D is offered only when a native ARM64 build can be chosen. */
    @JvmStatic
    fun wrapperEntries(entries: List<String>, dxvkListed: Boolean): List<String> =
        if (dxvkListed) entries else entries.filterNot { it.contains("dxvk", ignoreCase = true) }

    /** What the settings screens tell the user about the DXVK/VKD3D choices of a native ARM64 environment. */
    @JvmStatic
    fun explanation(dxvkListed: Boolean): String =
        if (dxvkListed) {
            "Only native ARM64 builds of DXVK and VKD3D are listed. The x86_64 and ARM64EC builds cannot be loaded by a " +
                "Windows ARM64 game, so they are hidden. DXVK here replaces Wine's built-in DirectX 9/10/11 libraries."
        } else {
            "DXVK and VKD3D are not available: every build the app bundles or lists is x86_64 or ARM64EC, which a Windows ARM64 " +
                "game cannot load. Install a native ARM64 DXVK build in Settings > Components and it appears here. " +
                "WineD3D (Wine's built-in DirectX) is used."
        }
}
