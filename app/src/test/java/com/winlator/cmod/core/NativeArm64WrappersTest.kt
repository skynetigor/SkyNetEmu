package com.winlator.cmod.core

import com.winlator.cmod.core.WindowsExecutable.Architecture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which DXVK/VKD3D builds a native Windows ARM64 game may use, and when its launch must refuse the settings. */
class NativeArm64WrappersTest {
    @Test fun aRegistryNameDecidesForABuildThatIsNotInstalled() {
        assertTrue(NativeArm64Wrappers.isNativeBuild("1.14.1-sarek-arm64-generic-52a1b17", null))
        assertTrue(NativeArm64Wrappers.isNativeBuild("3.1.1-aarch64", null))
        assertFalse("ARM64EC is not loadable by a pure ARM64 process", NativeArm64Wrappers.isNativeBuild("3.1.1-arm64ec", null))
        assertFalse(NativeArm64Wrappers.isNativeBuild("2.4.1-arm64ec-gplasync", null))
        assertFalse("x86_64", NativeArm64Wrappers.isNativeBuild("2.3.1", null))
        assertFalse("x86_64", NativeArm64Wrappers.isNativeBuild("1.11.1-sarek", null))
    }

    @Test fun aNativeNameIsHiddenFromTheX86AndArm64EcLists() {
        assertTrue(NativeArm64Wrappers.isNativeName("1.14.1-sarek-arm64"))
        assertTrue(NativeArm64Wrappers.isNativeName("3.1.1-AARCH64"))
        assertFalse(NativeArm64Wrappers.isNativeName("3.1.1-arm64ec"))
        assertFalse(NativeArm64Wrappers.isNativeName("v3.1.1-gplasync-arm64ec"))
        assertFalse(NativeArm64Wrappers.isNativeName("1.11.1-sarek"))
    }

    @Test fun anInstalledBuildIsJudgedByItsFilesNotItsName() {
        assertTrue(NativeArm64Wrappers.isNativeBuild("1.0", listOf(Architecture.ARM64, Architecture.ARM64)))
        assertTrue("ARM64X carries an ARM64 view", NativeArm64Wrappers.isNativeBuild("1.0", listOf(Architecture.ARM64X)))
        assertFalse("named arm64 but the DLLs are ARM64EC/x64", NativeArm64Wrappers.isNativeBuild("x-arm64", listOf(Architecture.X86_64)))
        assertFalse(NativeArm64Wrappers.isNativeBuild("x-arm64", listOf(Architecture.ARM64, Architecture.X86_64)))
        assertFalse("an unreadable DLL", NativeArm64Wrappers.isNativeBuild("x-arm64", listOf(Architecture.ARM64, Architecture.UNKNOWN)))
        assertFalse("no system32 DLLs to judge", NativeArm64Wrappers.isNativeBuild("x-arm64", emptyList()))
        assertTrue("the files win over an ARM64EC-looking name", NativeArm64Wrappers.isNativeBuild("3.1.1-arm64ec", listOf(Architecture.ARM64)))
    }

    private val none: (String, String) -> Boolean = { _, _ -> false }
    private val allNative: (String, String) -> Boolean = { _, _ -> true }

    @Test fun wineD3DAlwaysLaunches() {
        assertNull(NativeArm64Wrappers.launchProblem("wined3d", "", "", false, none))
        assertNull(NativeArm64Wrappers.launchProblem("wined3d", "2.3.1", "2.14.1", false, none))
        assertNull("None is no wrapper", NativeArm64Wrappers.launchProblem("none", "2.3.1", "2.14.1", false, none))
    }

    @Test fun nativeWindowsComponentsStillRefuse() {
        assertNotNull(NativeArm64Wrappers.launchProblem("wined3d", "", "", true, allNative))
        assertNotNull(NativeArm64Wrappers.launchProblem("dxvk+vkd3d", "1.14.1-arm64", "None", true, allNative))
    }

    @Test fun dxvkNeedsAnInstalledNativeBuild() {
        val installed = setOf("DXVK:1.14.1-arm64")
        val probe: (String, String) -> Boolean = { type, version -> "$type:$version" in installed }
        assertNull(NativeArm64Wrappers.launchProblem("dxvk+vkd3d", "1.14.1-arm64", "None", false, probe))
        assertNotNull("the bundled x86_64 default", NativeArm64Wrappers.launchProblem("dxvk+vkd3d", "2.3.1", "None", false, probe))
        assertNotNull("not installed", NativeArm64Wrappers.launchProblem("dxvk+vkd3d", "1.14.1-arm64", "None", false, none))
        assertNotNull("no version chosen", NativeArm64Wrappers.launchProblem("dxvk+vkd3d", "", "None", false, probe))
    }

    @Test fun vkd3dIsOptionalButMustBeNativeWhenChosen() {
        val probe: (String, String) -> Boolean = { type, version -> type == "DXVK" || version == "3.0-arm64" }
        assertNull(NativeArm64Wrappers.launchProblem("dxvk+vkd3d", "1.14.1-arm64", "None", false, probe))
        assertNull(NativeArm64Wrappers.launchProblem("dxvk+vkd3d", "1.14.1-arm64", "", false, probe))
        assertNull(NativeArm64Wrappers.launchProblem("dxvk+vkd3d", "1.14.1-arm64", "3.0-arm64", false, probe))
        assertNotNull(NativeArm64Wrappers.launchProblem("dxvk+vkd3d", "1.14.1-arm64", "2.14.1", false, probe))
    }

    @Test fun anyOtherWrapperIsRefused() {
        assertNotNull(NativeArm64Wrappers.launchProblem("d8vk-1.0", "", "", false, allNative))
    }

    @Test fun theExplanationSaysWhyAChoiceIsMissing() {
        assertTrue(NativeArm64Wrappers.explanation(false).contains("x86_64 or ARM64EC"))
        assertTrue(NativeArm64Wrappers.explanation(true).contains("native ARM64"))
        assertEquals(listOf("WineD3D"), NativeArm64Wrappers.wrapperEntries(listOf("WineD3D", "DXVK+VKD3D"), false))
        assertEquals(listOf("WineD3D", "DXVK+VKD3D"), NativeArm64Wrappers.wrapperEntries(listOf("WineD3D", "DXVK+VKD3D"), true))
    }
}
