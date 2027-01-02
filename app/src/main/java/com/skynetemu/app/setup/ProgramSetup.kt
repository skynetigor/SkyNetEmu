package com.skynetemu.app.setup

import com.winlator.cmod.core.ExecutableKind
import com.winlator.cmod.core.WindowsExecutable

/** What a program is, from its file: the one place where the platform and the architecture of a program are decided. */
enum class ProgramKind(val windows: Boolean) {
    /** A PE program for x86 or x86-64 (32-bit ones run in the same Wine through WoW64). */
    WINDOWS_X86_X64(true),

    /** A plain ARM64 PE program: the native route. ARM64EC and ARM64X entry points run as x86-64 programs do. */
    WINDOWS_ARM64(true),
    LINUX_X64(false),

    /** A 32-bit x86 Linux program: only FEX runs it. */
    LINUX_X86(false),
    LINUX_ARM64(false),

    /** A shell script: what it starts is found by the program resolver; until then it counts as x86-64 (as before). */
    LINUX_SCRIPT(false),
    UNKNOWN(false);

    companion object {
        @JvmStatic
        fun of(kind: ExecutableKind, architecture: WindowsExecutable.Architecture): ProgramKind = when (kind) {
            ExecutableKind.WINDOWS -> if (architecture == WindowsExecutable.Architecture.ARM64) WINDOWS_ARM64 else WINDOWS_X86_X64
            ExecutableKind.LINUX_X64 -> LINUX_X64
            ExecutableKind.LINUX_X86 -> LINUX_X86
            ExecutableKind.LINUX_ARM64 -> LINUX_ARM64
            ExecutableKind.LINUX_SCRIPT -> LINUX_SCRIPT
            ExecutableKind.NONE -> UNKNOWN
        }
    }
}

/** The kind of environment (container) that runs a program. Windows kinds have different prefixes, so a desktop keeps its kind for good. */
enum class EnvironmentKind(val windows: Boolean, val configId: String) {
    /** x86_64 Wine or Proton on Box64. */
    WINDOWS_X86_64(true, "builtin-windows-x64"),

    /** ARM64EC Wine or Proton on FEX. */
    WINDOWS_ARM64EC(true, "builtin-windows-arm64ec"),
    WINDOWS_NATIVE_ARM64(true, "builtin-windows-arm64-native"),

    /** A Linux container whose program needs an x86 emulator (Box64 or FEX, chosen per shortcut). */
    LINUX_EMULATED(false, "builtin-linux-box64"),
    LINUX_NATIVE(false, "builtin-linux-native"),
}

enum class Emulator { NONE, BOX64, FEX }

/** Where a choice came from: the game's profile is the source of truth, the architecture default is the fallback. */
enum class SetupSource { PROFILE, ARCHITECTURE }

/** What the app sets up for a program. [profileConfigId] is the registry config of a recognised game (its own container), null for the standard one. */
class Setup(
    val program: ProgramKind,
    val environment: EnvironmentKind,
    val emulator: Emulator,
    val source: SetupSource,
    val profileConfigId: String? = null,
)

object ProgramSetup {
    /**
     * Emulators a Linux program may run on, default first. FEX is the default of an x86-64 program nothing is known of, as for a Steam game: it draws OpenGL and Vulkan,
     * Box64 only Vulkan. A script may start any x86 program, so it is offered what x86-64 is.
     */
    @JvmStatic
    fun linuxEmulators(program: ProgramKind): List<Emulator> = when (program) {
        ProgramKind.LINUX_X86 -> listOf(Emulator.FEX)
        ProgramKind.LINUX_ARM64 -> listOf(Emulator.NONE)
        ProgramKind.LINUX_X64 -> listOf(Emulator.FEX, Emulator.BOX64)
        ProgramKind.LINUX_SCRIPT -> listOf(Emulator.BOX64, Emulator.FEX)
        else -> emptyList()
    }

    /** Environment kinds that can run a Windows program, default first (x86/x64: Box64's x86_64 Wine, then FEX's ARM64EC). */
    @JvmStatic
    fun windowsEnvironments(program: ProgramKind): List<EnvironmentKind> = when (program) {
        ProgramKind.WINDOWS_ARM64 -> listOf(EnvironmentKind.WINDOWS_NATIVE_ARM64)
        ProgramKind.WINDOWS_X86_X64 -> listOf(EnvironmentKind.WINDOWS_X86_64, EnvironmentKind.WINDOWS_ARM64EC)
        else -> emptyList()
    }

    /**
     * The setup for [program]. A recognised game with a profile that names an environment of a kind that can run the program ([profileKind] and
     * [profileConfigId]) wins; otherwise the architecture's default, which for an x86/x64 Windows program is the first kind of [installed] (as before: Box64's, else FEX's)
     * and the first kind when none is installed yet.
     */
    @JvmStatic
    @JvmOverloads
    fun resolve(program: ProgramKind, installed: Set<EnvironmentKind> = emptySet(), profileKind: EnvironmentKind? = null, profileConfigId: String? = null): Setup {
        val emulator = defaultEmulator(program)
        if (profileKind != null && canRun(program, profileKind)) {
            return Setup(program, profileKind, if (profileKind.windows) emulatorOf(profileKind) else emulator, SetupSource.PROFILE, profileConfigId)
        }
        if (program.windows) {
            val kinds = windowsEnvironments(program)
            val kind = kinds.firstOrNull { it in installed } ?: kinds.first()
            return Setup(program, kind, emulatorOf(kind), SetupSource.ARCHITECTURE)
        }
        val kind = if (program == ProgramKind.LINUX_ARM64) EnvironmentKind.LINUX_NATIVE else EnvironmentKind.LINUX_EMULATED
        return Setup(program, kind, emulator, SetupSource.ARCHITECTURE)
    }

    /** Whether an environment of [kind] can run [program] (a Windows program never runs in a Linux environment and the reverse). */
    @JvmStatic
    fun canRun(program: ProgramKind, kind: EnvironmentKind): Boolean = when (program) {
        ProgramKind.WINDOWS_ARM64 -> kind == EnvironmentKind.WINDOWS_NATIVE_ARM64
        ProgramKind.WINDOWS_X86_X64 -> kind == EnvironmentKind.WINDOWS_X86_64 || kind == EnvironmentKind.WINDOWS_ARM64EC
        ProgramKind.LINUX_ARM64 -> kind == EnvironmentKind.LINUX_NATIVE
        ProgramKind.LINUX_X64, ProgramKind.LINUX_X86, ProgramKind.LINUX_SCRIPT -> kind == EnvironmentKind.LINUX_EMULATED
        ProgramKind.UNKNOWN -> false
    }

    /** The emulator a Windows environment kind implies: the build decides it (x86_64 Wine on Box64, ARM64EC on FEX, native on none). */
    @JvmStatic
    fun emulatorOf(kind: EnvironmentKind): Emulator = when (kind) {
        EnvironmentKind.WINDOWS_X86_64 -> Emulator.BOX64
        EnvironmentKind.WINDOWS_ARM64EC -> Emulator.FEX
        EnvironmentKind.WINDOWS_NATIVE_ARM64, EnvironmentKind.LINUX_NATIVE -> Emulator.NONE
        EnvironmentKind.LINUX_EMULATED -> Emulator.BOX64
    }

    private fun defaultEmulator(program: ProgramKind): Emulator = when (program) {
        ProgramKind.LINUX_X86, ProgramKind.LINUX_X64 -> Emulator.FEX
        ProgramKind.LINUX_ARM64 -> Emulator.NONE
        ProgramKind.LINUX_SCRIPT -> Emulator.BOX64
        else -> Emulator.NONE
    }
}
