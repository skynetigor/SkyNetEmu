package com.winlator.cmod.ui.shortcut

/**
 * The sections of a shortcut's settings, in the Windows editor's order. A Linux shortcut shows the same sections (a section with nothing to show is
 * hidden), so the two editors have one list of names and one order.
 */
internal enum class ShortcutSection(val title: String) {
    GENERAL("General"), GAME_SETTINGS("Game settings"), VIDEO("Video"), FRAME_GENERATION("Frame generation"), COMPATIBILITY("Compatibility"),
    INPUT("Input"), ENVIRONMENT("Environment"), PERFORMANCE_TUNING("Performance tuning"), ADVANCED("Advanced"),
}

internal enum class ShortcutSystem { LINUX, WINDOWS }

/**
 * One concept a shortcut stores, with the name it has in the editors, the section it belongs to and the keys (the `[Extra Data]` names of the shortcut
 * file) it reads and writes on each system. [name] is the Windows editor's label where Windows has the row, else the Linux one. [hidden] concepts are
 * not shown to the user but stay stored and honored as they are. The catalog is the contract for old shortcuts: every key a Linux shortcut stores is
 * listed here or in [ShortcutSettingsCatalog.otherKeys], and `ShortcutSettingsCatalogTest` fails when the editor writes a key that is not.
 */
internal class ShortcutSetting(
    val id: String,
    val name: String,
    val section: ShortcutSection,
    val linuxKeys: List<String> = emptyList(),
    val windowsKeys: List<String> = emptyList(),
    val hidden: Boolean = false,
    val note: String = "",
    /** A value inside `graphicsDriverConfig` that both systems read: the key is the Windows one, and the row is a Linux row too. */
    val inGraphicsConfig: Boolean = false,
) {
    val systems: Set<ShortcutSystem> get() = buildSet {
        if (linuxKeys.isNotEmpty() || id in LINUX_ONLY_WITHOUT_KEY || inGraphicsConfig) add(ShortcutSystem.LINUX)
        if (windowsKeys.isNotEmpty()) add(ShortcutSystem.WINDOWS)
    }

    companion object {
        /** Rows of a Linux shortcut that store nothing of their own (the name is the file's name, the program its path). */
        val LINUX_ONLY_WITHOUT_KEY = setOf("program")
    }
}

internal object ShortcutSettingsCatalog {
    private const val G = "graphicsDriverConfig"
    private fun s(id: String, name: String, section: ShortcutSection, linux: List<String> = emptyList(), windows: List<String> = emptyList(),
                  hidden: Boolean = false, note: String = "", config: Boolean = false) = ShortcutSetting(id, name, section, linux, windows, hidden, note, config)

    /** The rows of the Linux editor, by Windows section. Windows-only rows are added to the catalog when the Windows editor takes its names from it. */
    val all: List<ShortcutSetting> = listOf(
        // General
        s("name", "Name", ShortcutSection.GENERAL, windows = emptyList(), note = "the shortcut's file name"),
        s("program", "Program", ShortcutSection.GENERAL, note = "Linux only: the program or the Steam game"),
        s("environment", "Environment", ShortcutSection.GENERAL, linux = listOf("linuxRuntime"), windows = listOf("container_id"), note = "the Linux runtime, or the container"),
        s("profile.game", "Game", ShortcutSection.GENERAL, linux = listOf("gameProfile")),
        s("profile.version", "Version", ShortcutSection.GENERAL, linux = listOf("gameProfileVersion")),
        s("profile.preset", "Settings preset", ShortcutSection.GENERAL, linux = listOf("containerConfig")),
        s("profile.folder", "Game folder", ShortcutSection.GENERAL, linux = listOf("gameRoot")),
        s("steam.noSteam", "Launch without Steam", ShortcutSection.GENERAL, linux = listOf("noSteam")),
        s("steam.client", "Steam client", ShortcutSection.GENERAL, linux = listOf("steamMinimal")),
        s("steam.offline", "Offline mode", ShortcutSection.GENERAL, linux = listOf("steamOffline"), windows = listOf("steamOffline")),
        s("screen.scaling", "Scaling", ShortcutSection.GENERAL, linux = listOf("fullscreenStretched"), windows = listOf("fullscreenStretched")),
        s("screen.upscaler", "Upscaler", ShortcutSection.GENERAL, linux = listOf("graphicsFilterMode"), windows = listOf("graphicsFilterMode")),
        s("hud", "Winlator HUD", ShortcutSection.GENERAL, linux = listOf("hudMode"), windows = listOf("hudMode")),
        // Video
        s("screen.size", "Resolution", ShortcutSection.VIDEO, linux = listOf("screenSize"), windows = listOf("screenSize")),
        s("gpu.driver", "Vulkan Driver", ShortcutSection.VIDEO, linux = listOf("linuxVulkanDriver", G), windows = listOf(G),
            note = "Windows shows its Driver Version row under this name: the Vulkan (Turnip) build in graphicsDriverConfig. linuxVulkanDriver is the old glibc pick: kept, no longer shown"),
        s("gpu.glDriver", "OpenGL Driver", ShortcutSection.VIDEO, linux = listOf("linuxGlDriver"), windows = listOf("graphicsDriver"),
            note = "Windows shows its Graphics Driver row under this name (Zink or Freedreno); Linux has Zink or software"),
        s("gpu.rendererDriver", "Renderer Driver", ShortcutSection.VIDEO, linux = listOf("rendererDriverId"), windows = listOf("rendererDriverId"),
            note = "Linux: the shortcut's own choice, Auto when it has none (never its container's)"),
        s("gpu.rendererPresentMode", "Present Mode", ShortcutSection.VIDEO, linux = listOf("rendererPresentMode"), windows = listOf("rendererPresentMode"),
            note = "the screen renderer's present mode (mailbox or fifo); the Windows frame generation card has a row of the same name"),
        s("gpu.textureFilter", "Texture Filter", ShortcutSection.VIDEO, linux = listOf("rendererFilterMode"), windows = listOf("rendererFilterMode")),
        s("gpu.extensions", "Vulkan Extensions", ShortcutSection.VIDEO, windows = listOf(G), config = true, note = "blacklistedExtensions"),
        s("gpu.renderingMode", "Rendering Mode", ShortcutSection.VIDEO, linux = listOf("linuxTuSysmem"), windows = listOf("envVars"),
            note = "Windows stores TU_DEBUG / TU_AUTOTUNE_ALGO in the environment variables; a Linux shortcut writes them there too and still reads linuxTuSysmem (the old switch) as Sysmem"),
        s("gpu.vulkanVersion", "Vulkan Version", ShortcutSection.VIDEO, windows = listOf(G), config = true, note = "vulkanVersion"),
        s("gpu.gpuName", "GPU Name", ShortcutSection.VIDEO, windows = listOf(G), config = true, note = "gpuName"),
        s("gpu.memory", "Max Device Memory", ShortcutSection.VIDEO, linux = listOf("linuxGpuMemoryMB"), windows = listOf(G),
            note = "maxDeviceMemory inside graphicsDriverConfig on both; linuxGpuMemoryMB is the older Linux key, read as a fallback"),
        s("gpu.driverPresentMode", "Driver Present Mode", ShortcutSection.VIDEO, windows = listOf(G), config = true, note = "presentMode"),
        s("gpu.syncFrame", "Sync Frame", ShortcutSection.VIDEO, windows = listOf(G), config = true, note = "syncFrame"),
        s("gpu.disablePresentWait", "Disable Present Wait", ShortcutSection.VIDEO, windows = listOf(G), config = true, note = "disablePresentWait"),
        s("gpu.resourceType", "Resource Type", ShortcutSection.VIDEO, windows = listOf(G), config = true, note = "resourceType"),
        s("gpu.bcn", "BCN Emulation", ShortcutSection.VIDEO, windows = listOf(G), config = true, note = "bcnEmulation"),
        s("gpu.bcnType", "BCN Emulation Type", ShortcutSection.VIDEO, windows = listOf(G), config = true, note = "bcnEmulationType"),
        s("gpu.bcnCache", "BCN Emulation Cache", ShortcutSection.VIDEO, windows = listOf(G), config = true, note = "bcnEmulationCache"),
        s("gpu.isolate", "Isolate Steam game GPU settings (experimental)", ShortcutSection.VIDEO, linux = listOf("linuxIsolateGameGpu")),
        s("gpu.vulkanOutput", "Vulkan output", ShortcutSection.VIDEO, linux = listOf("linuxVulkanPresent"), hidden = true,
            note = "hidden: the device decides (native where a Turnip build exists); a stored value is still honored"),
        s("fps.limit", "FPS limit", ShortcutSection.VIDEO, linux = listOf("graphicsFpsPreset"), windows = listOf("graphicsFpsPreset")),
        // Frame generation (the shared card)
        s("framegen", "Frame generation", ShortcutSection.FRAME_GENERATION,
            linux = listOf("lsfgMultiplier", "lsfgLayer", "lsfgPerformanceMode", "lsfgPresentMode", "lsfgFlowScale", "frameGenEngine"),
            windows = listOf("lsfgMultiplier", "lsfgLayer", "lsfgPerformanceMode", "lsfgPresentMode", "lsfgFlowScale", "frameGenEngine")),
        // Compatibility
        s("emu.translator", "Emulator", ShortcutSection.COMPATIBILITY, linux = listOf("linuxEmulator", "linuxEmulatorId", "linuxBionic", "linuxDirectFex"),
            note = "Linux's x86 emulator choice, with the execution mode a Steam game keeps"),
        s("emu.preset", "Emulator preset", ShortcutSection.COMPATIBILITY, linux = listOf("linuxEmulatorPreset", "linuxFexPreset", "linuxCross86Preset")),
        s("emu.rootfs", "x86-64 root filesystem", ShortcutSection.COMPATIBILITY, linux = listOf("linuxRootfsId")),
        s("emu.thunks", "Use the runtime's Vulkan (FEX thunk)", ShortcutSection.COMPATIBILITY, linux = listOf("linuxFexThunks")),
        s("emu.glVendor", "GPU a 32-bit game is told it has", ShortcutSection.COMPATIBILITY, linux = listOf("linuxGlVendor")),
        // Input
        s("input.mode", "Input mode", ShortcutSection.INPUT, linux = listOf("linuxTouchMode", "simTouchScreen"), windows = listOf("touchInputMode"),
            note = "simTouchScreen is the older key, kept in step with linuxTouchMode"),
        s("input.controls", "Controls Profile", ShortcutSection.INPUT, linux = listOf("controlsProfile", "inputControlsProfile"), windows = listOf("controlsProfile", "inputControlsProfile"),
            note = "ControlsCatalog: a profile's number, game:<adapter>/<layout>, or none; inputControlsProfile is the older key (a name)"),
        s("input.keyboard", "Keyboard button on the screen", ShortcutSection.INPUT, linux = listOf("linuxKeyboardButton")),
        s("input.autoKeyboard", "Open the keyboard when a text field is tapped", ShortcutSection.INPUT, linux = listOf("linuxAutoKeyboard")),
        // Environment
        s("env.variables", "Environment variables", ShortcutSection.ENVIRONMENT, linux = listOf("envVars"), windows = listOf("envVars")),
        // Advanced
        s("launch.args", "Exec Arguments", ShortcutSection.ADVANCED, linux = listOf("launchOptions"), windows = listOf("execArgs"),
            note = "Linux's text may be in the Steam style: NAME=value %command% arguments"),
        s("cpu.cores", "Processor Affinity", ShortcutSection.ADVANCED, linux = listOf("cpuList"), windows = listOf("cpuList")),
        // The stored marker of a shortcut that has its own settings
        s("own", "(marker)", ShortcutSection.ADVANCED, linux = listOf("linuxOwnSettings"), hidden = true, note = "set by the editor; says the shortcut no longer follows its container"),
    )

    /** Every key some row of the catalog stores for a Linux shortcut. */
    val linuxKeys: Set<String> get() = all.flatMap { it.linuxKeys }.toSet()

    /**
     * Keys of a Linux shortcut file that are not editor rows: written by the program, the in-game panel or a game feature, or the shortcut's own data.
     * A key found in a shortcut file must be in [linuxKeys] or here.
     */
    val otherKeys: Set<String> = setOf(
        "linuxSettingsVersion", "customCoverArtPath", "lastRunAt", "nativeFpsLimit", "experimentalFrameCoordination", "graphicsSharpness",
        "graphicsPostFXMode", "graphicsColorMode", "fileCache", "perfPriority", "perfPrimeCores", "perfSustained", "perfBigCores", "perfGpuTurbo", "perfCpuHints",
        "beamng", "beamngearth", "beamngearthCacheGb", "beammp", "linuxProotMode", "linuxNoProot", "linuxFexGl32", "disableMouse",
    )
}
