package com.skynetemu.app.setup

import android.content.Context
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.contents.ContentsManager
import com.winlator.cmod.core.WineInfo

/** Why the Wine a shortcut asked for was not used. */
enum class RuntimeFallback { NONE, NOT_INSTALLED, WRONG_KIND }

/** The Wine/Proton that runs a Windows shortcut: [version] is its identifier, [fromShortcut] says whether the shortcut's own choice is used. */
class RuntimeChoice(val version: String, val fromShortcut: Boolean, val fallback: RuntimeFallback = RuntimeFallback.NONE, val requested: String = "")

/**
 * The Wine or Proton a Windows shortcut runs with: its own choice (the extra [EXTRA]) when that build is installed and can serve the container's kind, else the
 * container's. A bad choice never fails a launch: the container's Wine runs and the reason is given back.
 */
object WindowsRuntime {
    const val EXTRA = "wineVersion"

    /**
     * Pure rule. [kindsOf] says which environment kinds a build can serve (empty: unknown), [installed] whether it is installed.
     * An empty [shortcutVersion], or the container's own version, means the container's.
     */
    @JvmStatic
    fun effectiveVersion(
        containerVersion: String, containerKind: EnvironmentKind, shortcutVersion: String?,
        kindsOf: (String) -> Set<EnvironmentKind>, installed: (String) -> Boolean,
    ): RuntimeChoice {
        val asked = shortcutVersion.orEmpty().trim()
        if (asked.isEmpty() || asked == containerVersion) return RuntimeChoice(containerVersion, false)
        if (!installed(asked)) return RuntimeChoice(containerVersion, false, RuntimeFallback.NOT_INSTALLED, asked)
        if (containerKind !in kindsOf(asked)) return RuntimeChoice(containerVersion, false, RuntimeFallback.WRONG_KIND, asked)
        return RuntimeChoice(asked, true, requested = asked)
    }

    /** The environment kinds a Wine/Proton build can serve (the rules `StandardContainer.runtimeFor` uses to list builds for a kind). */
    @JvmStatic
    fun kindsOf(info: WineInfo): Set<EnvironmentKind> {
        val kinds = HashSet<EnvironmentKind>()
        if (info.supportsNativeArm64()) kinds.add(EnvironmentKind.WINDOWS_NATIVE_ARM64)
        if (info.arch != "arm64") kinds.add(if (info.isArm64EC) EnvironmentKind.WINDOWS_ARM64EC else EnvironmentKind.WINDOWS_X86_64)
        return kinds
    }

    /** The kinds a build that is not installed (yet) is for, from its name (its files are not there to ask). */
    @JvmStatic
    fun guessKinds(identifier: String): Set<EnvironmentKind> {
        val id = identifier.lowercase()
        return when {
            "arm64ec" in id -> setOf(EnvironmentKind.WINDOWS_ARM64EC)
            "arm64" in id -> setOf(EnvironmentKind.WINDOWS_NATIVE_ARM64)
            else -> setOf(EnvironmentKind.WINDOWS_X86_64)
        }
    }

    /**
     * The kind a Windows desktop made on a build gets when the build could serve several (Proton 9 ARM64EC serves ARM64EC and native ARM64): ARM64EC (FEX), then x86_64
     * (Box64), then native ARM64, which is what the app's own environments use for the same build.
     */
    @JvmStatic
    fun desktopKind(kinds: Set<EnvironmentKind>): EnvironmentKind? =
        listOf(EnvironmentKind.WINDOWS_ARM64EC, EnvironmentKind.WINDOWS_X86_64, EnvironmentKind.WINDOWS_NATIVE_ARM64).firstOrNull { it in kinds }

    /** The kind of a Windows container. */
    @JvmStatic
    fun kindOf(container: Container, containerInfo: WineInfo): EnvironmentKind = when {
        container.getExtra(WineInfo.NATIVE_ARM64_CONTAINER_KEY) == WineInfo.NATIVE_ARM64_CONTAINER_VALUE -> EnvironmentKind.WINDOWS_NATIVE_ARM64
        containerInfo.isArm64EC -> EnvironmentKind.WINDOWS_ARM64EC
        else -> EnvironmentKind.WINDOWS_X86_64
    }

    /** The choice for [shortcut] (null: the container's own) in [container], reading the installed builds. */
    @JvmStatic
    fun forShortcut(context: Context, contents: ContentsManager, container: Container, shortcut: Shortcut?): RuntimeChoice {
        val containerVersion = container.wineVersion
        val asked = shortcut?.getExtra(EXTRA).orEmpty()
        if (asked.isBlank() || asked.trim() == containerVersion) return RuntimeChoice(containerVersion, false)
        val containerKind = kindOf(container, WineInfo.fromIdentifier(context, contents, containerVersion))
        return effectiveVersion(containerVersion, containerKind, asked,
            kindsOf = { kindsOf(WineInfo.fromIdentifier(context, contents, it)) },
            installed = { !WineInfo.fromIdentifier(context, contents, it).path.isNullOrBlank() })
    }

    /** The name of the first shortcut among [users] (name to chosen build) that names [identifier], or null. */
    @JvmStatic
    fun firstUser(identifier: String, users: Iterable<Pair<String, String?>>): String? =
        users.firstOrNull { it.second.orEmpty().trim() == identifier }?.first

    /** The words for a toast when the shortcut's own choice was not used. */
    @JvmStatic
    fun fallbackMessage(choice: RuntimeChoice): String? = when (choice.fallback) {
        RuntimeFallback.NONE -> null
        RuntimeFallback.NOT_INSTALLED -> "${choice.requested} is not installed: using the environment's Wine."
        RuntimeFallback.WRONG_KIND -> "${choice.requested} does not fit this environment: using the environment's Wine."
    }
}
