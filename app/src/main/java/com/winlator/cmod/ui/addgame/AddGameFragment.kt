package com.winlator.cmod.ui.addgame

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import com.winlator.cmod.MainActivity
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.ContainerImporter
import com.winlator.cmod.container.ContainerManager
import com.winlator.cmod.container.EnvironmentProvider
import com.winlator.cmod.container.ShortcutWriter
import com.winlator.cmod.contents.ContainerConfigCatalog
import com.winlator.cmod.contents.ContentsManager
import com.winlator.cmod.contents.RegistryCache
import com.winlator.cmod.container.ContainerProfile
import com.winlator.cmod.core.DeviceInfo
import com.winlator.cmod.core.ExecutableKind
import com.winlator.cmod.core.WineInfo
import com.winlator.cmod.core.WindowsExecutable
import com.winlator.cmod.gameprofile.ConfigChooser
import com.winlator.cmod.gameprofile.GameMatcher
import com.winlator.cmod.gameprofile.GameProfile
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.linux.LinuxProgramInstaller
import com.winlator.cmod.linux.LinuxProgramSupport
import com.winlator.cmod.telemetry.ErrorReporter
import com.winlator.cmod.telemetry.Telemetry
import com.winlator.cmod.ui.theme.WinZTheme
import kotlinx.coroutines.launch
import java.io.File

private sealed class Phase {
    object Loading : Phase()
    class Working(val text: String) : Phase()
    class Failed(val text: String) : Phase()
}

/**
 * "Add game": the user has picked an exe. The app looks the game up in the registry and picks the environment that suits this
 * device best by itself (the game's recommended preset for the device, or the app's standard environment for a game the registry
 * does not know or has no preset for here), makes the container (an earlier one is reused when it fits) and a shortcut in it, then the
 * game's own screen opens. Nobody chooses here; the shortcut's settings screen is where a person changes the preset afterwards.
 */
class AddGameFragment : Fragment() {
    companion object {
        fun newInstance(exePath: String) = AddGameFragment().apply { arguments = Bundle().apply { putString("exe", exePath) } }
    }

    private sealed class Pick {
        class Registry(val config: ContainerConfigCatalog.Config) : Pick()
        class Standard(val mode: StandardContainer.Mode) : Pick()
        class StandardLinux : Pick()
    }

    private var phase by mutableStateOf<Phase>(Phase.Loading)
    private lateinit var exe: File
    /** What the picked file runs on: decides the container kind, the registry programs it is matched with and the configs offered. */
    private var kind = ExecutableKind.WINDOWS
    private var windowsArchitecture = WindowsExecutable.Architecture.UNKNOWN
    private val nativeArm64 get() = windowsArchitecture == WindowsExecutable.Architecture.ARM64
    private val platform get() = if (kind.isLinux) GameProfile.Platform.LINUX else GameProfile.Platform.WINDOWS
    private var match: GameMatcher.Result? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        exe = File(requireArguments().getString("exe").orEmpty())
        // A start script is looked through to the program it starts (a script that starts a 32-bit game needs FEX, not Box64).
        kind = ExecutableKind.of(exe).takeIf { it != ExecutableKind.NONE }?.let { com.skynetemu.app.setup.ProgramResolver.refine(exe, it) } ?: ExecutableKind.WINDOWS
        windowsArchitecture = if (kind.isLinux) WindowsExecutable.Architecture.UNKNOWN else WindowsExecutable.detect(exe)
        if (phase is Phase.Loading) load()
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                WinZTheme {
                    AddGameScreen(
                        phase,
                        title = ShortcutWriter.smartName(exe),
                        exeName = exe.name,
                        onBack = { parentFragmentManager.popBackStack() },
                        onRetry = { phase = Phase.Loading; load() }
                    )
                }
            }
        }
    }

    // -- what the registry says, and the choice made from it -----------------------------------------------------------------

    private fun load() {
        val context = requireContext().applicationContext
        Thread {
            RegistryCache.get(context, "socs.json", RegistryCache.TTL_INDEX, true)
            Telemetry.event("skynet.funnel", "exe_picked")
            val found = GameMatcher.match(context, exe.absolutePath, platform, true)
            Telemetry.event("skynet.funnel", if (found == null) "game_unrecognised" else "game_recognised",
                "skynet.game.id", found?.game?.id, "skynet.game.version", found?.version?.id)
            val soc = DeviceInfo.soc(context)
            val renderer = com.winlator.cmod.core.GPUInformation.getRenderer(null, context)
            // Only the configs made for the file's platform: a Windows exe never gets a Linux container, nor the other way round.
            val all = ContainerConfigCatalog.all(context, true).filterValues { config ->
                config.suits(soc, renderer) && config.platform == platform && when {
                    kind.isLinux -> true
                    config.windowsArchitecture.isNotEmpty() -> (config.windowsArchitecture == "arm64") == nativeArm64
                    // Older indexes have no architecture field. Inspect only a cached/bundled profile;
                    // creating the chosen environment downloads its profile when it is needed.
                    else -> runCatching {
                        val profile = ContainerConfigCatalog.profileText(context, config, false)
                        if (profile == null) !nativeArm64 else isNativeProfile(ContainerProfile.parse(profile).container) == nativeArm64
                    }.getOrDefault(!nativeArm64)
                }
            }
            val pick = autoPick(context, found, all, soc)
            activity?.runOnUiThread {
                if (isAdded && view != null) {
                    match = found
                    choose(pick)
                }
            }
        }.start()
    }

    /**
     * The environment that suits this device best. A recognised game: the registry's pick for this processor ([ConfigChooser]: the
     * version's choice for the processor family, its preferred preset, the first listed one that suits), else the first preset the
     * version lists that is made for this device. Otherwise (the game is unknown, or no preset of it is made for this device) the app's
     * standard environment for the program: Linux by the program's architecture; Windows x86_64 through Box64, which is the stable
     * default, ARM64EC through FEX when only that runtime is installed, ARM64 native for an ARM64 program.
     */
    private fun autoPick(context: android.content.Context, found: GameMatcher.Result?, all: Map<String, ContainerConfigCatalog.Config>,
                         soc: DeviceInfo.Soc): Pick {
        if (found != null) {
            val version = found.version
            val id = ConfigChooser.choose(version, soc.family, all, platform)?.configId
                ?: (version?.containers ?: found.game.versions.flatMap { it.containers }).firstOrNull { all.containsKey(it) }
            if (id != null) return Pick.Registry(all.getValue(id))
        }
        if (kind.isLinux) return Pick.StandardLinux()
        return Pick.Standard(StandardContainer.modeFor(context, com.skynetemu.app.setup.ProgramKind.of(kind, windowsArchitecture)))
    }

    // -- the Linux shortcut ---------------------------------------------------------------------------------------------

    /**
     * The shortcut of a Linux program in [container]: the program stays where it is when the container can run it there,
     * otherwise the user says what to copy in. Sets [phase] when it fails or is cancelled; null then.
     */
    private fun addLinuxProgram(context: android.content.Context, container: Container, name: String, game: GameMatcher.Result?,
                                extras: MutableMap<String, String?>): File? {
        val configured = container.copyWithExtras(extras.filterValues { it != null }.mapValues { it.value!! })
        val refusal = LinuxProgramSupport.refusal(context, configured, kind)
        if (container.isLinux && refusal != null) {
            phase = Phase.Failed("This container cannot run this program: $refusal.")
            return null
        }
        var guest = LinuxProgramInstaller.guestPath(configured, exe)
        if (LinuxProgramInstaller.needsCopy(configured, exe)) {
            phase = Phase.Working("Copying into the container…")
            // An x86 game runs on Android's own libraries, where nothing can be bound in beside its program: all of it is copied.
            val own = com.skynetemu.app.games.GameAdapters.gameAt(exe)?.second ?: game?.folder?.takeIf { kind == ExecutableKind.LINUX_X64 || kind == ExecutableKind.LINUX_X86 }
            guest = (if (own != null) LinuxProgramInstaller.copyGame(configured, own, exe) else LinuxProgramInstaller.copy(configured, exe, autoCopyMode(game))) ?: run {
                phase = Phase.Failed("Copying failed. Is there room on the device?")
                return null
            }
        }
        game?.let {
            // The game's folder as the container sees it, when the program lies where the registry says it does.
            val root = it.game.linuxExecutables.firstOrNull { rel -> guest.endsWith("/$rel") }?.let { rel -> guest.removeSuffix("/$rel") }
            extras[GameProfiles.EXTRA_ROOT] = root.orEmpty()
        }
        return LinuxProgramInstaller.addShortcut(context, container, name, guest, extras)
    }

    /**
     * What of the program's surroundings goes into the container when the program has to be copied in, decided without asking:
     * when the registry placed the game's folder one level above the program's, only the program's folder is copied and the game's
     * data stays on storage (bound in beside it); otherwise the program's folder.
     */
    private fun autoCopyMode(game: GameMatcher.Result?): LinuxProgramInstaller.CopyMode {
        val gameFolder = LinuxProgramInstaller.gameFolder(exe)
        val root = game?.folder
        return if (gameFolder != null && root != null && gameFolder.canonicalPath == root.canonicalPath)
            LinuxProgramInstaller.CopyMode.PROGRAM_ONLY else LinuxProgramInstaller.CopyMode.FOLDER
    }

    // -- making the container and the shortcut ---------------------------------------------------------------------------

    private fun isNativeContainer(container: Container): Boolean =
        container.getExtra(WineInfo.NATIVE_ARM64_CONTAINER_KEY) == WineInfo.NATIVE_ARM64_CONTAINER_VALUE

    private fun isNativeProfile(data: org.json.JSONObject): Boolean =
        data.optJSONObject("extraData")?.optString(WineInfo.NATIVE_ARM64_CONTAINER_KEY) == WineInfo.NATIVE_ARM64_CONTAINER_VALUE

    private fun choose(pick: Pick) {
        val context = requireContext().applicationContext
        val game = match
        Telemetry.event("skynet.funnel", "config_chosen",
            "skynet.game.id", game?.game?.id, "skynet.game.version", game?.version?.id,
            "skynet.config.id", when (pick) {
                is Pick.Registry -> pick.config.id
                is Pick.Standard -> pick.mode.configId
                is Pick.StandardLinux -> StandardLinuxContainer.configId(kind)
            })
        phase = Phase.Working("Preparing…")
        Thread {
            val manager = ContainerManager(context)
            val contents = ContentsManager(context).apply { syncContents() }
            val progress = ContainerImporter.Progress { text -> phase = Phase.Working(text) }
            val warnings = mutableListOf<String>()
            var linuxSettings: Map<String, String> = emptyMap()
            val container: Container? = when (pick) {
                is Pick.Registry -> {
                    phase = Phase.Working("Getting the environment…")
                    val result = EnvironmentProvider.ensure(context, manager, contents, pick.config, null, progress)
                    warnings.addAll(result.warnings)
                    linuxSettings = result.linuxSettings
                    result.container
                }
                is Pick.Standard -> {
                    phase = Phase.Working("Making the environment…")
                    StandardContainer.ensure(context, manager, contents, pick.mode)
                        .also { if (it == null) warnings.add("No installed Wine or Proton of this kind. Install one in Settings.") }
                }
                is Pick.StandardLinux -> {
                    phase = Phase.Working("Making the environment…")
                    linuxSettings = StandardLinuxContainer.shortcutSettings(context, kind)
                    StandardLinuxContainer.ensure(context, manager, contents, kind, progress, warnings)
                }
            }
            if (container == null) {
                val why = warnings.joinToString("\n").ifEmpty { "The environment could not be made." }
                ErrorReporter.report("container_create", "ContainerCreate", why)
                phase = Phase.Failed(why)
                return@Thread
            }
            if (nativeArm64 && (!isNativeContainer(container)
                        || !WineInfo.fromIdentifier(context, contents, container.wineVersion).supportsNativeArm64())) {
                phase = Phase.Failed("This environment does not support native Windows ARM64 games. Install a compatible Wine or Proton runtime and choose the ARM64 native environment.")
                return@Thread
            }
            Telemetry.event("skynet.funnel", "container_created", "skynet.game.id", game?.game?.id)
            phase = Phase.Working("Adding the game…")
            val settings = game?.game?.effective(game.version, platform)
            val extras = com.winlator.cmod.linux.GameVersionShortcut.buildExtras(
                linuxSettings, settings?.shortcutExtras(), game?.game, game?.version, (pick as? Pick.Registry)?.config?.id)
            // A game's native preset may have an explicit choice (the game's adapter says which); retain it over the game's
            // generic Windows default. The shortcut remains editable after it has been created.
            if (nativeArm64) {
                for (name in com.skynetemu.app.games.GameAdapters.presetExtrasKept(com.skynetemu.app.routing.ProgramRoutes.WINDOWS, game?.game?.id))
                    container.getExtra(name).takeIf { it.isNotEmpty() }?.let { extras[name] = it }
            }
            val name = ShortcutWriter.freeName(container, game?.game?.name ?: ShortcutWriter.smartName(exe))
            val desktop: File? = if (container.isLinux) {
                addLinuxProgram(context, container, name, game, extras)
            } else {
                if (!ShortcutWriter.ensureExternalStorageMapped(container, exe)) {
                    ErrorReporter.report("add_game", "NoDriveLetter", "No free drive letter")
                    phase = Phase.Failed("No free drive letter for the SD card the game is on.")
                    return@Thread
                }
                ShortcutWriter.write(context, exe, container, name, extras, settings?.args)
            }
            if (desktop == null) {
                if (phase !is Phase.Failed) {
                    ErrorReporter.report("add_game", "ShortcutWrite", "The shortcut could not be written")
                    phase = Phase.Failed("The shortcut could not be written.")
                }
                return@Thread
            }
            Telemetry.event("skynet.funnel", "shortcut_created",
                "skynet.game.id", game?.game?.id, "skynet.game.version", game?.version?.id)
            activity?.runOnUiThread {
                if (isAdded && view != null) viewLifecycleOwner.lifecycleScope.launch {
                    // Not while the app is in the background: Android forbids a change of screens then.
                    viewLifecycleOwner.withResumed { (activity as? MainActivity)?.gameAdded(desktop.path) }
                }
            }
        }.start()
    }
}

@Composable
private fun AddGameScreen(phase: Phase, title: String, exeName: String, onBack: () -> Unit, onRetry: () -> Unit) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(Modifier.widthIn(max = 1000.dp)) {
                Row(verticalAlignment = Alignment.Top) {
                    IconButton(onClick = onBack, modifier = Modifier.size(52.dp)) {
                        Icon(Icons.Outlined.ArrowBack, "Back", modifier = Modifier.size(28.dp))
                    }
                    Column(Modifier.weight(1f).padding(top = 6.dp, end = 12.dp)) {
                        Text("Add $title", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                        Text(exeName, modifier = Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(22.dp))
                when (phase) {
                    is Phase.Loading -> Status("Looking the game up…", null)
                    is Phase.Working -> Status(phase.text, null)
                    is Phase.Failed -> Status(phase.text, onRetry)
                }
            }
        }
    }
}

@Composable
private fun Status(text: String, onRetry: (() -> Unit)?) {
    Column(Modifier.fillMaxWidth().padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (onRetry == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(text, style = MaterialTheme.typography.bodyLarge)
        if (onRetry != null) Button(onClick = onRetry) { Text("Try again") }
    }
}
