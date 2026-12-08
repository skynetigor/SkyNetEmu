package com.winlator.cmod.linux;

import com.winlator.cmod.container.Container;

import java.io.File;

/**
 * A statically translated Linux program (an AArch64 executable that links the translated x86-64 program and its libraries with a runtime built for
 * Android's C library) started straight from the app: no proot, no glibc runtime and no emulator process. The environment is the one of the
 * Android Box64 and FEX sessions (the imagefs's X server socket, PulseAudio, the Wine wrapper ICD over an adrenotools driver); the program reads
 * the game's folder on shared storage itself.
 *
 * For any shortcut whose program is such an executable (an AArch64 ELF whose interpreter is Android's linker; {@link #EXTRA} = "1" is no longer needed) (tools/binary-translation-poc/build-bionic.sh).
 * Shortcut variables used here and not passed on: SKY_LIFTED_CWD, the folder to start in (the game's BinLinux folder).
 *
 * The launch itself is planned: {@link LinuxLiftedBionicDirect} (the edge) and com.skynetemu.app.launch.linux.LiftedBionicPlanner. This class keeps
 * the session's state ({@link #enabled}, the {@code active} flag) and the program test.
 */
public final class LinuxLiftedBionicSession {
    private static final String TAG = "LinuxLiftedBionic";

    /** Container extra: "1" starts the shortcut's AArch64 program on Android's C library, without proot. */
    public static final String EXTRA = "linuxLiftedBionic";

    private LinuxLiftedBionicSession() {}

    /** Set when a program was started by this session: the UI overlay and the on-screen gamepad belong to such a session. */
    private static volatile boolean active;

    /** An AArch64 executable whose interpreter is Android's linker (built for Android's C library): this session runs it, wherever it lies. */
    public static boolean isBionicProgram(File file) {
        if (LinuxSession.elfMachine(file) != 183) return false;
        String interpreter = LinuxSession.elfInterpreter(file);
        return interpreter != null && interpreter.startsWith("/system/bin/linker");
    }

    /** IMPURE EDGE STEP of the planned launch (LinuxLiftedBionicDirect): the old builder clears this first and sets it only after a launch was built. */
    static void markActive(boolean value) {
        active = value;
    }

    public static boolean enabled(Container container) {
        return active || "1".equals(container.getExtra(EXTRA));
    }
}
