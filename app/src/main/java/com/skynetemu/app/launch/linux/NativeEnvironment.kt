package com.skynetemu.app.launch.linux

import com.skynetemu.app.display.DisplayServers
import com.skynetemu.app.display.GuestDisplayEnv
import com.skynetemu.app.launch.WrapperEnvironment
import com.skynetemu.app.launch.WrapperEnvironmentFacts
import com.skynetemu.core.api.LaunchContext
import com.skynetemu.core.api.LaunchPhase
import com.skynetemu.core.api.LaunchPlanBuilder
import com.skynetemu.core.api.LaunchStep
import com.skynetemu.core.api.PluginId
import com.skynetemu.core.api.SettingsResolver
import com.skynetemu.core.api.SettingsView
import com.skynetemu.core.api.Writer
import com.winlator.cmod.xconnector.UnixSocketConfig

/**
 * A graphics driver (Turnip build) the container chose, as the device reports it: the three variables the adrenotools loader reads, and
 * the redirect folder when the developer's `qgl_config.txt` exists. Null in [NativeEnvironmentFacts.driver] when no driver is used.
 */
data class AdrenotoolsDriverFacts(
    val driverPath: String,
    val hooksPath: String,
    val libraryName: String,
    val redirectDir: String?,
)

/**
 * What the Android-libc base environment needs to know about the device, as plain data (built at the edge by
 * `com.winlator.cmod.linux.LinuxNativeEnvironment`, which also does the three impure things before: installing the graphics runtime,
 * writing the wrapper's ICD file and reading the driver).
 */
data class NativeEnvironmentFacts(
    val home: String,
    val imageFsRoot: String,
    val imageFsLibDir: String,
    /** `LinuxSession.displayNumber()`. */
    val displayNumber: Int,
    /** The SysV shared memory preload when `libandroid-sysvshm.so` exists, else null. */
    val sysvshmLibrary: String?,
    /** The ICD file written for the wrapper, null when there is no wrapper library or the write failed. */
    val wrapperIcd: String?,
    /** The container's graphics driver config, parsed: `version` picks the driver, the rest is what `WrapperEnvironment` maps. */
    val graphics: Map<String, String>,
    /** The phone's own driver is the only one for this GPU (`RendererDriverCatalog.systemOnly`): the driver choice is ignored. */
    val systemDriver: Boolean,
    val driver: AdrenotoolsDriverFacts?,
    /** Whether the device GPU is a Qualcomm one; asked only when the BCn compute path is chosen. */
    val qualcomm: () -> Boolean = { false },
    /** The device id and vendor id a GPU name stands for; asked only when a GPU name is chosen. */
    val gpuIdentity: (String) -> Pair<String, String> = { "" to "" },
    /** See the fields of the same names in [WrapperEnvironmentFacts]. */
    val nativeBcn: Boolean = false,
    val disabledExtensions: List<String> = emptyList(),
    val driverVariables: Map<String, String> = emptyMap(),
)

/**
 * The base environment of the Android-libc Linux sessions (L4, L5, L6): user, folders, display, audio, the Vulkan wrapper and the driver.
 * This is `LinuxBionicSession.nativeEnvironment` as a pure function of [NativeEnvironmentFacts], with the entries in the same order.
 */
object NativeEnvironment {
    const val STEP_ID = "native-environment"

    /** The patch number of the Vulkan version of the wrapper's ICD file (`api_version` 1.3.289). */
    const val WRAPPER_VK_PATCH = "289"

    /** The driver id the container's config selects once the device's own driver rules are applied; null or "System" means none. */
    @JvmStatic
    fun driverId(graphics: Map<String, String>, systemDriver: Boolean): String? =
        if (systemDriver) "System" else graphics["version"]

    /** The game's driver on an Adreno: the one its settings name ([chosen]), or with none or "auto" there the one the screen [renderer] uses. */
    @JvmStatic
    fun gameDriver(chosen: String?, renderer: String?): String =
        if (chosen.isNullOrEmpty() || chosen.equals("auto", ignoreCase = true)) renderer.orEmpty() else chosen

    /** Whether [driverId] asks for a driver build to be loaded. */
    @JvmStatic
    fun usesDriver(driverId: String?): Boolean = driverId != null && driverId.isNotEmpty() && "System" != driverId

    /** The wrapper's ICD file: names the library by the absolute path of this app's copy. */
    @JvmStatic
    fun wrapperIcdJson(wrapperLibrary: String): String =
        "{\n  \"ICD\": {\n    \"api_version\": \"1.3.289\",\n    \"library_path\": \"" + wrapperLibrary + "\"\n  },\n  \"file_format_version\": \"1.0.0\"\n}\n"

    /** Writes the entries through [plan] (the active writer owns them). */
    @JvmStatic
    fun apply(f: NativeEnvironmentFacts, plan: LaunchPlanBuilder) {
        val root = f.imageFsRoot
        plan.setEnv("HOME", f.home)
        plan.setEnv("USER", "xuser")
        plan.setEnv("LANG", "C.UTF-8")
        plan.setEnv("TMPDIR", "$root/usr/tmp")
        plan.setEnv("XDG_RUNTIME_DIR", "$root/usr/tmp")
        plan.setEnv("XDG_DATA_DIRS", "$root/usr/share")
        plan.setEnv("XDG_CONFIG_DIRS", "$root/usr/etc/xdg")
        plan.setEnv("PATH", "$root/usr/bin:/system/bin")
        DisplayServers.linuxIntegration().contribute(GuestDisplayEnv(GuestDisplayEnv.Part.ENDPOINT, GuestDisplayEnv.Target.PROCESS, displayNumber = f.displayNumber), plan)
        plan.setEnv("LD_LIBRARY_PATH", f.imageFsLibDir + ":/system/lib64")
        plan.setEnv("FONTCONFIG_PATH", "$root/usr/etc/fonts")
        plan.setEnv("ALSA_CONFIG_PATH", "$root/usr/share/alsa/alsa.conf:$root/usr/etc/alsa/conf.d/android_aserver.conf")
        plan.setEnv("ALSA_PLUGIN_DIR", "$root/usr/lib/alsa-lib")
        plan.setEnv("SSL_CERT_FILE", "$root/usr/etc/tls/cert.pem")
        plan.setEnv("SSL_CERT_DIR", "$root/usr/etc/tls/certs")
        plan.setEnv("PULSE_SERVER", root + UnixSocketConfig.PULSE_SERVER_PATH)
        plan.setEnv("ANDROID_SYSVSHM_SERVER", root + UnixSocketConfig.SYSVSHM_SERVER_PATH)
        f.sysvshmLibrary?.let { plan.setEnv("LD_PRELOAD", it) }
        f.wrapperIcd?.let { plan.setEnv("VK_ICD_FILENAMES", it) }
        plan.setEnv("VK_LAYER_PATH", "$root/usr/share/vulkan/implicit_layer.d:$root/usr/share/vulkan/explicit_layer.d")
        plan.setEnv("WRAPPER_LAYER_PATH", "$root/usr/lib")
        plan.setEnv("WRAPPER_CACHE_PATH", "$root/usr/var/cache")
        // The driver fact is empty when the id says no driver (or the device could not supply it).
        f.driver?.takeIf { usesDriver(driverId(f.graphics, f.systemDriver)) }?.let {
            plan.setEnv("ADRENOTOOLS_DRIVER_PATH", it.driverPath)
            plan.setEnv("ADRENOTOOLS_HOOKS_PATH", it.hooksPath)
            plan.setEnv("ADRENOTOOLS_DRIVER_NAME", it.libraryName)
            it.redirectDir?.let { dir -> plan.setEnv("ADRENOTOOLS_REDIRECT_DIR", dir) }
        }
        // The wrapper's variables from the driver config, the same mapping a Windows session uses. Linux keeps the Vulkan patch number of its ICD
        // file and its own memory budget layer (the limit is not handed to the wrapper).
        val wrapper = WrapperEnvironment.entries(WrapperEnvironmentFacts(
            config = f.graphics, vulkanPatch = WRAPPER_VK_PATCH, spoofGpuName = true, limitMemory = false, dri3Disabled = false,
            qualcomm = f.qualcomm, gpuIdentity = f.gpuIdentity,
            nativeBcn = f.nativeBcn, disabledExtensions = f.disabledExtensions, driverVariables = f.driverVariables, compactTextures = true,
        ))
        for ((name, value) in wrapper) plan.setEnv(name, value)
    }

    /** The environment as an ordered map, planned on its own (for the code that still wants an `EnvVars`). */
    @JvmStatic
    fun environment(f: NativeEnvironmentFacts): Map<String, String> {
        val builder = LaunchPlanBuilder()
        builder.asWriter(Writer(PluginId(STEP_ID), LaunchPhase.ENVIRONMENT, 0)) { apply(f, this) }
        return builder.build().environment
    }
}

/** The one-step form of [NativeEnvironment] over any context: the facts are fixed when the step is made. */
class NativeEnvironmentStep(private val facts: NativeEnvironmentFacts) : LaunchStep {
    override fun apply(context: LaunchContext, plan: LaunchPlanBuilder) = NativeEnvironment.apply(facts, plan)
}
