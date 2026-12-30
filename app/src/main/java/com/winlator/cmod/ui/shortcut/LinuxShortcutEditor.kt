package com.winlator.cmod.ui.shortcut

import com.skynetemu.app.features.HudFeature
import com.skynetemu.app.features.HudInputFeatures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.winlator.cmod.box64.Box64PresetManager
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.fexcore.FEXCorePresetManager
import com.winlator.cmod.gameprofile.GameProfile
import com.winlator.cmod.gameprofile.GameProfileCatalog
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.contentdialog.GraphicsDriverConfigDialog
import com.winlator.cmod.linux.LinuxDriverManager
import com.winlator.cmod.linux.LinuxEmulator
import com.winlator.cmod.linux.LinuxEmulatorSetup
import com.winlator.cmod.linux.LinuxFex
import com.winlator.cmod.linux.LinuxGpuMemory
import com.winlator.cmod.linux.LinuxLaunchOptions
import com.winlator.cmod.linux.LinuxRuntime
import com.winlator.cmod.linux.LinuxRootfs
import com.winlator.cmod.linux.LinuxSession
import com.winlator.cmod.linux.LinuxShortcutDefaults
import com.skynetemu.app.games.GameEditorLive
import com.skynetemu.app.games.GameFeatureHost
import com.skynetemu.app.games.GameFeaturesContent
import com.skynetemu.app.games.rememberGameFeatureEditor
import com.skynetemu.app.routing.ProgramRoutes
import com.skynetemu.core.api.features.Support
import com.skynetemu.app.features.FrameGenerationFeature
import com.skynetemu.app.features.FrameGenerationFeatures
import com.winlator.cmod.lsfg.LsfgManager
import androidx.compose.ui.res.stringResource
import com.winlator.cmod.R
import com.winlator.cmod.ui.settings.EditorCategory
import com.winlator.cmod.ui.settings.EnvironmentVariablesEditor
import com.winlator.cmod.ui.settings.RailEditor
import com.winlator.cmod.ui.settings.CpuSelectorRow
import com.winlator.cmod.ui.settings.RendererDriverPicker
import com.winlator.cmod.ui.settings.LinuxDriverPicker
import com.winlator.cmod.ui.settings.LinuxEmulatorBuildPicker
import com.winlator.cmod.ui.settings.rememberLinuxEmulatorBuildPicker
import com.winlator.cmod.ui.settings.rememberLinuxDriverPicker
import com.winlator.cmod.ui.settings.rememberRendererDriverPicker
import com.winlator.cmod.ui.settings.SettingToggle
import com.winlator.cmod.ui.settings.SettingText
import com.winlator.cmod.ui.container.FexDownloadPrompt
import com.winlator.cmod.ui.container.ResolutionSetting
import com.winlator.cmod.ui.container.isValidScreenSize
import com.winlator.cmod.ui.container.UPSCALER_MODES
import com.skynetemu.app.games.GameAdapters
import com.winlator.cmod.ui.settings.SettingMappedChoice
import com.winlator.cmod.ui.settings.SettingsCard
import com.winlator.cmod.ui.settings.SettingsDivider
import kotlinx.coroutines.launch
import com.winlator.cmod.contents.ContainerConfigCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val FLOW_SCALES = listOf("0.25", "0.50", "0.75", "0.80", "1.00")
private const val FIT = "fullscreenStretched"
private const val UPSCALER = "graphicsFilterMode"
private const val SIZE = "screenSize"

/**
 * The settings of a shortcut that starts a Linux program. A Wine shortcut has a page of Wine, DXVK and drive options
 * that mean nothing here (and read fields a Linux container does not have). They are grouped as in the container's
 * editor. Every setting is the shortcut's own: it starts as a copy of the container's (see
 * [com.winlator.cmod.linux.LinuxShortcutDefaults]), and changing the container afterwards does not change it.
 */
@Composable
internal fun LinuxShortcutEditor(shortcut: Shortcut, onClose: () -> Unit) {
    val context = LocalContext.current
    val container = shortcut.container
    // A shortcut made before the settings were its own still follows the container: it is given its own copy here, once.
    remember { LinuxShortcutDefaults.snapshot(context, container, shortcut) }
    var options by remember { mutableStateOf(shortcut.getExtra(LinuxLaunchOptions.EXTRA)) }
    var envVars by remember { mutableStateOf(shortcut.getExtra(LinuxLaunchOptions.EXTRA_ENV_VARS)) }
    val parsed = remember(options, envVars) { LinuxLaunchOptions.parse(options, envVars) }
    val runtimes = remember { LinuxRuntime.listInstalled(context) }
    var runtimeId by remember { mutableStateOf(shortcut.getExtra(LinuxShortcutDefaults.RUNTIME)) }
    // A GPU without a Turnip driver (System type): programs run on bionic with the phone's own Vulkan driver, nothing else works there.
    val gpuSystem = remember { com.winlator.cmod.core.GpuDriverType.forDevice(context) == com.winlator.cmod.core.GpuDriverType.SYSTEM }
    // A GPU without a Turnip build can still have a driver of its own in the catalog (RADV for Xclipse, PanVK for Mali).
    val systemOnly = remember { com.winlator.cmod.contents.RendererDriverCatalog.systemOnly(context) }
    // A program of a shortcut always runs without PRoot and on bionic where it can (the session decides); only the Steam client and the games it starts keep their own settings.
    val nonSteam = remember { !LinuxSession.isSteam(shortcut.path) && !LinuxSession.isSteamGame(shortcut.path) }
    // The Steam shortcut's stored execution mode: carried along, set with the bionic choice (bionic needs no PRoot), never read for another program.
    var noProot by remember { mutableStateOf(shortcut.getExtra(LinuxSession.EXTRA_NO_PROOT)) }
    var fps by remember { mutableStateOf(shortcut.getExtra("graphicsFpsPreset", "0")) }
    var hud by remember { mutableStateOf(if (shortcut.getExtra(HudFeature.EXTRA_MODE, "0") == "0") "0" else "2") }
    val cpuSelected = remember {
        val selected = shortcut.getExtra("cpuList").split(",").mapNotNull { it.toIntOrNull() }.toSet()
        mutableStateListOf<Boolean>().apply {
            repeat(Runtime.getRuntime().availableProcessors().coerceIn(1, 32)) { add(selected.isEmpty() || it in selected) }
        }
    }
    val performanceTuning = remember(shortcut) { com.winlator.cmod.ui.settings.PerformanceTuningEditorState(shortcut) }
    var size by remember { mutableStateOf(shortcut.getExtra(SIZE)) }
    var fit by remember { mutableStateOf(shortcut.getExtra(FIT)) }
    var upscaler by remember { mutableStateOf(com.skynetemu.app.features.UpscalerFeatures.effectiveMode(shortcut.getExtra(UPSCALER)) ?: "") }
    // The settings the games add (their adapters declare them); each is shown only when its adapter offers it for the shown game.
    val gameSettings = remember { mutableStateMapOf<String, String>().apply { GameAdapters.shortcutSettings().forEach { put(it.extra, shortcut.getExtra(it.extra, it.default)) } } }
    val gameSettingsOnDevice = remember { GameAdapters.shortcutSettings().filter { GameAdapters.deviceSupports(it, context) } }
    var touch by remember { mutableStateOf(com.winlator.cmod.linux.LinuxTouchMode.resolve(container, shortcut, null)) }
    var steamClient by remember { mutableStateOf(shortcut.getExtra(com.winlator.cmod.linux.LinuxSession.EXTRA_STEAM_MINIMAL)) }
    var steamOffline by remember { mutableStateOf(shortcut.getExtra(com.winlator.cmod.linux.LinuxSession.EXTRA_STEAM_OFFLINE)) }
    var multiplier by remember { mutableStateOf(shortcut.getExtra(FrameGenerationFeature.EXTRA_MULTIPLIER)) }
    var lsfgLayer by remember {
        mutableStateOf(shortcut.getExtra(FrameGenerationFeature.EXTRA_LAYER).ifEmpty { if (LsfgManager.isContainerLayerEnabled(container)) "1" else "0" })
    }
    var lsfgPerformance by remember { mutableStateOf(shortcut.getExtra(FrameGenerationFeature.EXTRA_PERFORMANCE_MODE, "1")) }
    var lsfgPresent by remember { mutableStateOf(shortcut.getExtra(FrameGenerationFeature.EXTRA_PRESENT_MODE, FrameGenerationFeature.PRESENT_MODE_MAILBOX)) }
    var flowScale by remember { mutableStateOf(shortcut.getExtra(FrameGenerationFeature.EXTRA_FLOW_SCALE)) }
    // The shown engine is the one the shortcut really uses: its own, else its container's, else LSFG (absent means LSFG).
    var frameGenEngine by remember {
        mutableStateOf(shortcut.getExtra(FrameGenerationFeature.EXTRA_ENGINE).ifEmpty { LsfgManager.getContainerEngine(container) })
    }
    // The engine is written to the shortcut only when the user chose one here: leaving an editor saves it, and an old shortcut that merely
    // gets opened must keep following its container's engine.
    var engineChanged by remember { mutableStateOf(false) }
    // The game profile: "" follows the registry (a Steam game's own app), "none" turns it off, anything else is a game's id.
    var profileId by remember { mutableStateOf(shortcut.getExtra(GameProfiles.EXTRA_PROFILE)) }
    var profileVersion by remember { mutableStateOf(shortcut.getExtra(GameProfiles.EXTRA_VERSION)) }
    var noSteam by remember { mutableStateOf(shortcut.getExtra(GameProfiles.EXTRA_NO_STEAM)) }
    var gameRoot by remember { mutableStateOf(shortcut.getExtra(GameProfiles.EXTRA_ROOT)) }
    // The registry's preset these settings were taken from ("" when they were set by hand), and the direct launch of a Steam game (no field of its own: a preset sets it).
    var presetId by remember { mutableStateOf(shortcut.getExtra("containerConfig")) }
    var directFex by remember { mutableStateOf(shortcut.getExtra(com.winlator.cmod.linux.LinuxDirectFexBridge.EXTRA)) }
    // The x86 emulator: empty follows the container. The names are the container's, so the session code is shared.
    var bionic by remember { mutableStateOf(if (gpuSystem || nonSteam) "1" else if (LinuxSession.prootEnabled(noProot)) "0" else shortcut.getExtra(com.winlator.cmod.linux.LinuxBionicSession.EXTRA)) }
    var emulatorChoice by remember { mutableStateOf(shortcut.getExtra(LinuxEmulator.EXTRA_EMULATOR)) }
    var emulatorId by remember { mutableStateOf(shortcut.getExtra(LinuxEmulator.EXTRA_ID)) }
    var emulatorPreset by remember { mutableStateOf(shortcut.getExtra(LinuxEmulator.EXTRA_PRESET)) }
    var rootfsId by remember { mutableStateOf(shortcut.getExtra(LinuxEmulator.EXTRA_ROOTFS)) }
    var fexPreset by remember { mutableStateOf(shortcut.getExtra(LinuxEmulator.EXTRA_FEX_PRESET)) }
    var cross86Preset by remember { mutableStateOf(com.winlator.cmod.linux.Cross86Presets.valid(shortcut.getExtra(LinuxEmulator.EXTRA_CROSS86_PRESET))) }
    var fexThunks by remember { mutableStateOf(shortcut.getExtra(LinuxEmulator.EXTRA_FEX_THUNKS)) }
    var fexGl32 by remember { mutableStateOf(shortcut.getExtra(LinuxFex.EXTRA_GL_32)) }
    var tuSysmem by remember { mutableStateOf(shortcut.getExtra(LinuxEmulatorSetup.EXTRA_TU_SYSMEM)) }
    var isolateGameGpu by remember { mutableStateOf(shortcut.getExtra(LinuxEmulatorSetup.EXTRA_ISOLATE_GAME_GPU, "0")) }
    var glVendor by remember { mutableStateOf(shortcut.getExtra(LinuxFex.EXTRA_GL_VENDOR)) }
    // The Android (adrenotools) driver of a bionic session: the "version" of the shortcut's graphics driver config, the setting
    // the Windows editor writes. Empty leaves the container's own config.
    var androidGraphicsConfig by remember { mutableStateOf(shortcut.getExtra("graphicsDriverConfig")) }
    // The screen renderer's own settings: the shortcut's own value only ("" follows Auto or the container; saving writes nothing for an empty one).
    var rendererDriverId by remember { mutableStateOf(shortcut.getExtra("rendererDriverId")) }
    var rendererPresentMode by remember { mutableStateOf(shortcut.getExtra("rendererPresentMode")) }
    var rendererFilterMode by remember { mutableStateOf(shortcut.getExtra("rendererFilterMode")) }
    // The game's Turnip driver is the "version" of the shortcut's graphics driver config, the setting the Windows editor writes. The screen
    // renderer picks its own driver (see RendererChoice). Auto follows the container: the shortcut then carries the container's version.
    val containerGraphics = remember { GraphicsDriverConfigDialog.parseGraphicsDriverConfig(container.getGraphicsDriverConfig()) }
    val gameDriverShown: () -> String = {
        val own = GraphicsDriverConfigDialog.parseGraphicsDriverConfig(androidGraphicsConfig)["version"].orEmpty()
        if (own.isEmpty() || own == containerGraphics["version"].orEmpty()) "auto" else if (own.equals("System", ignoreCase = true)) "system" else own
    }
    val chooseTurnip: (String) -> Unit = { id ->
        val own = GraphicsDriverConfigDialog.parseGraphicsDriverConfig(androidGraphicsConfig)
        if (id.equals("auto", ignoreCase = true)) {
            // Back to the container's driver. The rows the user set stay; with none set the shortcut has no config of its own again.
            own.remove("version")
            if (own.isEmpty() || own.keys.all { it.isEmpty() }) androidGraphicsConfig = ""
            else {
                own["version"] = containerGraphics["version"].orEmpty()
                androidGraphicsConfig = GraphicsDriverConfigDialog.toGraphicsDriverConfig(own)
            }
        } else {
            val config = GraphicsDriverConfigDialog.parseGraphicsDriverConfig(androidGraphicsConfig.ifEmpty { container.getGraphicsDriverConfig() })
            config["version"] = if (id.equals("system", ignoreCase = true)) "System" else id
            androidGraphicsConfig = GraphicsDriverConfigDialog.toGraphicsDriverConfig(config)
        }
    }
    // The rows of the Android graphics wrapper's config. A shortcut with no config of its own follows its container's, so the first change makes a copy of the
    // container's config with that one value changed (as choosing a driver does); until then the config stays empty and automatic.
    fun graphicsConfigValue(key: String, default: String): String =
        GraphicsDriverConfigDialog.parseGraphicsDriverConfig(androidGraphicsConfig.ifEmpty { container.getGraphicsDriverConfig() })[key].orEmpty().ifEmpty { default }
    fun setGraphicsConfig(key: String, value: String) {
        val config = GraphicsDriverConfigDialog.parseGraphicsDriverConfig(androidGraphicsConfig.ifEmpty { container.getGraphicsDriverConfig() })
        config[key] = value
        androidGraphicsConfig = GraphicsDriverConfigDialog.toGraphicsDriverConfig(config)
    }
    val gpuNames = remember { loadShortcutGpuNamesV2(context) }
    val gameDriverPicker = rememberRendererDriverPicker(gameDriverShown()) { chooseTurnip(it) }
    val rendererDriverPicker = rememberRendererDriverPicker(rendererDriverId.ifEmpty { "auto" }, forRenderer = true) { rendererDriverId = it }
    val containerDriverInstalled = remember {
        val id = containerGraphics["version"].orEmpty()
        val drivers = com.winlator.cmod.contents.AdrenotoolsManager(context)
        id.isNotEmpty() && (drivers.isFromResources(id) || id in drivers.enumarateInstalledDrivers())
    }
    var driverId by remember { mutableStateOf(shortcut.getExtra(LinuxDriverManager.EXTRA_DRIVER)) }
    var gpuMemory by remember { mutableStateOf(LinuxGpuMemory.resolve(shortcut.getExtra("graphicsDriverConfig"), shortcut.getExtra(LinuxGpuMemory.EXTRA))) }
    var glDriver by remember { mutableStateOf(shortcut.getExtra(LinuxSession.EXTRA_GL_DRIVER)) }
    var vulkanPresent by remember { mutableStateOf(shortcut.getExtra(LinuxSession.EXTRA_VULKAN_PRESENT)) }
    var keyboardButton by remember { mutableStateOf(shortcut.getExtra(LinuxSession.EXTRA_KEYBOARD_BUTTON)) }
    var autoKeyboard by remember { mutableStateOf(shortcut.getExtra(LinuxSession.EXTRA_AUTO_KEYBOARD)) }
    // Read again when a build has been downloaded from this screen.
    var boxInstallTick by remember { mutableStateOf(0) }
    val boxBuilds = remember(boxInstallTick) { LinuxEmulator.list(context, LinuxEmulator.BOX64) }
    var fexInstallTick by remember { mutableStateOf(0) }
    val fexBuilds = remember(fexInstallTick) { LinuxEmulator.list(context, LinuxEmulator.FEX) }
    var crossInstallTick by remember { mutableStateOf(0) }
    val crossBuilds = remember(crossInstallTick) { LinuxEmulator.list(context, LinuxEmulator.CROSS86) }
    val rootfsList = remember(fexInstallTick, crossInstallTick) { LinuxRootfs.list(context) }
    val boxPresets = remember { Box64PresetManager.getPresets("box64", context).associateTo(LinkedHashMap<String, String>()) { it.id to it.name } }
    val fexPresets = remember { FEXCorePresetManager.getPresets(context).associateTo(LinkedHashMap<String, String>()) { it.id to it.name } }
    // The registry's games: what is on hand at once, then what the network has.
    var games by remember { mutableStateOf<List<GameProfileCatalog.IndexEntry>>(emptyList()) }
    var profile by remember { mutableStateOf<GameProfile?>(null) }
    LaunchedEffect(Unit) {
        games = withContext(Dispatchers.IO) { GameProfileCatalog.index(context, false) }
        games = withContext(Dispatchers.IO) { GameProfileCatalog.index(context, true) }
    }
    val automaticId = remember(games) {
        if (shortcut.isSteamGame) games.firstOrNull { it.steamAppId == LinuxSession.steamAppId(shortcut.path) }?.id ?: "" else ""
    }
    val profileIdNow = if (profileId == GameProfiles.NONE) "" else profileId.ifEmpty { automaticId }
    LaunchedEffect(profileIdNow) {
        profile = if (profileIdNow.isEmpty()) null else withContext(Dispatchers.IO) {
            GameProfileCatalog.game(context, profileIdNow, false) ?: GameProfileCatalog.game(context, profileIdNow, true)
        }
    }
    // What the profile makes of this shortcut as it is being edited, what it would make with the version recognised and with
    // the "without Steam" choice left to the profile.
    val effective = remember(profile, profileVersion, noSteam, gameRoot) {
        profile?.let { GameProfiles.resolve(context, container, shortcut, it, profileVersion, noSteam, gameRoot) }
    }
    val detected = remember(profile, gameRoot) {
        profile?.let { GameProfiles.resolve(context, container, shortcut, it, "", "", gameRoot) }
    }
    val profileDefault = remember(profile, profileVersion, gameRoot) {
        profile?.let { GameProfiles.resolve(context, container, shortcut, it, profileVersion, "", gameRoot) }
    }
    // "Launch without Steam" as it will apply: its own choice, else the profile's.
    val noSteamOn = when (noSteam) { "1" -> true; "0" -> false; else -> profileDefault?.noSteam == true }
    val noSteamHint = if (effective?.hasNoSteam == true) "On, the game's own program starts straight away with ${effective.noSteamArg}. " else "On, the game's program is started by the app's launcher, as the client would. "
    // A Steam game that is not started without Steam goes through the client, and so runs at the device's own size.
    val throughSteam = shortcut.isSteamGame && effective?.runsWithoutSteam() != true
    // The profile's settings are the shortcut's as soon as one is chosen: they are copied into the fields, not followed.
    var takeFromProfile by remember { mutableStateOf(false) }
    fun copyProfileExtras(shown: GameProfiles.Effective, withResolution: Boolean) {
        if (withResolution && shown.resolution.isNotEmpty()) size = shown.resolution
        shown.extras.forEach { (key, value) ->
            if (value.isNullOrEmpty()) return@forEach
            when (key) {
                FIT -> fit = value
                UPSCALER -> upscaler = com.skynetemu.app.features.UpscalerFeatures.effectiveMode(value) ?: value
                "simTouchScreen" -> if (!shown.extras.containsKey("linuxTouchMode") && touch != "mouse") touch = if (value == "0") "touchpad" else "native"
                "linuxTouchMode" -> touch = value
                FrameGenerationFeature.EXTRA_MULTIPLIER -> multiplier = value
                FrameGenerationFeature.EXTRA_FLOW_SCALE -> flowScale = value
                FrameGenerationFeature.EXTRA_LAYER -> lsfgLayer = value
            }
        }
    }
    LaunchedEffect(effective) {
        val shown = effective
        if (takeFromProfile && shown != null) {
            takeFromProfile = false
            copyProfileExtras(shown, true)
        }
    }

    // The version's presets (the registry's container configs made for this device): choosing one replaces every setting of the shortcut.
    var presetChoices by remember { mutableStateOf(LinuxPresetSettings.Choices(emptyList(), null)) }
    LaunchedEffect(effective?.version?.id, profileIdNow) {
        presetChoices = withContext(Dispatchers.IO) { LinuxPresetSettings.choices(context, effective?.version) }
    }
    var pendingPreset by remember { mutableStateOf<ContainerConfigCatalog.Config?>(null) }
    val scope = rememberCoroutineScope()
    // The fields take what the preset says; a setting it does not mention stays as it is. They are written to the shortcut by Save.
    fun applyPreset(values: Map<String, String>) {
        values[LinuxLaunchOptions.EXTRA_ENV_VARS]?.let { envVars = it }
        values[LinuxShortcutDefaults.RUNTIME]?.takeIf { it.isNotEmpty() }?.let { runtimeId = it }
        values["cpuList"]?.let { list ->
            val chosen = list.split(",").mapNotNull { it.toIntOrNull() }.toSet()
            for (i in cpuSelected.indices) cpuSelected[i] = chosen.isEmpty() || i in chosen
        }
        values["graphicsFpsPreset"]?.let { fps = it }
        values[HudFeature.EXTRA_MODE]?.let { hud = if (it == "0") "0" else "2" }
        values[SIZE]?.let { size = it }
        values[FIT]?.let { fit = it }
        values[UPSCALER]?.let { upscaler = com.skynetemu.app.features.UpscalerFeatures.effectiveMode(it) ?: it }
        values["linuxTouchMode"]?.let { touch = it }
        values[FrameGenerationFeature.EXTRA_MULTIPLIER]?.let { multiplier = it }
        values[FrameGenerationFeature.EXTRA_LAYER]?.let { lsfgLayer = it }
        values[FrameGenerationFeature.EXTRA_PERFORMANCE_MODE]?.let { lsfgPerformance = it }
        values[FrameGenerationFeature.EXTRA_PRESENT_MODE]?.let { lsfgPresent = it }
        values[FrameGenerationFeature.EXTRA_FLOW_SCALE]?.let { flowScale = it }
        values[FrameGenerationFeature.EXTRA_ENGINE]?.let { frameGenEngine = it; engineChanged = true }
        values[LinuxSession.EXTRA_KEYBOARD_BUTTON]?.let { keyboardButton = it }
        values[LinuxSession.EXTRA_AUTO_KEYBOARD]?.let { autoKeyboard = it }
        values[LinuxEmulator.EXTRA_EMULATOR]?.let { emulatorChoice = it }
        values[LinuxEmulator.EXTRA_ID]?.let { emulatorId = it }
        values[LinuxEmulator.EXTRA_PRESET]?.let { emulatorPreset = it }
        values[LinuxEmulator.EXTRA_ROOTFS]?.let { rootfsId = it }
        values[LinuxEmulator.EXTRA_FEX_PRESET]?.let { fexPreset = it }
        values[LinuxEmulator.EXTRA_CROSS86_PRESET]?.let { cross86Preset = com.winlator.cmod.linux.Cross86Presets.valid(it) }
        values[LinuxEmulator.EXTRA_FEX_THUNKS]?.let { fexThunks = it }
        values[LinuxFex.EXTRA_GL_32]?.let { fexGl32 = it }
        values[LinuxFex.EXTRA_GL_VENDOR]?.let { glVendor = it }
        values[LinuxEmulatorSetup.EXTRA_TU_SYSMEM]?.let { tuSysmem = it }
        values[LinuxEmulatorSetup.EXTRA_ISOLATE_GAME_GPU]?.let { isolateGameGpu = it }
        values[LinuxDriverManager.EXTRA_DRIVER]?.let { driverId = it }
        values[LinuxSession.EXTRA_GL_DRIVER]?.let { glDriver = it }
        values[LinuxSession.EXTRA_VULKAN_PRESENT]?.let { vulkanPresent = it }
        values[LinuxGpuMemory.EXTRA]?.let { gpuMemory = LinuxGpuMemory.normalize(it) }
        values["rendererDriverId"]?.let { rendererDriverId = it }
        values["rendererPresentMode"]?.let { rendererPresentMode = it }
        values["rendererFilterMode"]?.let { rendererFilterMode = it }
        // glibc or bionic (a Steam game's; any other program is always on bionic where it can be).
        values[LinuxSession.EXTRA_NO_PROOT]?.let { noProot = it }
        values[com.winlator.cmod.linux.LinuxBionicSession.EXTRA]?.let { bionic = it }
        if (gpuSystem || nonSteam) bionic = "1"
        if (bionic == "1") noProot = "1"
        values[com.winlator.cmod.linux.LinuxDirectFexBridge.EXTRA]?.let { directFex = it }
        androidGraphicsConfig = values["graphicsDriverConfig"].orEmpty()
    }

    // What the program runs under.
    val effectiveChoice = emulatorChoice.ifEmpty { LinuxEmulator.choice(container) }
    // The build dropdown also offers the builds of the catalog that are not installed: choosing one downloads it and selects it.
    val emulatorPicker = rememberLinuxEmulatorBuildPicker(effectiveChoice, emulatorId, true, fexInstallTick + boxInstallTick + crossInstallTick) { id ->
        emulatorId = id
        when (effectiveChoice) {
            LinuxEmulator.FEX -> fexInstallTick++
            LinuxEmulator.CROSS86 -> crossInstallTick++
            else -> boxInstallTick++
        }
    }
    val emulator = if (effectiveChoice == LinuxEmulator.NONE) "none (ARM64 programs only)" else {
        val builds = when (effectiveChoice) { LinuxEmulator.FEX -> fexBuilds; LinuxEmulator.CROSS86 -> crossBuilds; else -> boxBuilds }
        (builds.firstOrNull { it.id == emulatorId } ?: builds.firstOrNull())?.name ?: "$effectiveChoice (not installed)"
    }
    val emulatorProblem = when {
        effectiveChoice == LinuxEmulator.NONE -> false
        effectiveChoice == LinuxEmulator.FEX -> fexBuilds.isEmpty() || rootfsList.isEmpty()
        effectiveChoice == LinuxEmulator.CROSS86 -> crossBuilds.isEmpty() || rootfsList.isEmpty()
        else -> boxBuilds.isEmpty()
    }
    val hasDll = remember { LsfgManager.hasDll(context) }
    val sizeValid = size.isEmpty() || isValidScreenSize(size.trim())

    var name by remember { mutableStateOf(shortcut.name) }
    val nameClean = Shortcut.cleanName(name)

    // The features of the game the shortcut starts (declared by the game's adapter): what the editor shows and the values it changes. The game's
    // files are read off the UI thread; each switch is written to the shortcut only when the user changed it, when the editor saves.
    val gameFeatures = rememberGameFeatureEditor(
        platform = ProgramRoutes.LINUX,
        programPath = remember(effective, shortcut.path, gameRoot) { GameFeatureHost.linuxProgramOf(context, container, shortcut, effective)?.path },
        context = context, container = container, shortcut = shortcut, profile = effective,
        live = GameEditorLive(effectiveChoice, bionic == "1", rootfsList.isNotEmpty()),
        linux = true, persistNow = null, reloadKey = gameRoot,
    )

    fun save() {
        val writes = LinuxShortcutSave.writes(LinuxShortcutValues(
            options = options, envVars = envVars, runtimeId = runtimeId, nonSteam = nonSteam, noProot = noProot,
            cpuSelected = cpuSelected.toList(), fps = fps, hud = hud, size = size, fit = fit, touch = touch,
            steamClient = steamClient, steamOffline = steamOffline, upscaler = upscaler,
            gameSettings = GameAdapters.shortcutSettings().associate { setting -> setting.extra to gameSettings[setting.extra]?.takeIf { it in setting.stored } },
            multiplier = multiplier, lsfgLayer = lsfgLayer, lsfgPerformance = lsfgPerformance, lsfgPresent = lsfgPresent, flowScale = flowScale,
            engineChanged = engineChanged, frameGenEngine = frameGenEngine,
            profileId = profileId, profileVersion = profileVersion, noSteam = noSteam, gameRoot = gameRoot,
            bionic = bionic, directFex = directFex, presetId = presetId,
            emulatorChoice = emulatorChoice, emulatorId = emulatorId, emulatorPreset = emulatorPreset, rootfsId = rootfsId, fexPreset = fexPreset,
            cross86Preset = cross86Preset, fexThunks = fexThunks, fexGl32 = fexGl32, glVendor = glVendor,
            tuSysmem = tuSysmem, isolateGameGpu = isolateGameGpu,
            rendererDriverId = rendererDriverId, rendererPresentMode = rendererPresentMode, rendererFilterMode = rendererFilterMode, driverId = driverId, androidGraphicsConfig = LinuxGpuMemory.withMaxDeviceMemory(androidGraphicsConfig, gpuMemory), gpuMemory = gpuMemory,
            glDriver = glDriver, vulkanPresent = vulkanPresent, keyboardButton = keyboardButton, autoKeyboard = autoKeyboard,
        ))
        for ((key, value) in writes) shortcut.putExtra(key, value)
        gameFeatures.state.saveTo(shortcut)
        performanceTuning.saveTo(shortcut)
        shortcut.saveData()
        // After the settings are written to the file under its old name.
        if (nameClean.isNotEmpty() && nameClean != shortcut.name && !shortcut.rename(context, nameClean))
            android.widget.Toast.makeText(context, "The name is already used by another shortcut.", android.widget.Toast.LENGTH_SHORT).show()
        onClose()
    }

    val graphicsSummary = listOf(
        if (size.trim() == "native") "native size" else size.trim(),
        when (fit) { "1" -> "fit"; "2" -> "game window"; else -> "1:1" },
        UPSCALER_MODES.firstOrNull { it.first == upscaler && it.first != "0" }?.second?.substringBefore(" (") ?: "no upscaler"
    ).joinToString(" · ")
    val frameGenerationSummary =
        if (lsfgLayer == "0") "Off (not in the pipeline)"
        else if (multiplier == "0" || multiplier.isEmpty()) "Off"
        else if (frameGenEngine == FrameGenerationFeature.ENGINE_ZEROFG) "${multiplier}x · ZeroFG"
        else "${multiplier}x · flow $flowScale"

    val gameSummary = profile?.let { it.name + " · " + (effective?.version?.label ?: "version not recognised") }
        ?: if (profileId == GameProfiles.NONE) "None (turned off)" else "None"

    val categories = listOfNotNull(
        EditorCategory("general", "General", shortcut.path, false) {
            // A Steam game's shortcut is a platform of one version, and has no name of its own.
            if (com.skynetemu.app.steamlibrary.SteamGameLibrary.gameOf(shortcut) == 0L) SettingsCard { SettingText("Name", name) { name = it } }
            SettingsCard {
                SettingMappedChoice(
                    "Game",
                    profileId,
                    LinkedHashMap<String, String>().apply {
                        put(
                            "",
                            if (!shortcut.isSteamGame) "None"
                            else if (automaticId.isEmpty()) "Automatic (the registry has none for this game)"
                            else "Automatic (${games.firstOrNull { it.id == automaticId }?.name ?: automaticId})"
                        )
                        if (shortcut.isSteamGame) put(GameProfiles.NONE, "None: don't use a profile")
                        games.forEach { put(it.id, it.name) }
                        if (profileId.isNotEmpty() && profileId != GameProfiles.NONE && profileId !in this) put(profileId, "$profileId (not in the registry)")
                    }
                ) {
                    profileId = it
                    profileVersion = ""
                    noSteam = ""
                    takeFromProfile = true
                }
                val current = profile
                if (current != null) {
                    SettingsDivider()
                    SettingMappedChoice(
                        "Version",
                        profileVersion,
                        LinkedHashMap<String, String>().apply {
                            put("", "Recognise it (now: ${detected?.version?.label ?: "not recognised"})")
                            current.versions.forEach { put(it.id, it.label + if (it.status == GameProfile.STATUS_BROKEN) " (does not work)" else "") }
                        }
                    ) {
                        profileVersion = it
                        takeFromProfile = true
                    }
                    if (presetChoices.presets.isNotEmpty()) {
                        SettingsDivider()
                        SettingMappedChoice(
                            "Settings preset",
                            presetId.takeIf { id -> presetChoices.presets.any { it.id == id } } ?: "",
                            LinkedHashMap<String, String>().apply {
                                put("", "Current settings (not taken from a preset)")
                                presetChoices.presets.forEach {
                                    put(it.id, it.name + if (it.id == presetChoices.recommendedId) " (recommended)" else "")
                                }
                            }
                        ) { id -> if (id.isNotEmpty()) pendingPreset = presetChoices.presets.firstOrNull { it.id == id } }
                        Text(
                            "A preset is a ready set of settings for this version of the game, such as Box64 or FEX. Choosing one replaces all of " +
                                "this shortcut's settings with the preset's; you are asked first.",
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    pendingPreset?.let { chosen ->
                        AlertDialog(
                            onDismissRequest = { pendingPreset = null },
                            title = { Text("Apply \"${chosen.name}\"?") },
                            text = {
                                Text(
                                    "All of this shortcut's settings will be changed to the preset's: the emulator and its build, glibc or bionic, " +
                                        "PRoot, the drivers, the resolution and scaling, the environment variables, GPU memory, input and frame " +
                                        "generation. What you set by hand is replaced. The new settings are kept when you save the shortcut."
                                )
                            },
                            confirmButton = {
                                TextButton(onClick = {
                                    pendingPreset = null
                                    scope.launch {
                                        val values = withContext(Dispatchers.IO) { LinuxPresetSettings.load(context, chosen) }
                                        if (values == null) {
                                            android.widget.Toast.makeText(context,
                                                "The preset \"${chosen.name}\" cannot be read: there is no copy of it on the device and no network.",
                                                android.widget.Toast.LENGTH_LONG).show()
                                        } else {
                                            applyPreset(values)
                                            presetId = chosen.id
                                            // As when a game is added: the game's own settings come over the preset's.
                                            effective?.let { copyProfileExtras(it, false) }
                                        }
                                    }
                                }) { Text("Apply") }
                            },
                            dismissButton = { TextButton(onClick = { pendingPreset = null }) { Text("Cancel") } }
                        )
                    }
                    if (!shortcut.isSteamGame) {
                        SettingsDivider()
                        SettingText("Game folder", gameRoot) { gameRoot = it }
                        Text(
                            "e.g. /root/programs/${current.name.replace(' ', '_')}",
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    val shown = effective
                    if (shown != null && shown.hasNoSteam && !shortcut.isSteamGame) {
                        SettingsDivider()
                        SettingMappedChoice(
                            "Launch without Steam",
                            noSteam,
                            linkedMapOf(
                                "" to "Game profile default (${if (profileDefault?.noSteam == true) "On" else "Off"})",
                                "1" to "On",
                                "0" to "Off"
                            )
                        ) { noSteam = it }
                        Text(
                            if (shortcut.isSteamGame) "On: the game's own program starts straight away, with ${shown.noSteamArg}, and the Steam client does not. Off: the game is started through Steam."
                            else "On: ${shown.noSteamArg} is added to the program's arguments.",
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    SettingsDivider()
                    PreviewRow("Program", shown?.executableGuest ?: "—")
                    val version = shown?.version
                    if (shown != null && version != null) {
                        SettingsDivider()
                        PreviewRow(
                            "Status",
                            when (version.status) {
                                GameProfile.STATUS_WORKS -> "Works"
                                GameProfile.STATUS_BROKEN -> "Does not work"
                                else -> "Not tried"
                            } + (if (version.testedOn.isNotEmpty()) " · ${version.testedOn}" else "") +
                                (if (shown.how.isNotEmpty()) " · found by ${shown.how}" else "") +
                                (if (version.notes.isNotEmpty()) "\n${version.notes}" else "")
                        )
                    }
                }
            }
            if (profile == null) {
                Text(
                    "A game profile from the registry gives the shortcut the program to start, the arguments and the resolution that are " +
                        "known to work for a version of the game. Choosing one writes its settings into the groups below, where you can change them.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (shortcut.isSteamGame) {
            // Started through the app's own Steam sign-in: there is no Steam client whose window or own setting could matter.
            val appSteam = shortcut.getExtra(com.skynetemu.app.steamhost.SteamAppClientLaunch.EXTRA) == "1"
            SettingsCard {
                SettingMappedChoice(
                    "Launch without Steam",
                    noSteam,
                    linkedMapOf(
                        "" to "Game profile default (${if (profileDefault?.noSteam == true) "On" else "Off"})",
                        "1" to "On",
                        "0" to "Off"
                    )
                ) { noSteam = it }
                if (appSteam) {
                    SettingsDivider()
                    com.winlator.cmod.ui.settings.SteamOfflineChoice(steamOffline == "1") { steamOffline = if (it) "1" else "" }
                } else {
                SettingsDivider()
                SettingMappedChoice(
                    "Steam client",
                    steamClient,
                    linkedMapOf(
                        "" to "Minimal: no Steam window, saves memory (once you are signed in)",
                        "0" to "Whole client: its window stays open"
                    )
                ) { steamClient = it }
                SettingsDivider()
                SettingMappedChoice(
                    "Offline mode",
                    steamOffline,
                    linkedMapOf(
                        "" to "As the client has it (your own Steam setting)",
                        "1" to "On: Steam is offline while this game runs",
                        "0" to "Off: Steam is online while this game runs"
                    )
                ) { steamOffline = it }
                }
            }
            if (appSteam) Text(
                "Launch without Steam: on, the game starts without your Steam sign-in. " + (noSteamHint ?: "") +
                    "It has no Steam features then (achievements, cloud saves), and a game that needs Steam to run will not start.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            else Text(
                "Launch without Steam: on, the Steam client is not started at all. " + (noSteamHint ?: "") +
                    "The game has no Steam features then (friends, achievements, cloud saves), and a game that needs the client to run will not start.\n\n" +
                    "Steam client: to start a game the client needs neither its window nor the web helper that draws it, which takes " +
                    "most of its memory. The minimal start works once you have signed in with \"Remember me\"; until then the " +
                    "whole client opens so that you can.\n\n" +
                    "Offline mode: sets the client's own offline mode (the one under Steam > Go Offline) for this game's session only, so a game that " +
                    "was installed and signed in once starts without the network. Your own Steam setting is put back before the next start of " +
                    "anything else, and the Steam client started on its own and other games are not affected. \"As the client has it\" uses " +
                    "your own setting. It does nothing when the game starts without Steam.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            }
            SettingsCard {
                SettingMappedChoice("Environment", runtimeId, LinkedHashMap<String, String>().apply {
                    runtimes.forEach { put(it.id, it.name) }
                    if (runtimeId.isNotEmpty() && runtimeId !in this) put(runtimeId, "$runtimeId (not installed)")
                }) { runtimeId = it }
            }
            SettingsCard {
                com.winlator.cmod.ui.settings.ScalingChoice(fit, linux = true) { fit = it }
                SettingsDivider()
                com.winlator.cmod.ui.settings.UpscalerChoice(upscaler, linux = true) { upscaler = it }
                SettingsDivider()
                com.winlator.cmod.ui.settings.HudRow(hud) { hud = it }
            }
            SettingsCard {
                PreviewRow("Path", shortcut.path)
                SettingsDivider()
                PreviewRow("Container", container.name)
                SettingsDivider()
                PreviewRow("Runs under", "Linux · $emulator")
            }
        },
        // The features that belong to one game (declared by its adapter); listed only when the game offers some for this program.
        if (gameFeatures.offered.isEmpty()) null else EditorCategory("game_settings", "Game settings", gameFeatures.summary(), false) {
            GameFeaturesContent(gameFeatures)
        },
        EditorCategory("video", "Video", graphicsSummary, !sizeValid) {
            // The rows of the Windows editor's Video section, in its order and under its names. A Linux session is always Android-libc (bionic)
            // without proot, so every row applies: the driver rows are mapped by WrapperEnvironment, the same code a Windows session uses.
            val nativeOutput = com.winlator.cmod.core.GpuDriverType.linuxVulkanPresent(context, vulkanPresent.ifEmpty { "native" }) == "native"
            SettingsCard {
                ResolutionSetting(size) { size = it }
                SettingsDivider()
                com.winlator.cmod.ui.settings.FpsLimitRow(fps) { fps = it }
                if (nativeOutput) {
                    // The Vulkan renderer draws a native game's window; the software output has the EGL renderer, which has none of these.
                    SettingsDivider()
                    SettingMappedChoice("Present Mode", rendererPresentMode.ifEmpty { shortcut.getRendererPresentMode() },
                        linkedMapOf("mailbox" to "mailbox", "fifo" to "fifo")) { rendererPresentMode = it }
                    SettingsDivider()
                    RendererDriverPicker(rendererDriverId.ifEmpty { "auto" }, rendererDriverPicker, "Renderer Driver") { rendererDriverId = it }
                    Text("Auto is the driver that can take the game's frames without a copy. Another one is your own choice: the game stops with a message when it cannot.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    SettingsDivider()
                    SettingMappedChoice("Texture Filter", rendererFilterMode.ifEmpty { shortcut.getRendererFilterMode().toString() },
                        linkedMapOf("0" to "Bilinear", "1" to "Nearest neighbor", "2" to "Snapdragon Super Resolution",
                            "3" to "AMD FidelityFX Super Resolution", "4" to "Lanczos 2 (16-tap)", "5" to "Color Boost")) { rendererFilterMode = it }
                }
            }
            SettingsCard {
                if (gpuSystem) com.winlator.cmod.ui.settings.SettingGpuDriverType()
                SettingMappedChoice(
                    "OpenGL Driver",
                    glDriver,
                    linkedMapOf(
                        "zink" to "Zink on Turnip (OpenGL 4.6 over Vulkan, accelerated)",
                        "software" to "Software (llvmpipe, CPU)"
                    )
                ) { glDriver = it }
                SettingsDivider()
                // The game's driver; a Linux session has no other.
                RendererDriverPicker(if (systemOnly) "system" else com.winlator.cmod.ui.settings.shownDriverVersion(context, gameDriverShown()), gameDriverPicker, "Vulkan Driver",
                    com.winlator.cmod.ui.settings.linuxGameAutoDriver(
                        containerGraphics["version"].orEmpty(),
                        containerDriverInstalled && (!gpuSystem || com.winlator.cmod.contents.RendererDriverCatalog.fitsOtherGpu(context, containerGraphics["version"].orEmpty())),
                        if (gpuSystem) "auto" else rendererDriverId, nativeOutput || gpuSystem)) { chooseTurnip(it) }
                Text(if (systemOnly) "The phone's own Vulkan driver, used by the game. Restart the game to apply."
                    else if (gpuSystem) "The Vulkan driver the game uses. Auto is the environment's driver, or the one for your GPU when the environment names none. Restart the game to apply."
                    else "The Turnip build the game uses. Auto is the environment's driver, or the Renderer Driver when the environment names none. Restart the game to apply.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                val effectiveDriver = graphicsConfigValue("version", "auto")
                SettingsDivider()
                ShortcutVulkanExtensionsV2(context, effectiveDriver, graphicsConfigValue("blacklistedExtensions", "")) { setGraphicsConfig("blacklistedExtensions", it) }
                if (!gpuSystem && com.winlator.cmod.ui.settings.isTurnipDriver(effectiveDriver)) {
                    SettingsDivider()
                    // Stored as the Windows editor stores it (TU_DEBUG / TU_AUTOTUNE_ALGO in the environment variables); the older
                    // "Turnip without tiled rendering" switch of a Linux shortcut still counts as Sysmem until the user picks a mode.
                    val legacySysmem = tuSysmem == "1"
                    val shownMode = com.winlator.cmod.ui.settings.renderingModeOf(envVars).let { if (it == "None" && legacySysmem) "Sysmem" else it }
                    SettingMappedChoice("Rendering Mode", shownMode,
                        LinkedHashMap<String, String>().apply { com.winlator.cmod.ui.settings.RENDERING_MODES.forEach { put(it, it) } }) { mode ->
                        envVars = com.winlator.cmod.ui.settings.withRenderingMode(envVars, mode)
                        tuSysmem = if (tuSysmem.isEmpty()) "" else "0"
                    }
                }
                SettingsDivider()
                SettingMappedChoice("Vulkan Version", graphicsConfigValue("vulkanVersion", "1.3"),
                    linkedMapOf("1.1" to "1.1", "1.2" to "1.2", "1.3" to "1.3")) { setGraphicsConfig("vulkanVersion", it) }
                SettingsDivider()
                SettingMappedChoice("GPU Name", graphicsConfigValue("gpuName", "Device"),
                    LinkedHashMap<String, String>().apply { gpuNames.forEach { put(it, it) } }) { setGraphicsConfig("gpuName", it) }
                SettingsDivider()
                SettingMappedChoice("Max Device Memory", gpuMemory, linkedMapOf(
                    "0" to "Default (driver)", "512" to "512 MB", "1024" to "1 GB", "2048" to "2 GB",
                    "4096" to "4 GB", "8192" to "8 GB", "12288" to "12 GB", "16384" to "16 GB"
                )) { gpuMemory = it }
                Text("Graphics memory reported to Vulkan games and Zink. Uses shared phone RAM; does not limit total game RAM. Restart the game to apply.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                SettingsDivider()
                SettingMappedChoice("Driver Present Mode", graphicsConfigValue("presentMode", "mailbox"),
                    linkedMapOf("mailbox" to "mailbox", "fifo" to "fifo", "immediate" to "immediate", "relaxed" to "relaxed")) { setGraphicsConfig("presentMode", it) }
                SettingsDivider()
                SettingToggle("Sync Frame", graphicsConfigValue("syncFrame", "0") == "1") { setGraphicsConfig("syncFrame", if (it) "1" else "0") }
                SettingsDivider()
                SettingToggle("Disable Present Wait", graphicsConfigValue("disablePresentWait", "0") == "1") { setGraphicsConfig("disablePresentWait", if (it) "1" else "0") }
                SettingsDivider()
                SettingMappedChoice("Resource Type", graphicsConfigValue("resourceType", "auto"),
                    linkedMapOf("auto" to "auto", "dmabuf" to "dmabuf", "ahb" to "ahb", "opaque" to "opaque")) { setGraphicsConfig("resourceType", it) }
                SettingsDivider()
                SettingMappedChoice("BCN Emulation", graphicsConfigValue("bcnEmulation", "auto"),
                    linkedMapOf("none" to "none", "partial" to "partial", "full" to "full", "auto" to "auto")) { setGraphicsConfig("bcnEmulation", it) }
                SettingsDivider()
                SettingMappedChoice("BCN Emulation Type", graphicsConfigValue("bcnEmulationType", "compute"),
                    linkedMapOf("software" to "software", "compute" to "compute")) { setGraphicsConfig("bcnEmulationType", it) }
                SettingsDivider()
                SettingToggle("BCN Emulation Cache", graphicsConfigValue("bcnEmulationCache", "0") == "1") { setGraphicsConfig("bcnEmulationCache", if (it) "1" else "0") }
            }
            // Linux only: the graphics rows the games' adapters add, and the Steam game isolation.
            SettingsCard {
                for (setting in gameSettingsOnDevice) if (GameAdapters.offers(setting, effective, parsed.args)) {
                    SettingMappedChoice(
                        setting.title,
                        gameSettings[setting.extra] ?: setting.default,
                        setting.choices
                    ) { gameSettings[setting.extra] = it }
                    Text(setting.note,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    SettingsDivider()
                }
                SettingMappedChoice(
                    "Isolate Steam game GPU settings (experimental)",
                    isolateGameGpu,
                    linkedMapOf("0" to "Off (current behavior)", "1" to "On")
                ) { isolateGameGpu = it }
                Text("Do not inherit the running Steam launcher's TU_DEBUG. This game's sysmem setting and explicit variables still apply. Direct launches already use a fresh environment.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
        },
        if (!FrameGenerationFeatures.offered(true)) null else EditorCategory("framegen", "Frame generation", frameGenerationSummary, false) {
            SettingsCard {
                // The one switch for frame generation, whatever the engine: Off leaves it out of the pipeline entirely.
                SettingMappedChoice("Load frame generation", lsfgLayer, linkedMapOf("1" to "On", "0" to "Off")) { lsfgLayer = it }
                Text(
                    if (lsfgLayer == "0")
                        "Off: frame generation is left out of the pipeline completely (no layer, no generation in the compositor, nothing armed at " +
                            "launch), with any engine. The game's sidebar shows none of it and cannot turn it on; switch this on and relaunch."
                    else
                        "On: frame generation is loaded, so the game's sidebar can switch the multiplier live (Lossless Scaling needs Lossless.dll). " +
                            "With the multiplier Off it passes frames through. The engine below only chooses which one runs.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
                )
                SettingsDivider()
                SettingMappedChoice(
                    stringResource(R.string.frame_generation_engine),
                    frameGenEngine,
                    linkedMapOf(
                        FrameGenerationFeature.ENGINE_LSFG to stringResource(R.string.frame_generation_engine_lsfg),
                        FrameGenerationFeature.ENGINE_ZEROFG to stringResource(R.string.frame_generation_engine_zerofg),
                    )
                ) { frameGenEngine = it; engineChanged = true }
                SettingsDivider()
                SettingMappedChoice(
                    "Multiplier",
                    multiplier,
                    linkedMapOf("0" to "Off", "2" to "2x", "3" to "3x", "4" to "4x")
                ) { multiplier = it }
                if (lsfgLayer != "0" && multiplier.isNotEmpty() && multiplier != "0" && frameGenEngine == FrameGenerationFeature.ENGINE_LSFG && !hasDll) {
                    Text(
                        stringResource(R.string.frame_generation_engine_lsfg_needs_dll),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
                    )
                }
                // The flow scale, the performance model and the Lossless.dll import are LSFG's; ZeroFG has neither.
                if (frameGenEngine == FrameGenerationFeature.ENGINE_LSFG) {
                    SettingsDivider()
                    SettingMappedChoice(
                        "Flow scale",
                        flowScale,
                        LinkedHashMap<String, String>().apply { FLOW_SCALES.forEach { put(it, it) } }
                    ) { flowScale = it }
                    SettingsDivider()
                    SettingMappedChoice("Performance mode", lsfgPerformance, linkedMapOf("1" to "On", "0" to "Off")) { lsfgPerformance = it }
                }
                SettingsDivider()
                SettingMappedChoice("Present mode", lsfgPresent, linkedMapOf(FrameGenerationFeature.PRESENT_MODE_MAILBOX to "Mailbox", FrameGenerationFeature.PRESENT_MODE_FIFO to "FIFO")) { lsfgPresent = it }
            }
            Text(
                (if (frameGenEngine == FrameGenerationFeature.ENGINE_ZEROFG) "ZeroFG is built in: it needs no Lossless.dll. " else "") +
                    "Works with native output only (the container's \"Software Vulkan output\" off). Changes made in the " +
                    "game's sidebar, including Off, are kept on the shortcut once it has its own multiplier.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        // A Steam game's emulator is applied by the launcher that starts the game, so it can differ from the client's session.
        EditorCategory("compatibility", "Compatibility", emulator, emulatorProblem) {
            SettingsCard {
                SettingMappedChoice(
                    "Emulator",
                    effectiveChoice,
                    linkedMapOf(
                        LinuxEmulator.NONE to "None (ARM64 programs only)",
                        LinuxEmulator.BOX64 to "Box64",
                        LinuxEmulator.FEX to "FEX",
                        LinuxEmulator.CROSS86 to "Cross86 (experimental)"
                    )
                ) {
                    // The builds and presets of one emulator mean nothing to the other.
                    emulatorChoice = it
                    emulatorId = ""
                    emulatorPreset = ""
                    cross86Preset = ""
                }
                if (!gpuSystem && !nonSteam) {
                    SettingsDivider()
                    SettingMappedChoice(
                        "Libraries: glibc or bionic",
                        bionic,
                        linkedMapOf(
                            "0" to "glibc: the standard Linux libraries",
                            "1" to "bionic: Android's own libraries (experimental)"
                        )
                    ) { bionic = it; noProot = if (it == "1") "1" else "0" }
                }
                if (effectiveChoice == LinuxEmulator.CROSS86) {
                    SettingsDivider()
                    if (crossBuilds.isEmpty() || rootfsList.isEmpty()) {
                        // Cross86 runs in the same x86-64 root filesystem as FEX: one button downloads whatever is missing.
                        FexDownloadPrompt(emulator = LinuxEmulator.CROSS86, onInstalled = { crossInstallTick++ })
                    }
                    if (crossBuilds.isNotEmpty()) {
                        LinuxEmulatorBuildPicker("Cross86 build", emulatorId, emulatorPicker) { emulatorId = it }
                        SettingsDivider()
                        SettingMappedChoice(
                            "Cross86 Preset",
                            cross86Preset,
                            LinkedHashMap<String, String>().apply { putAll(com.winlator.cmod.linux.Cross86Presets.CHOICES) }
                        ) { cross86Preset = it }
                        if (rootfsList.isNotEmpty()) {
                            SettingsDivider()
                            SettingMappedChoice(
                                "x86-64 root filesystem",
                                rootfsId,
                                LinkedHashMap<String, String>().apply {
                                    put("", "Whichever is installed")
                                    rootfsList.forEach { put(it.id, it.name) }
                                }
                            ) { rootfsId = it }
                        }
                    }
                }
                if (effectiveChoice == LinuxEmulator.BOX64 || effectiveChoice == LinuxEmulator.FEX) {
                    val fex = effectiveChoice == LinuxEmulator.FEX
                    val builds = if (fex) fexBuilds else boxBuilds
                    SettingsDivider()
                    if (fex && builds.isEmpty()) {
                        // FEX comes with the root filesystem it runs in: one button downloads whatever is missing.
                        FexDownloadPrompt(onInstalled = { fexInstallTick++ })
                    } else {
                        LinuxEmulatorBuildPicker("${if (fex) "FEX" else "Box64"} build", emulatorId, emulatorPicker) { emulatorId = it }
                    }
                    SettingsDivider()
                    if (fex) {
                        if (rootfsList.isEmpty()) {
                            // With no FEX build either, the prompt above already offers both.
                            if (fexBuilds.isNotEmpty()) FexDownloadPrompt(onInstalled = { fexInstallTick++ })
                        } else {
                            SettingMappedChoice(
                                "x86-64 root filesystem",
                                rootfsId,
                                LinkedHashMap<String, String>().apply {
                                    put("", "Whichever is installed")
                                    rootfsList.forEach { put(it.id, it.name) }
                                }
                            ) { rootfsId = it }
                        }
                        SettingsDivider()
                        SettingMappedChoice(
                            "FEXCore Preset",
                            fexPreset,
                            LinkedHashMap<String, String>().apply { putAll(fexPresets) }
                        ) { fexPreset = it }
                        SettingsDivider()
                        SettingMappedChoice(
                            "Use the runtime's Vulkan (FEX thunk)",
                            fexThunks,
                            linkedMapOf("1" to "On", "0" to "Off")
                        ) { fexThunks = it }
                        SettingsDivider()
                        SettingMappedChoice(
                            "32-bit games on the GPU (OpenGL thunk)",
                            fexGl32,
                            linkedMapOf("1" to "On", "0" to "Off (software OpenGL)")
                        ) { fexGl32 = it }
                        SettingsDivider()
                        SettingMappedChoice(
                            "GPU a 32-bit game is told it has",
                            glVendor,
                            linkedMapOf("nvidia" to "NVIDIA", "amd" to "AMD", "mesa" to "As it is (Mesa / zink)")
                        ) { glVendor = it }
                    } else {
                        SettingMappedChoice(
                            "Box64 Preset",
                            emulatorPreset,
                            LinkedHashMap<String, String>().apply { putAll(boxPresets) }
                        ) { emulatorPreset = it }
                    }
                }
            }
            Text(
                if (effectiveChoice == LinuxEmulator.FEX)
                    "FEX runs a program and its libraries as executable code, which shared storage (/storage/...) does not allow: the " +
                        "program has to be inside the container (add it with \"Program only\" or \"Whole game\"). 32-bit programs run on FEX only."
                else if (effectiveChoice == LinuxEmulator.CROSS86)
                    "Cross86 reads the program where it is, including on shared storage. It draws through Venus (Mesa's Vulkan over a socket to the phone's driver) and runs 64-bit programs only. Experimental."
                else "Box64 reads the program where it is, including on shared storage. A 32-bit program is started by FEX when it is installed.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        EditorCategory(
            "input", "Input",
            touch,
            false
        ) {
            SettingsCard {
                SettingMappedChoice(
                    context.getString(com.winlator.cmod.R.string.input_mode),
                    touch,
                    linkedMapOf(
                        "native" to context.getString(com.winlator.cmod.R.string.input_mode_native),
                        "touchpad" to context.getString(com.winlator.cmod.R.string.input_mode_touchpad),
                        "mouse" to context.getString(com.winlator.cmod.R.string.input_mode_mouse)
                    )
                ) { touch = it }
                SettingsDivider()
                SettingMappedChoice(
                    "Keyboard button on the screen",
                    keyboardButton,
                    linkedMapOf("1" to "On", "0" to "Off")
                ) { keyboardButton = it }
                SettingsDivider()
                SettingMappedChoice(
                    "Open the keyboard when a text field is tapped",
                    autoKeyboard,
                    linkedMapOf("1" to "On", "0" to "Off")
                ) { autoKeyboard = it }
            }
        },
        EditorCategory("environment", "Environment", if (parsed.env.isNotEmpty()) "${parsed.env.size} variables" else "None", false) {
            Text(
                "Variables set here override the container, emulator preset, game profile and assignments in Launch options. " +
                    "Remove a variable to use the default again.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            EnvironmentVariablesEditor(
                value = envVars,
                onChanged = { envVars = it },
                showManagedWarning = false
            )
        },
        EditorCategory("performance_tuning", "Performance tuning", "Override global defaults", false) {
            com.winlator.cmod.ui.settings.PerformanceTuningGameCard(performanceTuning)
        },
        EditorCategory("advanced", "Advanced", listOfNotNull(
            options.takeIf { it.isNotBlank() },
            if (parsed.env.isNotEmpty()) "${parsed.env.size} variables" else null
        ).joinToString(" · ").ifBlank { "None" }, false) {
            SettingsCard { SettingText("Exec Arguments", options, minLines = 2) { options = it } }
            Text(
                (if (throughSteam) "Applied when Steam starts the game, on top of the options set in Steam. They reach a game that needs an x86 emulator; " +
                    "a game that runs natively is started by Steam itself. " else "") +
                "Like Steam's: variables before %command%, the program's arguments after it " +
                    "(MANGOHUD=1 BOX64_LOG=1 %command% -windowed -width 1280). A wrapper may stand between them " +
                    "(taskset -c 4-7 %command%). Without %command%, leading NAME=value words are variables and the " +
                    "rest are arguments. Quote a word that holds a space.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            SettingsCard {
                com.winlator.cmod.ui.settings.ProcessorAffinityRow(cpuSelected) { index, checked ->
                    if (checked || cpuSelected.count { it } > 1) cpuSelected[index] = checked
                }
            }
            if (options.isNotBlank() || envVars.isNotBlank()) {
                SettingsCard {
                    PreviewRow("Variables", parsed.env.entries.joinToString("\n") { "${it.key}=${it.value}" })
                    SettingsDivider()
                    PreviewRow("Wrapper", parsed.wrapper.joinToString(" "))
                    SettingsDivider()
                    PreviewRow("Arguments", parsed.args.joinToString("\n"))
                }
            }
        }
    )

    // As in the Windows shortcut editor: the groups in a rail (chips in portrait), saved when the screen is left.
    fun leave() {
        if (rendererDriverPicker.installing.isNotEmpty() || gameDriverPicker.installing.isNotEmpty()) {
            android.widget.Toast.makeText(context, "Wait for the driver download to finish.", android.widget.Toast.LENGTH_SHORT).show()
        } else if (sizeValid) save()
        else android.widget.Toast.makeText(context, "Fix the screen size first.", android.widget.Toast.LENGTH_SHORT).show()
    }
    androidx.activity.compose.BackHandler(onBack = ::leave)
    Scaffold(
        modifier = Modifier.fillMaxSize().imePadding(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(shortcut.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = ::leave) { Icon(Icons.Outlined.ArrowBack, null) } }
            )
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            RailEditor("Shortcut settings", categories)
        }
    }
}

@Composable
private fun PreviewRow(label: String, value: String) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value.ifEmpty { "—" }, style = MaterialTheme.typography.bodyMedium)
    }
}
