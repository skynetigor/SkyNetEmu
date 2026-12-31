package com.skynetemu.app.launch

/**
 * What the Vulkan wrapper's environment is made of besides the facts in the driver config: the things that differ between a Windows and a
 * Linux session, or that need the device.
 *
 * The two lambdas are only called when a rule needs them (they read the device).
 */
data class WrapperEnvironmentFacts(
    /** The shortcut's or container's graphics driver config, parsed. A missing or empty key means the default of [WrapperEnvironment.DEFAULTS]. */
    val config: Map<String, String?>,
    /** The patch number of the Vulkan version the wrapper reports: Windows asks the driver, Linux keeps the one of its ICD (`289`). */
    val vulkanPatch: String,
    /** DXVK 1.11.1-sarek asks the real device name, so the GPU name is not spoofed for it. Never true on Linux. */
    val spoofGpuName: Boolean = true,
    /** Windows hands the memory limit to the wrapper; Linux has its own budget layer for it (`LinuxGpuMemory`) and does not. */
    val limitMemory: Boolean = true,
    /** The "use DRI3" preference is off: the present path is software. */
    val dri3Disabled: Boolean = false,
    /** Whether the device GPU is a Qualcomm one (vendor 0x5143): its driver has no compute BCn path. */
    val qualcomm: () -> Boolean = { false },
    /** The device id and the vendor id the GPU name stands for (from `gpu_cards.json`). */
    val gpuIdentity: (String) -> Pair<String, String> = { "" to "" },
    /** The game's driver decodes BCn textures itself (RADV, PanVK): the automatic emulation stays off, on top of RADV's it leaves games black. */
    val nativeBcn: Boolean = false,
    /** Extensions that do not work with the game's driver on this GPU: hidden besides the ones the user disabled. */
    val disabledExtensions: List<String> = emptyList(),
    /** What the catalog says this driver needs on this GPU. */
    val driverVariables: Map<String, String> = emptyMap(),
    /**
     * A native Linux game: where "auto" converts BC textures, the wrapper does it, into ASTC. The compute layer Windows sessions use there ended BeamNG on a
     * Mali, and uncompressed textures of a large map do not fit into a phone's memory.
     */
    val compactTextures: Boolean = false,
)

/**
 * The graphics driver config of a shortcut turned into the Vulkan wrapper's environment: one mapping for a Windows and a Linux session, moved
 * out of `WindowsEnvironmentSetup` as it was (the tests compare it with a copy of the old code over every combination of the keys).
 * Two things are new: a key that is missing or empty has its default (the Windows editor writes every key, a Linux shortcut may have none),
 * and the software-present flag and Sync Frame are combined in one `MESA_VK_WSI_DEBUG` (`sw,forcesync`) where the old code let the second
 * replace the first.
 */
object WrapperEnvironment {
    /** What each key means when it is not in the config: the Windows editor's defaults. */
    val DEFAULTS: Map<String, String> = linkedMapOf(
        "vulkanVersion" to "1.3",
        "blacklistedExtensions" to "",
        "gpuName" to "Device",
        "maxDeviceMemory" to "0",
        "presentMode" to "mailbox",
        "resourceType" to "auto",
        "syncFrame" to "0",
        "disablePresentWait" to "0",
        "bcnEmulation" to "auto",
        "bcnEmulationType" to "compute",
        "bcnEmulationCache" to "0",
    )

    private fun value(config: Map<String, String?>, key: String): String {
        val v = config[key]
        // An empty value is a real value for the extension list (none disabled); for the others it is "not chosen".
        if (v == null) return DEFAULTS.getValue(key)
        if (v.isEmpty() && key != "blacklistedExtensions") return DEFAULTS.getValue(key)
        return v
    }

    /** The wrapper's variables, in the order the Windows launch wrote them. */
    @JvmStatic
    fun entries(f: WrapperEnvironmentFacts): LinkedHashMap<String, String> {
        val out = LinkedHashMap<String, String>()
        val c = f.config

        out["WRAPPER_VK_VERSION"] = value(c, "vulkanVersion") + "." + f.vulkanPatch
        val disabled = value(c, "blacklistedExtensions")
        out["WRAPPER_EXTENSION_BLACKLIST"] = if (f.disabledExtensions.isEmpty()) disabled
            else (disabled.split(",").filter { it.isNotEmpty() } + f.disabledExtensions).distinct().joinToString(",")

        val gpuName = value(c, "gpuName")
        if (gpuName != "Device" && f.spoofGpuName) {
            val (deviceId, vendorId) = f.gpuIdentity(gpuName)
            out["WRAPPER_DEVICE_NAME"] = gpuName
            out["WRAPPER_DEVICE_ID"] = deviceId
            out["WRAPPER_VENDOR_ID"] = vendorId
        }

        val maxDeviceMemory = value(c, "maxDeviceMemory")
        if (f.limitMemory && (maxDeviceMemory.toIntOrNull() ?: 0) > 0) out["WRAPPER_VMEM_MAX_SIZE"] = maxDeviceMemory

        val presentMode = value(c, "presentMode")
        if (presentMode.contains("immediate")) out["WRAPPER_MAX_IMAGE_COUNT"] = "1"
        out["MESA_VK_WSI_PRESENT_MODE"] = presentMode

        out["WRAPPER_RESOURCE_TYPE"] = value(c, "resourceType")

        val wsiDebug = ArrayList<String>(2)
        if (f.dri3Disabled) wsiDebug.add("sw")
        if (value(c, "syncFrame") == "1") wsiDebug.add("forcesync")
        if (wsiDebug.isNotEmpty()) out["MESA_VK_WSI_DEBUG"] = wsiDebug.joinToString(",")

        out["WRAPPER_DISABLE_PRESENT_WAIT"] = value(c, "disablePresentWait")

        val bcnEmulation = value(c, "bcnEmulation")
        val compute = value(c, "bcnEmulationType") == "compute"
        when (if (bcnEmulation == "auto" && f.nativeBcn) "none" else bcnEmulation) {
            "auto" -> {
                if (f.compactTextures && !f.qualcomm()) out["WRAPPER_BCN_ASTC"] = "4"
                else if (compute && !f.qualcomm()) {
                    out["ENABLE_BCN_COMPUTE"] = "1"
                    out["BCN_COMPUTE_AUTO"] = "1"
                }
                out["WRAPPER_EMULATE_BCN"] = "3"
            }
            "full" -> {
                if (compute && !f.qualcomm()) {
                    out["ENABLE_BCN_COMPUTE"] = "1"
                    out["BCN_COMPUTE_AUTO"] = "0"
                }
                out["WRAPPER_EMULATE_BCN"] = "2"
            }
            "none" -> out["WRAPPER_EMULATE_BCN"] = "0"
            else -> out["WRAPPER_EMULATE_BCN"] = "1"
        }

        out["WRAPPER_USE_BCN_CACHE"] = value(c, "bcnEmulationCache")
        out.putAll(f.driverVariables)
        return out
    }
}
