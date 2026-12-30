package com.winlator.cmod.linux

import com.winlator.cmod.linux.LinuxPackages.KIND_EMULATOR
import com.winlator.cmod.linux.LinuxPackages.KIND_ROOTFS
import org.junit.Assert.assertEquals
import org.junit.Test

class LinuxComponentsTest {
    private fun parts(machine: Int, choice: String, ready: Boolean = false, rootfsReady: Boolean = false, anyFex: Boolean = false, anyRootfs: Boolean = false) =
        LinuxComponents.emulatorParts(machine, choice, ready, rootfsReady, anyFex, anyRootfs)

    @Test
    fun aNamedBuildThatIsNotInstalledIsMissingEvenWhenAnotherOneIsThere() =
        assertEquals(listOf(KIND_EMULATOR to "box64"), parts(62, "box64", ready = false, rootfsReady = true, anyFex = true, anyRootfs = true))

    @Test
    fun box64NeedsNoRootFilesystem() = assertEquals(emptyList<Pair<String, String>>(), parts(62, "box64", ready = true))

    @Test
    fun fexNeedsBoth() {
        assertEquals(listOf(KIND_EMULATOR to "fex", KIND_ROOTFS to "fex"), parts(62, "fex"))
        assertEquals(listOf(KIND_ROOTFS to "fex"), parts(62, "fex", ready = true))
    }

    @Test
    fun a32BitProgramRunsOnFexWhateverIsChosen() {
        assertEquals(listOf(KIND_EMULATOR to "fex", KIND_ROOTFS to "fex"), parts(3, "box64", ready = true))
        assertEquals(emptyList<Pair<String, String>>(), parts(3, "box64", ready = true, anyFex = true, anyRootfs = true))
    }

    @Test
    fun anArm64ProgramNeedsNone() = assertEquals(emptyList<Pair<String, String>>(), parts(183, "fex"))

    @Test
    fun aProgramThatCannotBeToldGetsTheChosenEmulator() {
        assertEquals(listOf(KIND_EMULATOR to "box64"), parts(-1, "box64"))
        assertEquals(emptyList<Pair<String, String>>(), parts(-1, "none"))
    }
}
