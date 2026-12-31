package com.winlator.cmod.ui.addgame

import android.content.Context
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.ContainerImporter
import com.winlator.cmod.container.ContainerManager
import com.winlator.cmod.container.ContainerProfile
import com.winlator.cmod.container.EnvironmentProvider
import com.winlator.cmod.container.ShortcutWriter
import com.winlator.cmod.contents.ContainerConfigCatalog
import com.winlator.cmod.contents.ContentsManager
import com.winlator.cmod.contents.RegistryCache
import com.winlator.cmod.core.DeviceInfo
import com.winlator.cmod.core.GPUInformation
import com.winlator.cmod.core.WindowsExecutable
import com.winlator.cmod.core.WineInfo
import com.winlator.cmod.gameprofile.ConfigChooser
import com.winlator.cmod.gameprofile.GameMatcher
import com.winlator.cmod.gameprofile.GameProfile
import com.winlator.cmod.linux.GameVersionShortcut
import java.io.File

/**
 * Makes the Windows environment and the shortcut for one Windows program, with no screen: what "Add game" does after a Windows exe is
 * picked, for callers that already know the program (a Steam game that Steam installed for Windows only, see SteamWindowsGames).
 * The environment is the registry's pick for a game it knows, else the app's standard one: Windows x86_64 through Box64, or ARM64EC
 * through FEX when that is the only runtime installed, ARM64 native for an ARM64 program.
 */
internal object WindowsGameInstaller {
    class Result(val desktop: File?, val container: Container?, val failure: String?)

    /** [extra] are keys of the shortcut's own [Extra Data] (written after the game's defaults), [moreArgs] arguments after the registry's; [progress] gets a line of text now and then. */
    fun add(context: Context, exe: File, name: String?, extra: Map<String, String>, moreArgs: List<String> = emptyList(), progress: (String) -> Unit = {}): Result {
        val app = context.applicationContext
        val platform = GameProfile.Platform.WINDOWS
        val nativeArm64 = WindowsExecutable.detect(exe) == WindowsExecutable.Architecture.ARM64
        RegistryCache.get(app, "socs.json", RegistryCache.TTL_INDEX, true)
        val found = GameMatcher.match(app, exe.absolutePath, platform, true)
        val soc = DeviceInfo.soc(app)
        val renderer = GPUInformation.getRenderer(null, app)
        // Only the configs made for Windows programs of this architecture and suited to this device.
        val all = ContainerConfigCatalog.all(app, true).filterValues { config ->
            config.suits(soc, renderer) && config.platform == platform && when {
                config.windowsArchitecture.isNotEmpty() -> (config.windowsArchitecture == "arm64") == nativeArm64
                else -> runCatching {
                    val profile = ContainerConfigCatalog.profileText(app, config, false)
                    if (profile == null) !nativeArm64 else isNativeProfile(ContainerProfile.parse(profile).container) == nativeArm64
                }.getOrDefault(!nativeArm64)
            }
        }
        val registryId = found?.let {
            val version = it.version
            ConfigChooser.choose(version, soc.family, all, platform)?.configId
                ?: (version?.containers ?: it.game.versions.flatMap { v -> v.containers }).firstOrNull { id -> all.containsKey(id) }
        }
        val manager = ContainerManager(app)
        val contents = ContentsManager(app).apply { syncContents() }
        val importProgress = ContainerImporter.Progress { text -> progress(text) }
        val warnings = mutableListOf<String>()
        val container: Container? = if (registryId != null) {
            progress("Getting the environment…")
            val result = EnvironmentProvider.ensure(app, manager, contents, all.getValue(registryId), null, importProgress)
            warnings.addAll(result.warnings)
            result.container
        } else {
            progress("Making the environment…")
            val mode = StandardContainer.modeFor(app, com.skynetemu.app.setup.ProgramKind.of(com.winlator.cmod.core.ExecutableKind.WINDOWS, WindowsExecutable.detect(exe)))
            StandardContainer.ensure(app, manager, contents, mode)
                .also { if (it == null) warnings.add("No installed Wine or Proton of this kind. Install one in Settings.") }
        }
        if (container == null) return Result(null, null, warnings.joinToString("\n").ifEmpty { "The environment could not be made." })
        if (nativeArm64 && (!isNativeContainer(container) || !WineInfo.fromIdentifier(app, contents, container.wineVersion).supportsNativeArm64()))
            return Result(null, container, "This environment does not support native Windows ARM64 games.")
        progress("Adding the game…")
        val settings = found?.game?.effective(found.version, platform)
        val extras = GameVersionShortcut.buildExtras(emptyMap(), settings?.shortcutExtras(), found?.game, found?.version, registryId)
        for ((key, value) in extra) extras[key] = value
        val shortcutName = ShortcutWriter.freeName(container, name ?: found?.game?.name ?: ShortcutWriter.smartName(exe))
        if (!ShortcutWriter.ensureExternalStorageMapped(container, exe)) return Result(null, container, "No free drive letter for the storage the game is on.")
        val desktop = ShortcutWriter.write(app, exe, container, shortcutName, extras, settings?.args.orEmpty() + moreArgs.filter { it !in settings?.args.orEmpty() })
        return Result(desktop, container, if (desktop == null) "The shortcut could not be written." else null)
    }

    private fun isNativeContainer(container: Container): Boolean =
        container.getExtra(WineInfo.NATIVE_ARM64_CONTAINER_KEY) == WineInfo.NATIVE_ARM64_CONTAINER_VALUE

    private fun isNativeProfile(data: org.json.JSONObject): Boolean =
        data.optJSONObject("extraData")?.optString(WineInfo.NATIVE_ARM64_CONTAINER_KEY) == WineInfo.NATIVE_ARM64_CONTAINER_VALUE
}
