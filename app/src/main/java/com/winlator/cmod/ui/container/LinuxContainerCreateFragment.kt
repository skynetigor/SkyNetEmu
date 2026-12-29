package com.winlator.cmod.ui.container

import com.skynetemu.app.platform.AppPlatforms
import com.skynetemu.app.features.HudFeature
import com.skynetemu.app.features.HudInputFeatures
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import com.winlator.cmod.ui.settings.RailEditor
import com.winlator.cmod.ui.settings.SettingText
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.Surface
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import com.winlator.cmod.lsfg.LsfgManager
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.ContainerManager
import com.winlator.cmod.core.GPUInformation
import com.winlator.cmod.box64.Box64Preset
import com.winlator.cmod.box64.Box64PresetManager
import com.winlator.cmod.ui.settings.LinuxDriverPicker
import com.winlator.cmod.ui.settings.LinuxEmulatorBuildPicker
import com.winlator.cmod.ui.settings.rememberLinuxEmulatorBuildPicker
import com.winlator.cmod.ui.settings.SettingGpuDriverType
import com.winlator.cmod.core.GpuDriverType
import com.winlator.cmod.ui.settings.rememberLinuxDriverPicker
import com.winlator.cmod.ui.settings.RendererDriverPicker
import com.winlator.cmod.ui.settings.rememberRendererDriverPicker
import com.winlator.cmod.linux.LinuxDriverManager
import com.winlator.cmod.fexcore.FEXCorePreset
import com.winlator.cmod.fexcore.FEXCorePresetManager
import com.winlator.cmod.linux.LinuxEmulator
import com.winlator.cmod.linux.LinuxEmulatorSetup
import com.winlator.cmod.linux.LinuxFex
import com.winlator.cmod.linux.LinuxRootfs
import com.winlator.cmod.linux.LinuxRuntime
import com.winlator.cmod.linux.LinuxRuntimeCatalog
import com.winlator.cmod.linux.LinuxRuntimeInstallTask
import com.winlator.cmod.linux.LinuxRuntimeInstaller
import com.winlator.cmod.linux.LinuxSession
import com.winlator.cmod.contentdialog.GraphicsDriverConfigDialog
import com.winlator.cmod.linux.LinuxBionicSession
import com.winlator.cmod.steam.SteamContainer
import com.winlator.cmod.ui.settings.CpuSelectorRow
import com.winlator.cmod.ui.settings.EditorCategory
import com.winlator.cmod.ui.settings.GroupedSettings
import com.winlator.cmod.ui.settings.EnvironmentVariablesEditor
import com.winlator.cmod.ui.settings.SettingMappedChoice
import com.winlator.cmod.ui.settings.SettingToggle
import com.winlator.cmod.ui.settings.SettingsCard
import com.winlator.cmod.ui.settings.SettingsDivider
import com.winlator.cmod.ui.theme.WinZTheme
import org.json.JSONObject
import java.util.Locale

/** Creates (or edits) a Linux container; its runtime is picked from the ones installed in Components. */
class LinuxContainerCreateFragment : Fragment() {
    companion object {
        private const val ARG_EDIT_CONTAINER_ID = "edit_container_id"
        private const val ARG_STEAM = "steam"
        private const val ARG_NEW_DESKTOP = "new_desktop"

        @JvmStatic
        fun forEdit(containerId: Int): LinuxContainerCreateFragment = LinuxContainerCreateFragment().apply {
            arguments = Bundle().apply { putInt(ARG_EDIT_CONTAINER_ID, containerId) }
        }

        /**
         * A new Linux desktop: a Linux environment of the user's own (apart from the shared one Steam and the Linux games use), with
         * its own runtime, emulator and graphics, chosen on this screen.
         */
        @JvmStatic
        fun forNewDesktop(): LinuxContainerCreateFragment = LinuxContainerCreateFragment().apply {
            arguments = Bundle().apply { putBoolean(ARG_NEW_DESKTOP, true) }
        }

        /** The settings of the app's Steam container (see [SteamContainer]): its components to download, then its container settings. */
        @JvmStatic
        fun forSteam(): LinuxContainerCreateFragment = LinuxContainerCreateFragment().apply {
            arguments = Bundle().apply { putBoolean(ARG_STEAM, true) }
        }
    }

    /** Bumped when the screen comes back (e.g. from Components) so the runtime list is read again. */
    private val refreshTick = mutableIntStateOf(0)
    private val install = RuntimeInstallUi()

    private val installListener = object : LinuxRuntimeInstallTask.Listener {
        override fun onProgress(id: String, phase: LinuxRuntimeInstaller.Phase, percent: Int) {
            install.running = true
            install.currentId = id
            install.phase = phase
            install.percent = percent
        }

        override fun onFinished(id: String, error: String?) {
            install.running = false
            install.currentId = ""
            install.error = error?.takeUnless { it == LinuxRuntimeInstaller.CANCELLED }
            install.succeeded = error == null
            install.finishedTick++
        }
    }

    override fun onResume() {
        super.onResume()
        refreshTick.intValue++
        LinuxRuntimeInstallTask.setListener(installListener)
    }

    override fun onPause() {
        LinuxRuntimeInstallTask.setListener(null)
        super.onPause()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = ComposeView(requireContext()).apply {
        val editId = arguments?.getInt(ARG_EDIT_CONTAINER_ID, -1)?.takeIf { it > 0 }
        val steam = arguments?.getBoolean(ARG_STEAM, false) == true
        val newDesktop = arguments?.getBoolean(ARG_NEW_DESKTOP, false) == true
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            WinZTheme {
                LinuxContainerEditor(
                    editId = editId,
                    steam = steam,
                    newDesktop = newDesktop,
                    refreshTick = refreshTick.intValue,
                    install = install,
                    onBack = { parentFragmentManager.popBackStack() },
                    onDone = { parentFragmentManager.popBackStack() }
                )
            }
        }
    }
}

/** What the runtime download started from this screen is doing; the install itself lives in [LinuxRuntimeInstallTask]. */
private class RuntimeInstallUi {
    var running by mutableStateOf(false)
    /** The id of the package being installed (a Steam download installs several one after another). */
    var currentId by mutableStateOf("")
    var phase by mutableStateOf(LinuxRuntimeInstaller.Phase.DOWNLOAD)
    var percent by mutableIntStateOf(0)
    var error by mutableStateOf<String?>(null)
    var succeeded by mutableStateOf(false)
    var finishedTick by mutableIntStateOf(0)
}

private val FPS_LABELS = listOf("Off", "30 FPS", "60 FPS", "90 FPS", "120 FPS")
private val HUD_LABELS = linkedMapOf("0" to "Off", "2" to "Modern")

/** What the Steam settings screen adds to the container editor. */
private class SteamScreen(
    val defaults: SteamContainer.Defaults,
    /** The container exists (so every component is installed): the settings can be changed. */
    val ready: Boolean,
    /** The card above the settings: what is to be downloaded, and how far it is. */
    val header: @Composable () -> Unit
)

@Composable
private fun LinuxContainerEditor(
    editId: Int?,
    steam: Boolean,
    newDesktop: Boolean,
    refreshTick: Int,
    install: RuntimeInstallUi,
    onBack: () -> Unit,
    onDone: () -> Unit
) {
    val context = LocalContext.current
    val manager = remember { ContainerManager(context) }
    if (steam || (editId == null && !newDesktop)) {
        SteamSettingsScreen(manager, refreshTick, install, onBack, onDone)
        return
    }
    val editing = remember { editId?.let { manager.getContainerById(it) } }
    LinuxContainerEditorBody(editing, null, manager, refreshTick, install, onBack, onDone)
}

/**
 * The Steam settings: the container's own settings, greyed out until the components Steam needs are installed. At the top, a card
 * says what is to be downloaded and does it; when the last package is in, the container appears (see [SteamContainers.ensure])
 * and the settings below become the container's.
 */
@Composable
private fun SteamSettingsScreen(
    manager: ContainerManager,
    refreshTick: Int,
    install: RuntimeInstallUi,
    onBack: () -> Unit,
    onDone: () -> Unit
) {
    val context = LocalContext.current
    val defaults = remember { SteamContainer.defaults(context, false) }
    var container by remember { mutableStateOf(AppPlatforms.steam().containers().ensure(context, manager)) }
    var plan by remember { mutableStateOf<SteamContainer.Plan?>(null) }
    var planTick by remember { mutableIntStateOf(0) }

    // What is still to be downloaded: the catalogs are read off the main thread, again after a download ended or on "try again".
    // With the container there already, what is left is FEX and the root filesystem for 32-bit games.
    LaunchedEffect(container == null, refreshTick, install.finishedTick, planTick) {
        plan = null
        plan = withContext(Dispatchers.IO) { SteamContainer.plan(context) }
    }
    // The container appears when the last component is in.
    LaunchedEffect(install.finishedTick) {
        if (install.finishedTick > 0 && container == null) container = AppPlatforms.steam().containers().ensure(context, manager)
    }

    val header: @Composable () -> Unit = {
        SteamComponentsCard(
            plan = plan, install = install, container = container,
            onRetry = { planTick++ },
            onDownload = {
                val current = plan
                if (current != null && current.error == null && current.install.isNotEmpty() && LinuxRuntimeInstallTask.runningId() == null) {
                    install.error = null
                    install.running = true
                    install.percent = 0
                    install.phase = LinuxRuntimeInstaller.Phase.DOWNLOAD
                    LinuxRuntimeInstallTask.startAll(context, current.install)
                }
            }
        )
    }
    key(container?.id) {
        LinuxContainerEditorBody(
            container,
            SteamScreen(defaults, container != null, header),
            manager, refreshTick, install, onBack, onDone
        )
    }
}

@Composable
private fun SteamComponentsCard(
    plan: SteamContainer.Plan?,
    install: RuntimeInstallUi,
    container: Container?,
    onRetry: () -> Unit,
    onDownload: () -> Unit
) {
    val context = LocalContext.current
    SettingsCard {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (container != null) {
                val games = remember(container.id, install.finishedTick) { SteamContainer.gameCount(container) }
                Text("Steam is ready", style = MaterialTheme.typography.titleSmall)
                Text(
                    if (games == 0) "Open the Steam shortcut in the library to sign in; the games you install there get shortcuts of their own."
                    else if (games == 1) "1 game is installed in Steam." else "$games games are installed in Steam.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                // What is still missing is FEX and the root filesystem: without them a 32-bit game (Tomb Raider, 2013) cannot start.
                if (plan == null || plan.error != null || plan.install.isEmpty()) return@Column
                Text("32-bit games", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Games with 32-bit code (Tomb Raider, 2013) run on FEX with an x86-64 root filesystem. Download them to play those games.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            else {
                Text("Steam needs a few components", style = MaterialTheme.typography.titleSmall)
                Text(
                    "The Linux runtime, Box64 (it runs the games' x86-64 code), the Turnip graphics driver, and FEX with a root filesystem " +
                        "for 32-bit games. The settings below are Steam's own; they can be changed once everything is installed.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (plan == null) {
                Text("Checking what has to be downloaded…")
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                return@Column
            }
            if (plan.error != null) {
                Text(plan.error, color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = onRetry) { Text("Try again") }
                return@Column
            }
            val installed = remember(install.finishedTick, install.currentId, install.running) {
                plan.install.filter { entryInstalled(context, it) }.map { it.id }.toSet()
            }
            plan.install.forEach { entry ->
                val state = when {
                    entry.id in installed -> "installed"
                    install.running && install.currentId == entry.id -> when (install.phase) {
                        LinuxRuntimeInstaller.Phase.DOWNLOAD -> "downloading ${install.percent}%"
                        LinuxRuntimeInstaller.Phase.VERIFY -> "checking ${install.percent}%"
                        LinuxRuntimeInstaller.Phase.EXTRACT -> "unpacking ${install.percent}%"
                    }
                    install.running -> "waiting"
                    else -> formatMegabytes(entry.size)
                }
                Text("${entry.name} · $state")
                if (install.running && install.currentId == entry.id) {
                    LinearProgressIndicator(progress = { install.percent / 100f }, modifier = Modifier.fillMaxWidth())
                }
            }
            val free = context.filesDir.usableSpace
            val notEnoughSpace = plan.space > 0 && free < plan.space
            if (notEnoughSpace) {
                Text(
                    "Not enough free space: needs about ${formatMegabytes(plan.space)}, ${formatMegabytes(free)} free.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            install.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (install.running) {
                OutlinedButton(onClick = { LinuxRuntimeInstallTask.cancel() }) { Text("Cancel") }
            } else {
                Button(onClick = onDownload, enabled = plan.install.isNotEmpty() && !notEnoughSpace) {
                    Text("Download (${formatMegabytes(plan.download)})")
                }
            }
        }
    }
}

private fun entryInstalled(context: android.content.Context, entry: LinuxRuntimeCatalog.Entry): Boolean = when (entry.kind) {
    com.winlator.cmod.linux.LinuxPackages.KIND_RUNTIME -> LinuxRuntime.isInstalled(context, entry.id)
    com.winlator.cmod.linux.LinuxPackages.KIND_EMULATOR -> LinuxEmulator.isInstalled(context, entry.id)
    com.winlator.cmod.linux.LinuxPackages.KIND_DRIVER -> LinuxDriverManager.isInstalled(context, entry.id)
    com.winlator.cmod.linux.LinuxPackages.KIND_ROOTFS -> com.winlator.cmod.linux.LinuxRootfs.isInstalled(context, entry.id)
    else -> false
}

@Composable
private fun LinuxContainerEditorBody(
    editing: Container?,
    steam: SteamScreen?,
    manager: ContainerManager,
    refreshTick: Int,
    install: RuntimeInstallUi,
    onBack: () -> Unit,
    onDone: () -> Unit
) {
    val context = LocalContext.current
    val cores = remember { Runtime.getRuntime().availableProcessors().coerceIn(1, 32) }

    // A new Linux container is a desktop of its own: it must not look like the shared one, which is named "Linux".
    var name by remember { mutableStateOf(editing?.name ?: "Linux-${manager.nextContainerId}") }
    var screenSize by remember { mutableStateOf(editing?.screenSize ?: Container.DEFAULT_SCREEN_SIZE) }
    var chosenRuntimeId by remember { mutableStateOf(editing?.let { LinuxRuntime.resolve(context, it)?.id } ?: "") }
    var driverId by remember { mutableStateOf(editing?.getExtra(LinuxDriverManager.EXTRA_DRIVER) ?: steam?.defaults?.driver ?: "") }
    // A GPU without a Turnip driver: Linux programs run on bionic, with the phone's own Vulkan driver or the catalog's for it (RADV, PanVK).
    val gpuSystem = remember { GpuDriverType.forDevice(context) == GpuDriverType.SYSTEM }
    val systemOnly = remember { com.winlator.cmod.contents.RendererDriverCatalog.systemOnly(context) }
    var rendererDriverId by remember {
        // On bionic this picks the game's Turnip driver alone (the screen renderer chooses its own at launch): show the game's.
        val gameTurnip = editing?.takeIf { it.getExtra(LinuxBionicSession.EXTRA) == "1" }
            ?.let { GraphicsDriverConfigDialog.parseGraphicsDriverConfig(it.graphicsDriverConfig)["version"].orEmpty() }.orEmpty()
        mutableStateOf(
            if (systemOnly) "system"
            else if (gameTurnip.equals("System", ignoreCase = true)) "system"
            else if (gpuSystem) com.winlator.cmod.ui.settings.shownDriverVersion(context, gameTurnip.ifEmpty { "auto" })
            else gameTurnip.ifEmpty { editing?.rendererDriverId ?: "auto" })
    }
    val rendererDriverPicker = rememberRendererDriverPicker(rendererDriverId, forRenderer = !gpuSystem) { rendererDriverId = it }
    var emulator by remember { mutableStateOf(editing?.let { LinuxEmulator.choice(it) } ?: if (steam != null) LinuxEmulator.BOX64 else LinuxEmulator.NONE) }
    var emulatorId by remember { mutableStateOf(editing?.getExtra(LinuxEmulator.EXTRA_ID) ?: steam?.defaults?.emulator ?: "") }
    var emulatorPreset by remember {
        mutableStateOf(
            editing?.getExtra(LinuxEmulator.EXTRA_PRESET)?.takeIf { it.isNotEmpty() }
                ?: steam?.defaults?.emulatorPreset ?: Box64Preset.COMPATIBILITY
        )
    }
    // FEX only: the root filesystem it runs in, its own preset, and whether the guest's Vulkan/OpenGL go to the runtime's.
    var rootfsId by remember { mutableStateOf(editing?.getExtra(LinuxEmulator.EXTRA_ROOTFS) ?: "") }
    var cross86Preset by remember { mutableStateOf(com.winlator.cmod.linux.Cross86Presets.valid(editing?.getExtra(LinuxEmulator.EXTRA_CROSS86_PRESET))) }
    var fexPreset by remember {
        mutableStateOf(editing?.getExtra(LinuxEmulator.EXTRA_FEX_PRESET)?.takeIf { it.isNotEmpty() }?.let { if (it == FEXCorePreset.INTERMEDIATE && editing?.getExtra(LinuxFex.EXTRA_PRESET_VERSION) != "2") FEXCorePreset.PERFORMANCE else it } ?: FEXCorePreset.PERFORMANCE)
    }
    // Input: a finger acts where it touches, a button opens the keyboard, and a tap on a text field opens it by itself.
    var touchMode by remember { mutableStateOf(editing?.let { com.winlator.cmod.linux.LinuxTouchMode.resolve(it, null, null) } ?: "native") }
    var keyboardButton by remember { mutableStateOf(editing?.getExtra(LinuxSession.EXTRA_KEYBOARD_BUTTON) != "0") }
    var autoKeyboard by remember { mutableStateOf(editing?.getExtra(LinuxSession.EXTRA_AUTO_KEYBOARD) != "0") }
    var fexThunks by remember { mutableStateOf(editing?.getExtra(LinuxEmulator.EXTRA_FEX_THUNKS) != "0") }
    var tuSysmem by remember { mutableStateOf(editing?.getExtra(LinuxEmulatorSetup.EXTRA_TU_SYSMEM) == "1") }
    var isolateGameGpu by remember { mutableStateOf(editing?.getExtra(LinuxEmulatorSetup.EXTRA_ISOLATE_GAME_GPU) == "1") }
    // glibc or bionic for the games Steam starts (bionic needs no PRoot, so choosing it sets that too). Any other program is always run without PRoot, on bionic where it can.
    var bionic by remember { mutableStateOf(gpuSystem || (editing != null && LinuxBionicSession.enabled(editing))) }
    var fexGl32 by remember { mutableStateOf(editing?.getExtra(LinuxFex.EXTRA_GL_32) != "0") }
    var glVendor by remember { mutableStateOf(editing?.getExtra(LinuxFex.EXTRA_GL_VENDOR)?.ifEmpty { null } ?: "nvidia") }
    var glDriver by remember {
        // OpenGL 4.6 on the Adreno through Zink (over Turnip) works; new containers use it, and one without a choice keeps llvmpipe.
        mutableStateOf(
            if (editing == null) steam?.defaults?.glDriver ?: "zink"
            else if (editing.getExtra(LinuxSession.EXTRA_GL_DRIVER) == "zink") "zink" else "software"
        )
    }
    var softwareOutput by remember {
        // New containers start with native (dma-buf) output; the CPU copy halves GPU load.
        mutableStateOf(editing != null && editing.getExtra(LinuxSession.EXTRA_VULKAN_PRESENT) != "native")
    }
    val cpuSelected = remember {
        mutableStateListOf<Boolean>().apply {
            val saved = editing?.getCPUList()?.split(",")?.mapNotNull { it.trim().toIntOrNull() }?.toSet()
            for (i in 0 until cores) add(saved == null || saved.isEmpty() || i in saved)
        }
    }
    var fpsIndex by remember { mutableStateOf(editing?.getExtra("graphicsFpsPreset")?.toIntOrNull()?.coerceIn(0, 4) ?: 0) }
    var hudMode by remember {
        mutableStateOf(
            editing?.getExtra(HudFeature.EXTRA_MODE)?.toIntOrNull()?.let(HudInputFeatures::normalizeHudMode)
                ?: if (editing?.isShowFPS == true) 2 else 0
        )
    }
    // Scaled to fit the window with the proportions kept; unchecked, the screen is drawn 1:1 in the middle.
    // The Steam container scales a game's window by default (see XServerDisplayActivity): a container that has no value yet shows it on.
    val steamScaling = editing != null && AppPlatforms.steam().containers().isManaged(editing) && editing.getExtra("scaleGameWindow").isEmpty()
    var stretched by remember { mutableStateOf(steamScaling || (editing?.isFullscreenStretched ?: true)) }
    var scaleWindow by remember { mutableStateOf(steamScaling || editing?.getExtra("scaleGameWindow") == "1") }
    var upscaler by remember {
        mutableStateOf(com.skynetemu.app.features.UpscalerFeatures.effectiveMode(editing?.getExtra("graphicsFilterMode"))?.takeIf { m -> UPSCALER_MODES.any { it.first == m } } ?: "0")
    }
    var envVars by remember {
        mutableStateOf(editing?.envVars?.takeIf { it != Container.DEFAULT_ENV_VARS } ?: "")
    }
    var creating by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    // True from "Create" until the runtime download it started has finished.
    var waitingForRuntime by remember { mutableStateOf(false) }
    // The runtime that will be downloaded, once the catalog has been read.
    var offered by remember { mutableStateOf<LinuxRuntimeCatalog.Entry?>(null) }

    val runtimes = remember(refreshTick, install.finishedTick) { LinuxRuntime.listInstalled(context) }
    val linuxDriverPicker = rememberLinuxDriverPicker(driverId) { driverId = it }
    var boxInstallTick by remember { mutableIntStateOf(0) }
    val boxBuilds = remember(refreshTick, boxInstallTick) { LinuxEmulator.list(context, LinuxEmulator.BOX64) }
    // Read again when FEX has been downloaded from this screen.
    var fexInstallTick by remember { mutableIntStateOf(0) }
    val fexBuilds = remember(refreshTick, fexInstallTick) { LinuxEmulator.list(context, LinuxEmulator.FEX) }
    var crossInstallTick by remember { mutableIntStateOf(0) }
    val crossBuilds = remember(refreshTick, crossInstallTick) { LinuxEmulator.list(context, LinuxEmulator.CROSS86) }
    val rootfsList = remember(refreshTick, fexInstallTick, crossInstallTick) { LinuxRootfs.list(context) }
    val buildsOf: (String) -> List<LinuxEmulator.Installed> = { choice ->
        when (choice) { LinuxEmulator.FEX -> fexBuilds; LinuxEmulator.CROSS86 -> crossBuilds; else -> boxBuilds }
    }
    // The build dropdown also offers the builds of the catalog that are not installed: choosing one downloads it and selects it.
    val emulatorPicker = rememberLinuxEmulatorBuildPicker(
        emulator,
        buildsOf(emulator).let { builds -> builds.firstOrNull { it.id == emulatorId }?.id ?: builds.firstOrNull()?.id ?: emulatorId },
        false,
        fexInstallTick + boxInstallTick + crossInstallTick + refreshTick
    ) { id ->
        emulatorId = id
        when (emulator) {
            LinuxEmulator.FEX -> fexInstallTick++
            LinuxEmulator.CROSS86 -> crossInstallTick++
            else -> boxInstallTick++
        }
    }
    val boxPresets = remember { Box64PresetManager.getPresets("box64", context).associateTo(LinkedHashMap<String, String>()) { it.id to it.name } }
    val fexPresets = remember { FEXCorePresetManager.getPresets(context).associateTo(LinkedHashMap<String, String>()) { it.id to it.name } }
    // Until the user picks one, the first installed runtime is used.
    val selected = runtimes.firstOrNull { it.id == chosenRuntimeId } ?: runtimes.firstOrNull()
    val sizeValid = isValidScreenSize(screenSize.trim())
    val needsDownload = steam == null && editing == null && selected == null
    val freeBytes = context.filesDir.usableSpace
    val neededBytes = offered?.let { LinuxRuntimeInstaller.requiredBytes(it) } ?: 0L
    val notEnoughSpace = needsDownload && offered != null && offered!!.size > 0 && freeBytes < neededBytes
    val busy = creating || install.running || waitingForRuntime || linuxDriverPicker.installing.isNotEmpty() || rendererDriverPicker.installing.isNotEmpty()
    val canSave = if (steam != null) editing != null && !busy else name.isNotBlank() && sizeValid && !busy && !notEnoughSpace

    LaunchedEffect(needsDownload) {
        if (needsDownload && offered == null) {
            val main = Handler(Looper.getMainLooper())
            Thread {
                val first = LinuxRuntimeCatalog.fetch()?.firstOrNull()
                main.post { offered = first }
            }.start()
        }
    }

    /** Writes everything the editor shows into the container (the caller saves it). */
    fun apply(container: Container) {
        if (steam == null) {
            container.setName(name.trim())
            container.setScreenSize(screenSize.trim())
        }
        if (selected != null) container.setLinuxRuntime(selected.id)
        container.setEnvVars(envVars.trim())
        container.setCPUList(
            if (cpuSelected.all { it }) null
            else cpuSelected.indices.filter { cpuSelected[it] }.joinToString(",")
        )
        container.setFullscreenStretched(stretched)
        // Off is written as 0 for the Steam container: no value there means "on".
        container.putExtra("scaleGameWindow", if (scaleWindow) "1" else if (AppPlatforms.steam().containers().isManaged(container)) "0" else "")
        container.putExtra(LinuxDriverManager.EXTRA_DRIVER, driverId)
        container.setRendererDriverId(if (bionic) "auto" else rendererDriverId)
        val gameDriver = GraphicsDriverConfigDialog.parseGraphicsDriverConfig(container.graphicsDriverConfig)["version"].orEmpty().ifEmpty { "auto" }
        if (bionic && !(rendererDriverId.equals("auto", ignoreCase = true) && gameDriver.equals("auto", ignoreCase = true))) {
            // The game's Turnip driver is the "version" of the graphics driver config; the renderer's is chosen at launch. Going back to Auto
            // is written too, else the driver chosen earlier would stay.
            val config = GraphicsDriverConfigDialog.parseGraphicsDriverConfig(
                container.graphicsDriverConfig.ifBlank { Container.DEFAULT_GRAPHICSDRIVERCONFIG })
            config["version"] = if (rendererDriverId.equals("system", ignoreCase = true)) "System" else rendererDriverId
            container.graphicsDriverConfig = GraphicsDriverConfigDialog.toGraphicsDriverConfig(config)
        }
        container.putExtra(LinuxSession.EXTRA_VULKAN_PRESENT, if (softwareOutput) "sw" else "native")
        container.putExtra(LinuxSession.EXTRA_GL_DRIVER, glDriver)
        container.putExtra(LinuxEmulator.EXTRA_EMULATOR, emulator)
        // Until the user picks a build, the first installed one is used.
        val builds = buildsOf(emulator)
        container.putExtra(LinuxEmulator.EXTRA_ID, if (emulator == LinuxEmulator.NONE) "" else (builds.firstOrNull { it.id == emulatorId } ?: builds.firstOrNull())?.id ?: "")
        container.putExtra(LinuxEmulator.EXTRA_PRESET, emulatorPreset)
        // Until the user picks one, the first installed root filesystem is used.
        container.putExtra(LinuxEmulator.EXTRA_ROOTFS, if (emulator == LinuxEmulator.FEX || emulator == LinuxEmulator.CROSS86) (rootfsList.firstOrNull { it.id == rootfsId } ?: rootfsList.firstOrNull())?.id ?: "" else "")
        container.putExtra(LinuxEmulator.EXTRA_FEX_PRESET, fexPreset)
        container.putExtra(LinuxEmulator.EXTRA_CROSS86_PRESET, if (emulator == LinuxEmulator.CROSS86) cross86Preset else "")
        container.putExtra(LinuxFex.EXTRA_PRESET_VERSION, "2")
        container.putExtra(LinuxEmulator.EXTRA_FEX_THUNKS, if (fexThunks) "1" else "0")
        container.putExtra(LinuxEmulatorSetup.EXTRA_TU_SYSMEM, if (tuSysmem) "1" else "")
        container.putExtra(LinuxEmulatorSetup.EXTRA_ISOLATE_GAME_GPU, if (isolateGameGpu) "1" else "0")
        container.putExtra(LinuxSession.EXTRA_NO_PROOT, if (bionic) "1" else "0")
        container.putExtra(LinuxBionicSession.EXTRA, if (bionic) "1" else "0")
        container.putExtra(LinuxFex.EXTRA_GL_32, if (fexGl32) "1" else "0")
        container.putExtra(LinuxFex.EXTRA_GL_VENDOR, glVendor)
        container.putExtra(LinuxSession.EXTRA_TOUCHSCREEN, if (touchMode == "native") "1" else "0")
        container.putExtra("linuxTouchMode", touchMode)
        container.putExtra(LinuxSession.EXTRA_KEYBOARD_BUTTON, if (keyboardButton) "1" else "0")
        container.putExtra(LinuxSession.EXTRA_AUTO_KEYBOARD, if (autoKeyboard) "1" else "0")
        container.putExtra("graphicsFpsPreset", fpsIndex.toString())
        container.putExtra(HudFeature.EXTRA_MODE, hudMode.toString())
        container.putExtra("graphicsFilterMode", upscaler)
    }

    fun save() {
        if (editing != null) {
            apply(editing)
            editing.saveData()
            onDone()
            return
        }
        if (selected == null) {
            // No runtime yet: download it first; the container is created when that finishes.
            error = null
            install.error = null
            waitingForRuntime = true
            if (LinuxRuntimeInstallTask.runningId() == null) {
                val entry = offered
                if (entry == null) {
                    waitingForRuntime = false
                    error = "Could not read the runtime catalog. Check the connection and try again."
                } else {
                    install.running = true
                    install.phase = LinuxRuntimeInstaller.Phase.DOWNLOAD
                    install.percent = 0
                    LinuxRuntimeInstallTask.start(context, entry)
                }
            } else {
                install.running = true
            }
            return
        }
        creating = true
        val data = JSONObject().apply {
            put("name", name.trim())
            put("screenSize", screenSize.trim())
            put("linuxRuntime", selected.id)
            put("envVars", "")
            // Only a desktop is made here: without the flag the manager would hand back the shared Linux container.
            put("extraData", JSONObject().put(com.winlator.cmod.linux.SharedLinuxContainers.EXTRA_USER_DESKTOP, "1"))
        }
        manager.createLinuxContainerAsync(data) { created ->
            creating = false
            if (created != null) {
                apply(created)
                created.saveData()
                onDone()
            } else error = "Could not create the container"
        }
    }

    LaunchedEffect(install.finishedTick) {
        if (waitingForRuntime && install.finishedTick > 0) {
            waitingForRuntime = false
            if (install.succeeded && selected != null) save()
        }
    }

    // The settings, grouped. A wide screen lists the groups beside the page of the chosen one; a narrow screen stacks them
    // as sections that open and close. Both show the same pages, each with a line that says how it is set, and a group that
    // needs the user's attention (a missing runtime or build, a bad screen size) is the one that opens first.
    val noRuntime = selected == null && !install.running
    val emulatorProblem = (emulator == LinuxEmulator.BOX64 && boxBuilds.isEmpty()) ||
        (emulator == LinuxEmulator.FEX && (fexBuilds.isEmpty() || rootfsList.isEmpty())) ||
        (emulator == LinuxEmulator.CROSS86 && (crossBuilds.isEmpty() || rootfsList.isEmpty()))
    val activeBuild = buildsOf(emulator).let { builds -> builds.firstOrNull { it.id == emulatorId } ?: builds.firstOrNull() }
    val emulatorSummary = when (emulator) {
        LinuxEmulator.BOX64 -> "Box64 · ${activeBuild?.version?.ifEmpty { null } ?: activeBuild?.name ?: "not installed"} · ${boxPresets[emulatorPreset] ?: emulatorPreset}"
        LinuxEmulator.FEX -> "FEX · ${activeBuild?.version?.ifEmpty { null } ?: activeBuild?.name ?: "not installed"} · ${fexPresets[fexPreset] ?: fexPreset}"
        LinuxEmulator.CROSS86 -> "Cross86 · ${activeBuild?.version?.ifEmpty { null } ?: activeBuild?.name ?: "not installed"}"
        else -> "None (ARM64 programs only)"
    }
    val frameGenerationSummary = editing?.let { container ->
        val multiplier = LsfgManager.getMultiplier(container)
        if (!LsfgManager.isContainerLayerEnabled(container)) "Not loaded"
        else if (multiplier >= 2) "${multiplier}x" + (if (LsfgManager.ENGINE_ZEROFG == LsfgManager.getContainerEngine(container)) " · ZeroFG" else "")
        else "Off"
    } ?: "Off"
    val envCount = envVars.trim().split(Regex("\\s+")).count { it.isNotEmpty() }

    val categories = listOfNotNull(
        if (steam != null) null else EditorCategory("general", "General", name.ifBlank { "Unnamed" }, name.isBlank()) {
            SettingsCard { SettingText("Name", name) { name = it } }
        },
        EditorCategory(
            "runtime", "Runtime",
            selected?.name ?: if (install.running) "Installing…" else "Not installed", noRuntime
        ) {
            SettingsCard {
                if (install.running) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val label = when (install.phase) {
                            LinuxRuntimeInstaller.Phase.DOWNLOAD -> "Downloading"
                            LinuxRuntimeInstaller.Phase.VERIFY -> "Verifying"
                            LinuxRuntimeInstaller.Phase.EXTRACT -> "Unpacking"
                        }
                        Text("Linux runtime: $label… ${install.percent}%")
                        LinearProgressIndicator(
                            progress = { install.percent / 100f },
                            modifier = Modifier.fillMaxWidth()
                        )
                        TextButton(onClick = { LinuxRuntimeInstallTask.cancel() }) { Text("Cancel") }
                    }
                } else if (selected == null) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (editing == null) {
                            val size = offered?.size?.takeIf { it > 0 }?.let { formatMegabytes(it) } ?: "about 790 MB"
                            Text(
                                "No Linux runtime is installed. Creating the container will download it first ($size).",
                                color = if (notEnoughSpace) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                            )
                            if (notEnoughSpace) {
                                Text(
                                    "Not enough free space: needs about ${formatMegabytes(neededBytes)}, " +
                                        "${formatMegabytes(freeBytes)} free.",
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        } else {
                            Text("This container's runtime is not installed. Download it in Components.")
                        }
                    }
                } else {
                    SettingMappedChoice(
                        "Runtime",
                        selected.id,
                        runtimes.associateTo(LinkedHashMap<String, String>()) { it.id to it.name }
                    ) { chosenRuntimeId = it }
                }
                if (gpuSystem) {
                    SettingGpuDriverType()
                    Text("On this GPU Linux programs run on Android's own libraries (bionic)" +
                        (if (systemOnly) " on the phone's Vulkan driver. " else ". ") +
                        "The Steam client itself still runs on the glibc runtime.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                }
                if (!gpuSystem) {
                    SettingsDivider()
                    SettingToggle("Use bionic (Android's own libraries) instead of glibc for the games Steam starts (experimental)", bionic) { bionic = it }
                }
            }
        },
        EditorCategory("emulation", "x86 emulation (Box64 / FEX / Cross86)", emulatorSummary, emulatorProblem) {
            SettingsCard {
                SettingMappedChoice(
                    "x86 emulator",
                    emulator,
                    linkedMapOf(LinuxEmulator.NONE to "None (ARM64 programs only)", LinuxEmulator.BOX64 to "Box64", LinuxEmulator.FEX to "FEX", LinuxEmulator.CROSS86 to "Cross86 (experimental)")
                ) { emulator = it }
                if (emulator == LinuxEmulator.BOX64) {
                    SettingsDivider()
                    LinuxEmulatorBuildPicker(
                        "Box64 build",
                        boxBuilds.firstOrNull { it.id == emulatorId }?.id ?: boxBuilds.firstOrNull()?.id ?: emulatorId,
                        emulatorPicker
                    ) { emulatorId = it }
                    if (boxBuilds.isEmpty()) {
                        Text(
                            "No Box64 build is installed. Choose one above to download it.",
                            modifier = Modifier.padding(14.dp),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    SettingsDivider()
                    SettingMappedChoice("Box64 preset", emulatorPreset, boxPresets) { emulatorPreset = it }
                }
                if (emulator == LinuxEmulator.CROSS86) {
                    SettingsDivider()
                    if (crossBuilds.isEmpty() || rootfsList.isEmpty()) {
                        // Cross86 runs in the same x86-64 root filesystem as FEX: one button downloads whatever is missing.
                        FexDownloadPrompt(emulator = LinuxEmulator.CROSS86, onInstalled = { crossInstallTick++ })
                    }
                    if (crossBuilds.isNotEmpty()) {
                        LinuxEmulatorBuildPicker(
                            "Cross86 build",
                            crossBuilds.firstOrNull { it.id == emulatorId }?.id ?: crossBuilds.first().id,
                            emulatorPicker
                        ) { emulatorId = it }
                        SettingsDivider()
                        SettingMappedChoice("Cross86 preset", cross86Preset, LinkedHashMap(com.winlator.cmod.linux.Cross86Presets.CHOICES)) { cross86Preset = it }
                    }
                    if (rootfsList.isNotEmpty()) {
                        SettingsDivider()
                        val shownRootfs = rootfsList.firstOrNull { it.id == rootfsId } ?: rootfsList.first()
                        SettingMappedChoice(
                            "x86-64 root filesystem",
                            shownRootfs.id,
                            rootfsList.associateTo(LinkedHashMap<String, String>()) { it.id to it.name }
                        ) { rootfsId = it }
                    }
                }
                if (emulator == LinuxEmulator.FEX) {
                    SettingsDivider()
                    if (fexBuilds.isEmpty()) {
                        // FEX comes with the root filesystem it runs in: one button downloads whatever is missing.
                        FexDownloadPrompt(onInstalled = { fexInstallTick++ })
                    } else {
                        LinuxEmulatorBuildPicker(
                            "FEX build",
                            fexBuilds.firstOrNull { it.id == emulatorId }?.id ?: fexBuilds.first().id,
                            emulatorPicker
                        ) { emulatorId = it }
                    }
                    SettingsDivider()
                    if (rootfsList.isEmpty()) {
                        // FEX runs programs in an x86-64 userland of its own; without one it cannot start. With no FEX build either,
                        // the prompt above already offers both.
                        if (fexBuilds.isNotEmpty()) FexDownloadPrompt(onInstalled = { fexInstallTick++ })
                    } else {
                        val shownRootfs = rootfsList.firstOrNull { it.id == rootfsId } ?: rootfsList.first()
                        SettingMappedChoice(
                            "x86-64 root filesystem",
                            shownRootfs.id,
                            rootfsList.associateTo(LinkedHashMap<String, String>()) { it.id to it.name }
                        ) { rootfsId = it }
                    }
                    SettingsDivider()
                    SettingMappedChoice("FEX preset", fexPreset, fexPresets) { fexPreset = it }
                    SettingsDivider()
                    SettingToggle("Use the runtime's Vulkan (FEX thunk)", fexThunks) { fexThunks = it }
                    SettingsDivider()
                    SettingToggle("32-bit games on the GPU (OpenGL thunk)", fexGl32) { fexGl32 = it }
                    SettingsDivider()
                    SettingMappedChoice(
                        "GPU a 32-bit game is told it has",
                        glVendor,
                        linkedMapOf("nvidia" to "NVIDIA", "amd" to "AMD", "mesa" to "As it is (Mesa / zink)")
                    ) { glVendor = it }
                }
            }
        },
        EditorCategory(
            "graphics", "Graphics",
            screenSize.trim() + " · " + (if (softwareOutput) "CPU copy" else "native output") +
                (if (stretched) " · fit" else "") + (UPSCALER_MODES.firstOrNull { it.first == upscaler && it.first != "0" }?.let { " · " + it.second.substringBefore(" (") } ?: ""),
            !sizeValid
        ) {
            SettingsCard {
                if (steam == null) ResolutionSetting(screenSize) { screenSize = it }
                else Text(
                    "Native resolution and Big Picture: Steam always runs at the device's own size, in its full-screen interface. " +
                        "The games it starts choose their own mode, or the one set for them in Steam.",
                    modifier = Modifier.padding(14.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                SettingsDivider()
                // One choice for both platforms (ScalingSettings); the container keeps its two flags: "Fit" is on for Fit and for scaling the
                // game's window (a game smaller than the container: its own window is scaled up, so the upscaler works on its resolution).
                com.winlator.cmod.ui.settings.ScalingChoice(
                    com.skynetemu.app.display.DisplayScaling.shortcutValueFor(stretched, if (scaleWindow) "1" else ""), linux = true
                ) { value ->
                    val (fit, window) = com.skynetemu.app.display.DisplayScaling.containerFlagsFor(value)
                    stretched = fit
                    scaleWindow = window == "1"
                }
                SettingsDivider()
                // The picture is scaled by the Vulkan renderer, which "native" output uses; the CPU-copy output draws with EGL.
                com.winlator.cmod.ui.settings.UpscalerChoice(upscaler, linux = true) { upscaler = it }
                SettingsDivider()
                SettingToggle("Software Vulkan output (CPU copy, experimental)", softwareOutput) { softwareOutput = it }
                if (!softwareOutput || bionic) {
                    SettingsDivider()
                    // On bionic this is the game's Turnip driver; the renderer picks its own.
                    RendererDriverPicker(rendererDriverId, rendererDriverPicker,
                        if (gpuSystem) "Vulkan driver" else if (bionic) "Turnip driver" else "Renderer driver",
                        if (softwareOutput && !gpuSystem) "" else "auto") { rendererDriverId = it }
                }
                if (!gpuSystem) {
                    SettingsDivider()
                    SettingToggle("Turnip without tiled rendering (TU_DEBUG=sysmem)", tuSysmem) { tuSysmem = it }
                }
                SettingsDivider()
                SettingToggle("Isolate Steam game GPU settings (experimental)", isolateGameGpu) { isolateGameGpu = it }
                Text("New shortcuts can avoid inheriting the running launcher's TU_DEBUG. Per-game sysmem and explicit variables still apply.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                if (!bionic) {
                    // bionic runs on the Turnip driver above, not on a Linux (glibc) one.
                    SettingsDivider()
                    LinuxDriverPicker(driverId, linuxDriverPicker) { driverId = it }
                }
                SettingsDivider()
                SettingMappedChoice(
                    "OpenGL driver",
                    glDriver,
                    linkedMapOf("zink" to "Zink on Turnip (OpenGL 4.6 over Vulkan, accelerated)", "software" to "Software (llvmpipe, CPU)")
                ) { glDriver = it }
                SettingsDivider()
                SettingMappedChoice(
                    "HUD",
                    hudMode.toString(),
                    HUD_LABELS
                ) { hudMode = it.toInt() }
            }
        },
        if (!com.skynetemu.app.features.FrameGenerationFeatures.offered(true)) null else EditorCategory("framegen", "Frame generation", frameGenerationSummary, false) {
            // The multiplier and its overrides are saved on the container as they are changed, so there has to be one.
            editing?.let { ContainerLsfgCard(it) } ?: ContainerLsfgUnavailableCard()
            Text(
                "Works with native output only (turn off \"Software Vulkan output\"): each generated frame is one more " +
                    "frame to show, and the CPU copy cannot keep up with that.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        EditorCategory(
            "input", "Input",
            touchMode + (if (keyboardButton) " · keyboard button" else "") +
                (if (autoKeyboard) " · auto keyboard" else ""),
            false
        ) {
            SettingsCard {
                SettingMappedChoice(context.getString(com.winlator.cmod.R.string.input_mode), touchMode, linkedMapOf(
                    "native" to context.getString(com.winlator.cmod.R.string.input_mode_native),
                    "touchpad" to context.getString(com.winlator.cmod.R.string.input_mode_touchpad),
                    "mouse" to context.getString(com.winlator.cmod.R.string.input_mode_mouse)
                )) { touchMode = it }
                Text(
                    "Touchscreen sends native touch contacts. Touchpad moves the pointer relatively. Touch mouse clicks and drags at the finger, with the cursor hidden.",
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                SettingsDivider()
                SettingToggle("Keyboard button on the screen", keyboardButton) { keyboardButton = it }
                SettingsDivider()
                SettingToggle("Open the keyboard when a text field is tapped", autoKeyboard) { autoKeyboard = it }
                Text(
                    "A program shows a text cursor over an editable field; the keyboard opens when one is under the finger. Not " +
                        "every program does (a web view such as the Steam client's does not): the button always works.",
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        EditorCategory(
            "performance", "Performance",
            "${cpuSelected.count { it }} of ${cpuSelected.size} cores · " + FPS_LABELS[fpsIndex.coerceIn(0, FPS_LABELS.size - 1)].replace("Off", "no FPS limit"),
            false
        ) {
            SettingsCard {
                CpuSelectorRow("CPU cores", cpuSelected) { index, checked ->
                    // At least one core must stay selected.
                    if (checked || cpuSelected.count { it } > 1) cpuSelected[index] = checked
                }
                SettingsDivider()
                SettingMappedChoice(
                    "FPS limit",
                    fpsIndex.toString(),
                    FPS_LABELS.withIndex().associateTo(LinkedHashMap<String, String>()) { it.index.toString() to it.value }
                ) { fpsIndex = it.toInt() }
            }
        },
        EditorCategory("advanced", "Environment variables", if (envCount == 0) "None" else "$envCount set", false) {
            EnvironmentVariablesEditor(value = envVars, onChanged = { envVars = it })
        }
    )

    val problems: @Composable () -> Unit = {
        (error ?: install.error)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (!GPUInformation.isAdrenoGPU(context)) {
            Text(
                "The Linux runtime is only known to work on Adreno GPUs. On other GPUs (Mali) it is experimental: the Turnip driver does not apply, so pick the System renderer driver.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
    val saveButton: @Composable () -> Unit = {
        Button(onClick = ::save, enabled = canSave, modifier = Modifier.fillMaxWidth()) {
            Text(if (editing != null || steam != null) "Save" else if (needsDownload) "Download runtime and create" else "Create")
        }
    }

    if (steam != null) {
        // The Steam settings are a page of the app's Settings, in their layout.
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Linux") },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, null) } }
                )
            }
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                GroupedSettings(categories, header = steam.header, enabled = steam.ready) {
                    problems()
                    saveButton()
                }
            }
        }
        return
    }

    // A container is edited in the layout of the Windows container editor: the groups in a rail (chips in portrait), "Create
    // container" in a bar at the bottom of a new one, and an existing one saved when the screen is left.
    val toastContext = LocalContext.current
    fun leave() {
        when {
            linuxDriverPicker.installing.isNotEmpty() || rendererDriverPicker.installing.isNotEmpty() -> android.widget.Toast.makeText(toastContext, "Wait for the driver download to finish.", android.widget.Toast.LENGTH_SHORT).show()
            editing == null || busy -> onBack()
            canSave -> save()
            else -> android.widget.Toast.makeText(toastContext, "Fix the highlighted settings first.", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    androidx.activity.compose.BackHandler(onBack = ::leave)
    Scaffold(
        modifier = Modifier.fillMaxSize().imePadding(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(if (editing == null) "New container" else name.ifBlank { editing.name }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = ::leave) { Icon(Icons.Outlined.ArrowBack, null) } }
            )
        },
        bottomBar = {
            if (editing == null) {
                Surface(modifier = Modifier.navigationBarsPadding(), color = MaterialTheme.colorScheme.background) {
                    Button(
                        onClick = ::save,
                        enabled = canSave,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp).height(50.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            if (busy) "Creating…" else if (needsDownload) "Download runtime and create" else "Create container",
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            RailEditor("Container settings", categories, header = problems)
        }
    }
}

private fun formatMegabytes(bytes: Long): String =
    if (bytes >= (1L shl 30)) String.format(Locale.US, "%.1f GB", bytes / (1L shl 30).toDouble())
    else "${bytes shr 20} MB"
