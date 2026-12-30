package com.winlator.cmod.ui.shortcut

import com.skynetemu.app.features.FrameGenerationFeature
import com.skynetemu.app.features.HudFeature
import com.winlator.cmod.inputcontrols.ControlsCatalog
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.linux.LinuxBionicSession
import com.winlator.cmod.linux.LinuxDirectFexBridge
import com.winlator.cmod.linux.LinuxDriverManager
import com.winlator.cmod.linux.LinuxEmulator
import com.winlator.cmod.linux.LinuxEmulatorSetup
import com.winlator.cmod.linux.LinuxFex
import com.winlator.cmod.linux.LinuxGpuMemory
import com.winlator.cmod.linux.LinuxLaunchOptions
import com.winlator.cmod.linux.LinuxSession
import com.winlator.cmod.linux.LinuxShortcutDefaults

/**
 * What the Linux shortcut editor holds while it is open, with no UI in it: one text per stored setting, as the editor's fields have them (an empty text
 * is "not set"). [LinuxShortcutSave.writes] turns it into the extras the editor writes to the shortcut file, so the set of keys that a Linux shortcut
 * stores, and the rules for writing each, are one tested function instead of lines inside a composable.
 */
internal class LinuxShortcutValues(
    val options: String, val envVars: String, val runtimeId: String,
    /** A shortcut that is neither the Steam client nor a Steam game: its execution mode and bionic choice are the session's, never written here. */
    val nonSteam: Boolean,
    /** One entry per CPU core of the device: selected or not. */
    val cpuSelected: List<Boolean>,
    val fps: String, val hud: String, val size: String, val fit: String, val touch: String,
    val steamClient: String, val steamOffline: String, val upscaler: String,
    /** The settings the games add (their adapters declare them): extra to the value to store, or null to remove it. */
    val gameSettings: Map<String, String?>,
    val multiplier: String, val lsfgLayer: String, val lsfgPerformance: String, val lsfgPresent: String, val flowScale: String,
    /** The engine is written only when the user chose one in this editor. */
    val engineChanged: Boolean, val frameGenEngine: String,
    val profileId: String, val profileVersion: String, val noSteam: String, val gameRoot: String,
    val bionic: String, val directFex: String, val presetId: String,
    val emulatorChoice: String, val emulatorId: String, val emulatorPreset: String, val rootfsId: String, val fexPreset: String,
    val cross86Preset: String, val fexThunks: String, val glVendor: String,
    val tuSysmem: String, val isolateGameGpu: String,
    val rendererDriverId: String, val rendererPresentMode: String, val rendererFilterMode: String, val driverId: String, val androidGraphicsConfig: String, val gpuMemory: String,
    val glDriver: String, val vulkanPresent: String, val keyboardButton: String, val autoKeyboard: String,
    /** The on-screen controls (ControlsProfile.getKey), "" for the default. */
    val controlsProfile: String,
)

internal object LinuxShortcutSave {
    const val FIT = "fullscreenStretched"
    const val UPSCALER = "graphicsFilterMode"
    const val SIZE = "screenSize"
    const val CPU_LIST = "cpuList"
    const val FPS_PRESET = "graphicsFpsPreset"
    const val TOUCH_MODE = "linuxTouchMode"
    const val SIM_TOUCH = "simTouchScreen"
    const val CONTAINER_CONFIG = "containerConfig"
    const val RENDERER_DRIVER = "rendererDriverId"
    const val RENDERER_PRESENT_MODE = "rendererPresentMode"
    const val RENDERER_FILTER_MODE = "rendererFilterMode"
    const val GRAPHICS_DRIVER_CONFIG = "graphicsDriverConfig"

    /**
     * The extras the editor writes when it saves, in the order it writes them; a null value removes the extra. The keys written here, and the
     * rules (an empty text removes the extra; the touch mode also sets the older `simTouchScreen`; the cores are a comma list; the renderer driver
     * of a bionic session is always "auto") are what keeps an older shortcut, or an older app, reading the same file.
     */
    fun writes(v: LinuxShortcutValues): LinkedHashMap<String, String?> {
        val out = LinkedHashMap<String, String?>()
        // One line: the shortcut file keeps each extra on a line of its own.
        out[LinuxLaunchOptions.EXTRA] = v.options.replace('\n', ' ').trim().ifEmpty { null }
        out[LinuxLaunchOptions.EXTRA_ENV_VARS] = v.envVars.trim().ifEmpty { null }
        out[LinuxShortcutDefaults.RUNTIME] = v.runtimeId
        out[CPU_LIST] = v.cpuSelected.indices.filter { v.cpuSelected[it] }.joinToString(",")
        out[FPS_PRESET] = v.fps
        out[HudFeature.EXTRA_MODE] = v.hud
        out[SIZE] = v.size.trim().ifEmpty { null }
        out[FIT] = v.fit.ifEmpty { null }
        out[TOUCH_MODE] = v.touch
        out[SIM_TOUCH] = if (v.touch == "native") "1" else "0"
        out[LinuxSession.EXTRA_STEAM_MINIMAL] = v.steamClient.ifEmpty { null }
        out[LinuxSession.EXTRA_STEAM_OFFLINE] = v.steamOffline.ifEmpty { null }
        out[UPSCALER] = v.upscaler.ifEmpty { null }
        out.putAll(v.gameSettings)
        out[FrameGenerationFeature.EXTRA_MULTIPLIER] = v.multiplier.ifEmpty { null }
        out[FrameGenerationFeature.EXTRA_LAYER] = v.lsfgLayer
        out[FrameGenerationFeature.EXTRA_PERFORMANCE_MODE] = v.lsfgPerformance
        out[FrameGenerationFeature.EXTRA_PRESENT_MODE] = v.lsfgPresent
        out[FrameGenerationFeature.EXTRA_FLOW_SCALE] = v.flowScale.ifEmpty { null }
        if (v.engineChanged) out[FrameGenerationFeature.EXTRA_ENGINE] = v.frameGenEngine
        out[GameProfiles.EXTRA_PROFILE] = v.profileId.ifEmpty { null }
        out[GameProfiles.EXTRA_VERSION] = v.profileVersion.ifEmpty { null }
        out[GameProfiles.EXTRA_NO_STEAM] = v.noSteam.ifEmpty { null }
        out[GameProfiles.EXTRA_ROOT] = v.gameRoot.trim().ifEmpty { null }
        if (!v.nonSteam) out[LinuxBionicSession.EXTRA] = v.bionic.ifEmpty { null }
        out[LinuxDirectFexBridge.EXTRA] = v.directFex.ifEmpty { null }
        out[CONTAINER_CONFIG] = v.presetId.ifEmpty { null }
        out[LinuxEmulator.EXTRA_EMULATOR] = v.emulatorChoice.ifEmpty { null }
        out[LinuxEmulator.EXTRA_ID] = v.emulatorId.ifEmpty { null }
        out[LinuxEmulator.EXTRA_PRESET] = v.emulatorPreset.ifEmpty { null }
        out[LinuxEmulator.EXTRA_ROOTFS] = v.rootfsId.ifEmpty { null }
        out[LinuxEmulator.EXTRA_FEX_PRESET] = v.fexPreset.ifEmpty { null }
        out[LinuxEmulator.EXTRA_CROSS86_PRESET] = v.cross86Preset.ifEmpty { null }
        out[LinuxEmulator.EXTRA_FEX_THUNKS] = v.fexThunks.ifEmpty { null }
        out[LinuxFex.EXTRA_GL_VENDOR] = v.glVendor.ifEmpty { null }
        out[LinuxEmulatorSetup.EXTRA_TU_SYSMEM] = v.tuSysmem.ifEmpty { null }
        out[LinuxEmulatorSetup.EXTRA_ISOLATE_GAME_GPU] = v.isolateGameGpu
        // The screen renderer's driver: the user's own choice; empty is Auto (on bionic it is written as auto, as before). RendererChoice reads it.
        out[RENDERER_DRIVER] = v.rendererDriverId.ifEmpty { if (v.bionic == "1") "auto" else "" }
        out[RENDERER_PRESENT_MODE] = v.rendererPresentMode.ifEmpty { null }
        out[RENDERER_FILTER_MODE] = v.rendererFilterMode.ifEmpty { null }
        out[LinuxDriverManager.EXTRA_DRIVER] = v.driverId.ifEmpty { null }
        out[GRAPHICS_DRIVER_CONFIG] = v.androidGraphicsConfig.ifEmpty { null }
        out[LinuxGpuMemory.EXTRA] = v.gpuMemory
        out[LinuxSession.EXTRA_GL_DRIVER] = v.glDriver.ifEmpty { null }
        out[LinuxSession.EXTRA_VULKAN_PRESENT] = v.vulkanPresent.ifEmpty { null }
        out[LinuxSession.EXTRA_KEYBOARD_BUTTON] = v.keyboardButton.ifEmpty { null }
        out[LinuxSession.EXTRA_AUTO_KEYBOARD] = v.autoKeyboard.ifEmpty { null }
        out[ControlsCatalog.EXTRA] = v.controlsProfile.ifEmpty { null }
        out[ControlsCatalog.LEGACY_EXTRA] = null   // the older name of the same choice
        out[LinuxShortcutDefaults.EXTRA_OWN] = "1"
        return out
    }
}
