package com.skynetemu.app.setup

import com.winlator.cmod.core.ExecutableKind
import com.winlator.cmod.core.WindowsExecutable.Architecture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgramSetupTest {
    @Test fun theProgramKindComesFromTheFileKindAndTheWindowsArchitecture() {
        assertEquals(ProgramKind.WINDOWS_X86_X64, ProgramKind.of(ExecutableKind.WINDOWS, Architecture.X86))
        assertEquals(ProgramKind.WINDOWS_X86_X64, ProgramKind.of(ExecutableKind.WINDOWS, Architecture.X86_64))
        assertEquals(ProgramKind.WINDOWS_X86_X64, ProgramKind.of(ExecutableKind.WINDOWS, Architecture.UNKNOWN))
        // ARM64EC and ARM64X entry points do not select the native route.
        assertEquals(ProgramKind.WINDOWS_X86_X64, ProgramKind.of(ExecutableKind.WINDOWS, Architecture.ARM64EC))
        assertEquals(ProgramKind.WINDOWS_X86_X64, ProgramKind.of(ExecutableKind.WINDOWS, Architecture.ARM64X))
        assertEquals(ProgramKind.WINDOWS_ARM64, ProgramKind.of(ExecutableKind.WINDOWS, Architecture.ARM64))
        assertEquals(ProgramKind.LINUX_X64, ProgramKind.of(ExecutableKind.LINUX_X64, Architecture.UNKNOWN))
        assertEquals(ProgramKind.LINUX_X86, ProgramKind.of(ExecutableKind.LINUX_X86, Architecture.UNKNOWN))
        assertEquals(ProgramKind.LINUX_ARM64, ProgramKind.of(ExecutableKind.LINUX_ARM64, Architecture.UNKNOWN))
        assertEquals(ProgramKind.LINUX_SCRIPT, ProgramKind.of(ExecutableKind.LINUX_SCRIPT, Architecture.UNKNOWN))
        assertEquals(ProgramKind.UNKNOWN, ProgramKind.of(ExecutableKind.NONE, Architecture.UNKNOWN))
    }

    @Test fun architectureDefaultsMatchTheRulesTable() {
        fun d(p: ProgramKind, installed: Set<EnvironmentKind> = emptySet()) = ProgramSetup.resolve(p, installed)
        assertEquals(EnvironmentKind.WINDOWS_X86_64, d(ProgramKind.WINDOWS_X86_X64).environment)
        assertEquals(Emulator.BOX64, d(ProgramKind.WINDOWS_X86_X64).emulator)
        assertEquals(EnvironmentKind.WINDOWS_NATIVE_ARM64, d(ProgramKind.WINDOWS_ARM64).environment)
        assertEquals(Emulator.NONE, d(ProgramKind.WINDOWS_ARM64).emulator)
        assertEquals(EnvironmentKind.LINUX_EMULATED, d(ProgramKind.LINUX_X64).environment)
        assertEquals(Emulator.BOX64, d(ProgramKind.LINUX_X64).emulator)
        assertEquals(Emulator.BOX64, d(ProgramKind.LINUX_SCRIPT).emulator)
        assertEquals(EnvironmentKind.LINUX_EMULATED, d(ProgramKind.LINUX_X86).environment)
        assertEquals(Emulator.FEX, d(ProgramKind.LINUX_X86).emulator)
        assertEquals(EnvironmentKind.LINUX_NATIVE, d(ProgramKind.LINUX_ARM64).environment)
        assertEquals(Emulator.NONE, d(ProgramKind.LINUX_ARM64).emulator)
        assertTrue(listOf(ProgramKind.WINDOWS_X86_X64, ProgramKind.LINUX_X64).all { d(it).source == SetupSource.ARCHITECTURE })
    }

    @Test fun anX86WindowsProgramFallsBackToFexOnlyWhenThatIsTheOnlyInstalledKind() {
        assertEquals(EnvironmentKind.WINDOWS_X86_64, ProgramSetup.resolve(ProgramKind.WINDOWS_X86_X64, setOf(EnvironmentKind.WINDOWS_X86_64, EnvironmentKind.WINDOWS_ARM64EC)).environment)
        val fex = ProgramSetup.resolve(ProgramKind.WINDOWS_X86_X64, setOf(EnvironmentKind.WINDOWS_ARM64EC))
        assertEquals(EnvironmentKind.WINDOWS_ARM64EC, fex.environment)
        assertEquals(Emulator.FEX, fex.emulator)
    }

    @Test fun aProfileWinsOverTheDefaultWhenItsKindCanRunTheProgram() {
        val profile = ProgramSetup.resolve(ProgramKind.WINDOWS_X86_X64, setOf(EnvironmentKind.WINDOWS_X86_64), EnvironmentKind.WINDOWS_ARM64EC, "game-fex")
        assertEquals(SetupSource.PROFILE, profile.source)
        assertEquals(EnvironmentKind.WINDOWS_ARM64EC, profile.environment)
        assertEquals(Emulator.FEX, profile.emulator)
        assertEquals("game-fex", profile.profileConfigId)
        val linux = ProgramSetup.resolve(ProgramKind.LINUX_X86, emptySet(), EnvironmentKind.LINUX_EMULATED, "tomb-raider-2013-linux-fex-performance")
        assertEquals(SetupSource.PROFILE, linux.source)
        assertEquals(Emulator.FEX, linux.emulator)
    }

    @Test fun aProfileOfTheWrongPlatformOrKindIsIgnored() {
        // A Windows profile cannot give a Linux program a Windows environment, nor can a native ARM64 config run an x86 program.
        assertEquals(SetupSource.ARCHITECTURE, ProgramSetup.resolve(ProgramKind.LINUX_X64, emptySet(), EnvironmentKind.WINDOWS_X86_64, "x").source)
        assertEquals(SetupSource.ARCHITECTURE, ProgramSetup.resolve(ProgramKind.WINDOWS_X86_X64, emptySet(), EnvironmentKind.WINDOWS_NATIVE_ARM64, "x").source)
        assertEquals(EnvironmentKind.WINDOWS_NATIVE_ARM64, ProgramSetup.resolve(ProgramKind.WINDOWS_ARM64, emptySet(), EnvironmentKind.WINDOWS_X86_64, "x").environment)
    }

    @Test fun theEmulatorChoicesFollowTheProgram() {
        assertEquals(listOf(Emulator.FEX), ProgramSetup.linuxEmulators(ProgramKind.LINUX_X86))
        assertEquals(listOf(Emulator.NONE), ProgramSetup.linuxEmulators(ProgramKind.LINUX_ARM64))
        assertEquals(listOf(Emulator.BOX64, Emulator.FEX), ProgramSetup.linuxEmulators(ProgramKind.LINUX_X64))
        assertEquals(listOf(Emulator.BOX64, Emulator.FEX), ProgramSetup.linuxEmulators(ProgramKind.LINUX_SCRIPT))
        assertTrue(ProgramSetup.linuxEmulators(ProgramKind.WINDOWS_X86_X64).isEmpty())
    }

    @Test fun windowsEnvironmentsOfferedFollowTheArchitecture() {
        assertEquals(listOf(EnvironmentKind.WINDOWS_X86_64, EnvironmentKind.WINDOWS_ARM64EC), ProgramSetup.windowsEnvironments(ProgramKind.WINDOWS_X86_X64))
        assertEquals(listOf(EnvironmentKind.WINDOWS_NATIVE_ARM64), ProgramSetup.windowsEnvironments(ProgramKind.WINDOWS_ARM64))
        assertTrue(ProgramSetup.windowsEnvironments(ProgramKind.LINUX_X64).isEmpty())
    }

    @Test fun canRunNeverCrossesPlatforms() {
        for (p in ProgramKind.values()) for (k in EnvironmentKind.values())
            if (ProgramSetup.canRun(p, k)) assertEquals("$p on $k", p.windows, k.windows)
        assertFalse(ProgramSetup.canRun(ProgramKind.UNKNOWN, EnvironmentKind.LINUX_EMULATED))
    }

    @Test fun configIdsMatchTheExistingStandardContainers() {
        assertEquals("builtin-windows-x64", EnvironmentKind.WINDOWS_X86_64.configId)
        assertEquals("builtin-windows-arm64ec", EnvironmentKind.WINDOWS_ARM64EC.configId)
        assertEquals("builtin-windows-arm64-native", EnvironmentKind.WINDOWS_NATIVE_ARM64.configId)
        assertEquals("builtin-linux-box64", EnvironmentKind.LINUX_EMULATED.configId)
        assertEquals("builtin-linux-native", EnvironmentKind.LINUX_NATIVE.configId)
    }
}
