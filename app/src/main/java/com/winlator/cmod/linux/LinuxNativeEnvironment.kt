package com.winlator.cmod.linux

import android.content.Context
import com.skynetemu.app.launch.linux.AdrenotoolsDriverFacts
import com.skynetemu.app.launch.linux.NativeEnvironment
import com.skynetemu.app.launch.linux.NativeEnvironmentFacts
import com.winlator.cmod.container.Container
import com.winlator.cmod.contentdialog.GraphicsDriverConfigDialog
import com.winlator.cmod.contentdialog.WineD3DConfigDialog
import com.winlator.cmod.contents.AdrenotoolsManager
import com.winlator.cmod.core.EnvVars
import com.winlator.cmod.core.GPUInformation
import com.winlator.cmod.core.GpuDriverType
import com.winlator.cmod.SettingsFragment
import com.winlator.cmod.xenvironment.ImageFs
import java.io.File

/**
 * The edge of the Android-libc base environment (`LinuxBionicSession.nativeEnvironment`): the two impure things (installing the graphics
 * runtime, writing the wrapper ICD), the reads (device GPU type, the driver the container chose, the files that decide an entry), and then
 * the pure [NativeEnvironment] over those facts. The order of the impure steps is the old one: install, ICD, then the driver reads.
 */
object LinuxNativeEnvironment {
    @JvmStatic
    fun build(context: Context, imageFs: ImageFs, container: Container, home: File): EnvVars {
        val env = EnvVars()
        for ((name, value) in NativeEnvironment.environment(readFacts(context, imageFs, container, home))) env.put(name, value)
        return env
    }

    @JvmStatic
    fun readFacts(context: Context, imageFs: ImageFs, container: Container, home: File): NativeEnvironmentFacts {
        LinuxBionicSession.ensureGraphicsRuntime(context, imageFs)
        val sysvshm = File(imageFs.libDir, "libandroid-sysvshm.so")
        val icd = LinuxBionicSession.writeIcd(context, imageFs)
        val graphics = GraphicsDriverConfigDialog.parseGraphicsDriverConfig(container.graphicsDriverConfig)
        val systemDriver = GpuDriverType.forDevice(context) == GpuDriverType.SYSTEM
        val driverId = NativeEnvironment.driverId(graphics, systemDriver)
        var driver: AdrenotoolsDriverFacts? = null
        if (NativeEnvironment.usesDriver(driverId)) driver = readDriver(context, imageFs, driverId!!)
        return NativeEnvironmentFacts(
            home = home.path,
            imageFsRoot = imageFs.rootDir.path,
            imageFsLibDir = imageFs.libDir.path,
            displayNumber = LinuxSession.displayNumber(),
            sysvshmLibrary = if (sysvshm.exists()) sysvshm.path else null,
            wrapperIcd = icd?.path,
            graphics = LinkedHashMap(graphics),
            systemDriver = systemDriver,
            driver = driver,
            qualcomm = { deviceIsQualcomm() },
            gpuIdentity = { name ->
                WineD3DConfigDialog.getDeviceIdFromGPUName(context, name) to WineD3DConfigDialog.getVendorIdFromGPUName(context, name)
            },
        )
    }

    /** The device GPU's vendor is Qualcomm (the BCn compute path has no use there). A JVM without the native library (a host test) has no GPU: no. */
    private fun deviceIsQualcomm(): Boolean = try {
        GPUInformation.getVendorID(null, null) == 0x5143
    } catch (e: LinkageError) {
        false
    }

    /** What `AdrenotoolsManager.setDriverById` would put into the environment, read without putting it (reads only). */
    private fun readDriver(context: Context, imageFs: ImageFs, id: String): AdrenotoolsDriverFacts? {
        val drivers = AdrenotoolsManager(context)
        if (!(drivers.isFromResources(id) || drivers.enumarateInstalledDrivers().contains(id))) return null
        val library = drivers.getLibraryName(id)
        if (library == "") return null
        val winlator = File(SettingsFragment.DEFAULT_WINLATOR_PATH)
        val redirect = if (File(winlator, "qgl_config.txt").exists()) winlator.absolutePath + "/" else null
        return AdrenotoolsDriverFacts(drivers.getDriverPath(id), imageFs.libDir.toString(), library, redirect)
    }
}
