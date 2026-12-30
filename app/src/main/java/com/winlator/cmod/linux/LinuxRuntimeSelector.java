package com.winlator.cmod.linux;

/**
 * Which way a Linux program runs, as a pure function of the program file and the emulator setting. An x86 program, and an AArch64 one built for
 * Android's C library, runs on Android's own libraries; everything native (the Steam host and the scripts around it, the desktop, a glibc AArch64
 * program, a script) runs through the Linux runtime's own loader, with its paths translated inside the process (libskypath).
 */
public final class LinuxRuntimeSelector {
    private LinuxRuntimeSelector() {}

    public enum Route {
        /** The runtime's own loader (LinuxGlibcDirect). */
        RUNTIME_LOADER("direct", "none"),
        /** An AArch64 program for Android's linker (LinuxLiftedBionicDirect). */
        LIFTED("lifted", "none"),
        FEX("bionic", LinuxEmulator.FEX),
        BOX64("bionic", LinuxEmulator.BOX64),
        CROSS86("bionic", LinuxEmulator.CROSS86);

        /** The runtime and the emulator in the program router's words. */
        public final String runtime, emulator;

        Route(String runtime, String emulator) {
            this.runtime = runtime;
            this.emulator = emulator;
        }
    }

    /**
     * @param programKnown the session starts one program (not the Steam client or host, not the desktop)
     * @param elfMachine 62 x86-64, 3 x86, 183 AArch64, -1 unknown or not an ELF file
     * @param elfInterpreter the program's PT_INTERP, only looked at for AArch64
     * @param emulator the container's (or the shortcut's) linuxEmulator
     */
    public static Route select(boolean programKnown, int elfMachine, String elfInterpreter, String emulator) {
        if (!programKnown) return Route.RUNTIME_LOADER;
        if (elfMachine == 183) return isAndroidLinker(elfInterpreter) ? Route.LIFTED : Route.RUNTIME_LOADER;
        if (elfMachine == 3) return Route.FEX;   // the only one that runs a 32-bit program
        if (elfMachine != 62) return Route.RUNTIME_LOADER;
        if (LinuxEmulator.FEX.equals(emulator)) return Route.FEX;
        return LinuxEmulator.CROSS86.equals(emulator) ? Route.CROSS86 : Route.BOX64;
    }

    static boolean isAndroidLinker(String interpreter) { return interpreter != null && interpreter.startsWith("/system/bin/linker"); }
}
