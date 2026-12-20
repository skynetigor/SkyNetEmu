package com.skynetemu.app.launch.linux

import com.skynetemu.core.api.PlanEffect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rules of the Cross86 plan. The inputs are literal: the planner reads nothing, so these tests touch no file and need no Android. */
class Cross86BionicPlanTest {
    private val files = "/data/user/0/com.winlator.cmod.dev/files"
    private val home = "$files/containers/1/linux-home"
    private val imagefs = "$files/imagefs"
    private val rootfs = "$files/linux-rootfs/rootfs-a"
    private val lib = "/data/app/~~abc==/com.winlator.cmod.dev-xyz==/lib/arm64"
    private val shims = listOf("libskyplatform_x64.so", "libskypathmap_x64.so", "libskyshim_x64.so").map { "$files/linux-shim/$it" }

    private fun inputs(
        guestEnv: Map<String, String> = linkedMapOf("DISPLAY" to ":0", "LANG" to "C.UTF-8", "LD_LIBRARY_PATH" to "/root/lib:/usr/lib"),
        cpuList: String? = null,
        arguments: List<String> = listOf("-nosteam"),
        preset: String = "",
        nativePresent: Boolean = false,
    ) = Cross86BionicInputs(
        executable = "$home/Game/Game.x64", arguments = arguments, guestEnv = guestEnv, home = home, filesDir = files, imageFsRoot = imagefs,
        rootfsDir = rootfs, loader = "$files/linux-emulators/cross86-a/bin/loader-linux", launchParent = "$files/linux-bionic/bionic-launch-parent",
        guestShims = shims, libraries = "$home/Game:/root/lib:/usr/lib",
        hostBaseEnv = linkedMapOf(
            "HOME" to home, "LD_LIBRARY_PATH" to "$imagefs/usr/lib:/system/lib64", "LD_PRELOAD" to "$imagefs/usr/lib/libandroid-sysvshm.so",
            "VK_ICD_FILENAMES" to "$files/linux-bionic/wrapper_icd.json", "PULSE_SERVER" to "$imagefs/tmp/.sound/PA0",
            "ADRENOTOOLS_DRIVER_PATH" to "$files/contents/adrenotools/turnip/",
        ),
        nativeLibDir = lib, cacheDir = "$files/../cache", externalStorage = "/storage/emulated/0", cpuList = cpuList,
        gameRoot = "", resolvedGameRoot = null, existingDirectories = emptySet(), preset = preset,
        nativePresent = nativePresent,
    )

    @Test
    fun nativePresentLeavesMesaToPresentThroughDri3() {
        val native = Cross86BionicPlanner.plan(inputs(nativePresent = true)).environment
        assertFalse("software present must not be forced", "MESA_VK_WSI_DEBUG" in native)
        assertEquals("vtest", native["VN_DEBUG"])
        assertEquals("sw", Cross86BionicPlanner.plan(inputs(nativePresent = false)).environment["MESA_VK_WSI_DEBUG"])
    }

    @Test
    fun aDeveloperValueOfTheWsiDebugVariableWinsInBothModes() {
        val env = linkedMapOf("DISPLAY" to ":0", "MESA_VK_WSI_DEBUG" to "linear")
        assertEquals("linear", Cross86BionicPlanner.plan(inputs(guestEnv = env, nativePresent = false)).environment["MESA_VK_WSI_DEBUG"])
        assertEquals("linear", Cross86BionicPlanner.plan(inputs(guestEnv = env, nativePresent = true)).environment["MESA_VK_WSI_DEBUG"])
    }

    @Test
    fun thePresetReachesTheLoaderAsCross86Preset() {
        assertEquals("performance", Cross86BionicPlanner.plan(inputs(preset = "performance")).environment["CROSS86_PRESET"])
        assertEquals("strict", Cross86BionicPlanner.plan(inputs(preset = "strict")).environment["CROSS86_PRESET"])
    }

    @Test
    fun noPresetLeavesTheLoadersDefault() {
        assertFalse("CROSS86_PRESET" in Cross86BionicPlanner.plan(inputs()).environment)
    }

    @Test
    fun aPresetTheSessionAlreadyCarriesWinsOverTheChosenOne() {
        val env = Cross86BionicPlanner.plan(inputs(guestEnv = linkedMapOf("DISPLAY" to ":0", "CROSS86_PRESET" to "compat"), preset = "performance")).environment
        assertEquals("compat", env["CROSS86_PRESET"])
    }

    @Test
    fun onlyThePresetsTheLoaderKnowsAreOffered() {
        assertEquals(listOf("", "performance", "compat", "strict"), com.winlator.cmod.linux.Cross86Presets.CHOICES.keys.toList())
        assertEquals("", com.winlator.cmod.linux.Cross86Presets.valid("turbo"))
        assertEquals("", com.winlator.cmod.linux.Cross86Presets.valid(null))
        assertEquals("compat", com.winlator.cmod.linux.Cross86Presets.valid("compat"))
    }

    @Test
    fun theCommandIsLaunchParentEnvPreloadLoaderProgramArguments() {
        val plan = Cross86BionicPlanner.plan(inputs())
        assertEquals(
            listOf(
                "$files/linux-bionic/bionic-launch-parent", "/system/bin/env", "LD_PRELOAD=" + shims.joinToString(":"),
                "$files/linux-emulators/cross86-a/bin/loader-linux", "$home/Game/Game.x64", "-nosteam",
            ),
            plan.arguments,
        )
        assertEquals("cross86_bionic", plan.mode)
        assertEquals("$home/Game", plan.workingDirectory)
    }

    @Test
    fun theProgramEnvironmentHasNoHostPreloadNoEmulatorSettingsAndNoThunkDriver() {
        val env = Cross86BionicPlanner.plan(
            inputs(
                linkedMapOf(
                    "DISPLAY" to ":0", "FEX_ROOTFS" to "x", "BOX64_LOG" to "1", "SKY_FEX_THUNKCONFIG32" to "y", "LD_PRELOAD" to "/x/y.so",
                    "VK_DRIVER_FILES" to "/thunk.json", "VK_ICD_FILENAMES" to "/thunk.json", "SKY_X86_EMULATOR" to "/fex", "TU_DEBUG" to "noconform",
                )
            )
        ).environment
        assertEquals(":0", env["DISPLAY"])
        assertEquals("noconform", env["TU_DEBUG"])
        for (name in listOf("FEX_ROOTFS", "BOX64_LOG", "SKY_FEX_THUNKCONFIG32", "LD_PRELOAD", "VK_DRIVER_FILES", "SKY_X86_EMULATOR"))
            assertFalse("$name must not reach the program", name in env)
        assertEquals("$rootfs/usr/share/vulkan/icd.d/virtio_icd.json", env["VK_ICD_FILENAMES"])
        assertEquals("vtest", env["VN_DEBUG"])
        assertEquals("$files/venus/vtest.sock", env["VTEST_SOCKET_NAME"])
        assertEquals("sw", env["MESA_VK_WSI_DEBUG"])
        assertEquals(rootfs, env["CROSS86_ROOTFS"])
    }

    @Test
    fun theProgramDoesNotSeeTheHostLibrariesOrTheHostVulkanDriver() {
        val env = Cross86BionicPlanner.plan(inputs()).environment
        assertEquals("$home/Game:/root/lib:/usr/lib", env["LD_LIBRARY_PATH"])
        assertNull(env["ADRENOTOOLS_DRIVER_PATH"])
        assertEquals("$imagefs/usr/tmp", env["XDG_RUNTIME_DIR"])
        assertEquals("$imagefs/usr/tmp/.X11-unix", env["SKY_DIRECT_X11"])
        assertEquals("$rootfs/dev/shm", env["SKY_PATHMAP_SHM"])
        assertEquals("$imagefs/tmp/.sound/PA0", env["PULSE_SERVER"])
        assertEquals(home, env["HOME"])
    }

    @Test
    fun theVenusServerGetsTheHostDriverEnvironmentWithPlatformTlsFirstAndItsOwnLibraryLast() {
        val env = Cross86Venus.hostEnvironment(inputs(linkedMapOf("TU_DEBUG" to "noconform", "FEX_X" to "1", "tu_allow_concurrent_binning" to "true")))
        assertEquals("$files/linux-cross86/platform-tls:$imagefs/usr/lib:/system/lib64:$lib", env["LD_LIBRARY_PATH"])
        assertEquals("$files/linux-bionic/wrapper_icd.json", env["VK_ICD_FILENAMES"])
        assertEquals("$files/contents/adrenotools/turnip/", env["ADRENOTOOLS_DRIVER_PATH"])
        assertEquals("$lib/libvirgl_render_server.so", env["RENDER_SERVER_EXEC_PATH"])
        assertFalse("LD_PRELOAD" in env)
        assertEquals("noconform", env["TU_DEBUG"])
        assertEquals("true", env["tu_allow_concurrent_binning"])
        assertFalse("FEX_X" in env)
    }

    @Test
    fun filesAreMadeBeforeTheProgramStarts() {
        val effects = Cross86BionicPlanner.plan(inputs()).effects.map { it.effect }
        assertTrue(PlanEffect.CreateDirectory("$rootfs/dev/shm") in effects)
        assertTrue(PlanEffect.EnsureSymlink("$files/linux-cross86/platform-tls/libcrypto.so", "/system/lib64/libcrypto.so") in effects)
        assertTrue(effects.any { it is PlanEffect.WriteFile && it.path == "$files/linux-cross86/alsa-pulse.conf" })
    }

    @Test
    fun aCpuListPinsTheProcess() {
        val pinned = Cross86BionicPlanner.plan(inputs(cpuList = "0,1,2,3,4,5")).arguments
        assertEquals(listOf("/system/bin/taskset", "3f"), pinned.take(2))
        assertEquals("$files/linux-bionic/bionic-launch-parent", pinned[2])
    }

    @Test
    fun theSessionsVariablesAreFilteredByName() {
        assertTrue(Cross86Environment.passes("DISPLAY"))
        assertTrue(Cross86Environment.passes("TU_DEBUG"))
        assertFalse(Cross86Environment.passes("FEX_THUNKCONFIG"))
        assertFalse(Cross86Environment.passes("VK_LAYER_PATH"))
        assertFalse(Cross86Environment.passes("LD_PRELOAD"))
    }
}
