package com.winlator.cmod.linux;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The decision part of the Linux session choice that used to be the inline if-chain in {@link LinuxSession#build}, as a pure function:
 * plain facts in, a {@link RuntimeChoice} out. Nothing here reads a Context, a Container, a file or the device; the caller gathers the
 * facts (see {@code LinuxSession.selectorInput}) and then runs the attempts in the order the choice lists.
 *
 * Variant ids L1 to L10 are those of docs/inventory-runtime-emulator-matrix-2026-12-07.md in the companion repository. Only L1 to L6 and
 * L8 are decided by the chain: L7 (direct FEX bridge) is attached after the chain by LinuxProgramLauncherComponent, L9 (BeamNG internal UI)
 * rewrites the container before the chain, and L10 (container desktop) is the same chain with a desktop command (not distinguishable here).
 *
 * The variant of a choice is a prediction assuming every attempt that is not decided by the facts below (missing assets, a malformed
 * bannerlator-run command, an unreadable file) succeeds; the real stage builders can still return null and the chain then continues
 * with the next attempt, exactly as before.
 */
public final class LinuxRuntimeSelector {
    private LinuxRuntimeSelector() {}

    public static final String CHOICE_NONE = "none";
    public static final String CHOICE_BOX64 = "box64";
    public static final String CHOICE_FEX = "fex";
    public static final String CHOICE_CROSS86 = "cross86";

    /** The variants of inventory section 3.2 that the chain itself decides. */
    public enum Variant { L1, L2, L3, L4, L5, L6, L8, L11 }

    /** One attempt of the chain, in the order LinuxSession.build tries them. The proot session (the last resort) is implicit: it follows the last attempt. */
    public enum Stage { LIFTED_BIONIC, FEX_BIONIC_DIRECT, BOX64_BIONIC, CROSS86_BIONIC_DIRECT, NO_PROOT }

    /** Every fact the chain reads. */
    public static final class Input {
        /** LinuxVenus.selected(context) (a device fact: named non-Adreno GPU with Vulkan 1.2+). */
        public final boolean venus;
        /** The guest command contains LinuxSession.STEAM_MARKER (the Steam client). */
        public final boolean steamClient;
        /** Raw container extra linuxSteamNoProot is "1": the Steam client starts without proot (opt-in, experimental). */
        public final boolean steamNoProot;
        /** Raw container extra linuxBionic ("1" or anything else). */
        public final String bionicExtra;
        /** Raw container extra linuxNoProot (only "1" disables proot). */
        public final String noProotExtra;
        /** Raw container extra linuxEmulator (anything but "box64" and "fex" means none). */
        public final String emulatorExtra;
        /** LinuxProot.mode(container): runtime, baseline, filters or fastpath. */
        public final String prootMode;
        /** Whether the file Winlator/linux-proot exists on shared storage (a device fact that keeps every container under proot). */
        public final boolean prootFilePresent;
        /** The command has a bannerlator-run program (programGuestPath != null). */
        public final boolean programKnown;
        /** ELF machine of the program (62 x86-64, 3 x86, 183 AArch64, -1 unknown or not an ELF file). */
        public final int elfMachine;
        /** PT_INTERP of the program, only read for machine 183; null otherwise. */
        public final String elfInterpreter;

        private Input(Builder b) {
            venus = b.venus; steamClient = b.steamClient; steamNoProot = b.steamNoProot; bionicExtra = b.bionicExtra; noProotExtra = b.noProotExtra;
            emulatorExtra = b.emulatorExtra; prootMode = b.prootMode; prootFilePresent = b.prootFilePresent;
            programKnown = b.programKnown; elfMachine = b.elfMachine; elfInterpreter = b.elfInterpreter;
        }

        public static Builder builder() { return new Builder(); }

        public static final class Builder {
            boolean venus, steamClient, steamNoProot, prootFilePresent, programKnown;
            String bionicExtra = "", noProotExtra = "", emulatorExtra = "", prootMode = "runtime", elfInterpreter;
            int elfMachine = -1;
            public Builder venus(boolean v) { venus = v; return this; }
            public Builder steamClient(boolean v) { steamClient = v; return this; }
            public Builder steamNoProot(boolean v) { steamNoProot = v; return this; }
            public Builder bionicExtra(String v) { bionicExtra = v; return this; }
            public Builder noProotExtra(String v) { noProotExtra = v; return this; }
            public Builder emulatorExtra(String v) { emulatorExtra = v; return this; }
            public Builder prootMode(String v) { prootMode = v; return this; }
            public Builder prootFilePresent(boolean v) { prootFilePresent = v; return this; }
            public Builder program(int machine, String interpreter) { programKnown = true; elfMachine = machine; elfInterpreter = interpreter; return this; }
            public Input build() { return new Input(this); }
        }
    }

    /** The result: which variant the facts lead to, with which emulator, which attempts to run, and why. */
    public static final class RuntimeChoice {
        public final Variant variant;
        /** Effective x86 emulator: none, box64 or fex (a 32-bit ELF under a box64 choice is fex, see the 32-bit rule). */
        public final String emulator;
        /** The attempts to run in order; each may still return null, in which case the next one runs. Empty means the proot session at once. */
        public final List<Stage> attempts;
        /** The filesystem fast path of direct Box64 proot sessions (computed before the chain in the old code). */
        public final boolean fastpath;
        /** True when the FEX bionic attempt is last and never falls through: it returns or throws. */
        public final boolean terminal;
        /** The FEX bionic attempt is predicted to throw for this program (anything but an x86-64 ELF), not to fall through. */
        public final boolean predictedToThrow;
        public final List<String> reasons;

        RuntimeChoice(Variant variant, String emulator, List<Stage> attempts, boolean fastpath, boolean terminal, boolean predictedToThrow, List<String> reasons) {
            this.variant = variant; this.emulator = emulator;
            this.attempts = Collections.unmodifiableList(attempts); this.fastpath = fastpath;
            this.terminal = terminal; this.predictedToThrow = predictedToThrow;
            this.reasons = Collections.unmodifiableList(reasons);
        }

        @Override public String toString() {
            return "variant=" + variant + " emulator=" + emulator + " attempts=" + attempts + " fastpath=" + fastpath
                    + (predictedToThrow ? " throws=true" : "") + " reasons=" + reasons;
        }
    }

    /** LinuxEmulator.choice: anything that is not "box64", "fex" or "cross86" is none. */
    static String choiceOf(String extra) {
        return CHOICE_BOX64.equals(extra) || CHOICE_FEX.equals(extra) || CHOICE_CROSS86.equals(extra) ? extra : CHOICE_NONE;
    }

    /** LinuxSession.prootEnabled: only "1" disables proot. */
    static boolean prootEnabled(String noProotExtra) { return !"1".equals(noProotExtra); }

    /** LinuxLiftedBionicSession.isBionicProgram: an AArch64 ELF whose interpreter is Android's linker. */
    static boolean bionicProgram(Input in) {
        return in.elfMachine == 183 && in.elfInterpreter != null && in.elfInterpreter.startsWith("/system/bin/linker");
    }

    public static RuntimeChoice select(Input in) {
        List<String> reasons = new ArrayList<>();
        String choice = choiceOf(in.emulatorExtra);
        // LinuxBionicSession.enabled: linuxBionic=1 and proot not enabled. QUIRK (inventory 3.2): an explicit proot choice beats an old bionic extra.
        boolean bionicEnabled = "1".equals(in.bionicExtra) && !prootEnabled(in.noProotExtra);
        // LinuxSession.noProot: linuxNoProot=1 and the file Winlator/linux-proot absent. QUIRK: that file on shared storage keeps every container under proot.
        boolean noProot = !prootEnabled(in.noProotExtra) && !in.prootFilePresent;
        // LinuxSession.runsOnFex. QUIRK (32-bit ELF rule): a 32-bit x86 ELF counts as FEX whatever the container emulator says, because Box64 cannot run it;
        // that keeps it out of no-proot (FEX makes raw system calls that libskypath does not translate) and off the fast path.
        boolean elf32 = in.programKnown && in.elfMachine == 3;
        boolean runsOnFex = CHOICE_FEX.equals(choice) || elf32;
        boolean fastpath = "fastpath".equals(in.prootMode) && !noProot && !bionicEnabled && !in.steamClient && !runsOnFex;
        // Venus modifier (inventory section 3.2): Venus keeps both FEX and Box64 on the glibc proot route and skips every other attempt.
        // Steam-command rule: the Steam client stays under proot (its links point at guest paths proot translates, its start script runs
        // mkdir -p /storage/emulated/0), so every attempt requires !steamClient.
        if (in.venus) reasons.add("venus: no lifted, bionic or no-proot attempt");
        // Opt-in (linuxSteamNoProot=1): the Steam client runs through the glibc loader and libskypath. Venus keeps it under proot. (A 32-bit FEX game
        // runs in the client's own session, and glibc FEX needs proot: LinuxSession.selectorInput leaves the opt-in out for it.)
        boolean steamDirect = in.steamClient && in.steamNoProot && !in.venus;
        if (steamDirect) reasons.add("steam client command: no proot (linuxSteamNoProot)");
        else if (in.steamClient) reasons.add("steam client command: proot only");
        if (elf32) reasons.add("32-bit ELF: counts as FEX");
        if (CHOICE_FEX.equals(choice)) reasons.add("emulator choice is fex");
        if (CHOICE_CROSS86.equals(choice)) reasons.add("emulator choice is cross86");

        List<Stage> attempts = new ArrayList<>();
        boolean terminal = false;
        if (!in.venus && (!in.steamClient || steamDirect)) {
            if (!steamDirect) attempts.add(Stage.LIFTED_BIONIC);   // selected by the ELF itself, linuxLiftedBionic is not needed (class comment of LinuxLiftedBionicSession)
            if (bionicEnabled && !steamDirect) {
                if (CHOICE_FEX.equals(choice)) {
                    attempts.add(Stage.FEX_BIONIC_DIRECT);   // QUIRK (L5): never returns null, a failure is an IllegalStateException
                    terminal = true;
                } else if (CHOICE_CROSS86.equals(choice)) {
                    attempts.add(Stage.CROSS86_BIONIC_DIRECT);   // like FEX: a failure is an IllegalStateException, there is no proot to fall back to
                    terminal = true;
                } else {
                    attempts.add(Stage.BOX64_BIONIC);        // QUIRK (L4): returns null for a non-x86-64 program and the chain continues
                }
            }
            // With FEX chosen runsOnFex is true, and with Cross86 it is excluded here, so NO_PROOT is never listed after a terminal attempt.
            if (steamDirect || (noProot && !runsOnFex && !CHOICE_CROSS86.equals(choice))) attempts.add(Stage.NO_PROOT);
        }

        // Prediction of the outcome, assuming that a stage that the facts do not decide succeeds.
        Variant variant = null;
        boolean throwsOnProgram = false;
        for (Stage stage : attempts) {
            if (stage == Stage.LIFTED_BIONIC && bionicProgram(in)) { variant = Variant.L6; reasons.add("AArch64 ELF with Android linker interpreter"); break; }
            if (stage == Stage.FEX_BIONIC_DIRECT) {
                variant = Variant.L5;
                // Inventory L5: any program that is not ELF 62 (x86-64) or 3 (32-bit x86, its own thunk) is an IOException (-> IllegalStateException) in buildDirect.
                throwsOnProgram = !(in.programKnown && (in.elfMachine == 62 || in.elfMachine == 3));
                reasons.add("bionic + fex");
                break;
            }
            if (stage == Stage.CROSS86_BIONIC_DIRECT) {
                variant = Variant.L11;
                throwsOnProgram = !(in.programKnown && in.elfMachine == 62);
                reasons.add("bionic + cross86");
                break;
            }
            if (stage == Stage.BOX64_BIONIC && in.programKnown && in.elfMachine == 62) { variant = Variant.L4; reasons.add("bionic + box64, x86-64 ELF"); break; }
            if (stage == Stage.NO_PROOT) { variant = Variant.L3; reasons.add("no-proot glibc loader"); break; }
        }
        if (variant == null) {
            if (in.steamClient) variant = Variant.L8;
            else variant = runsOnFex ? Variant.L2 : Variant.L1;
            reasons.add("proot session");
        }
        String emulator = variant == Variant.L6 ? CHOICE_NONE : elf32 ? CHOICE_FEX : choice;
        return new RuntimeChoice(variant, emulator, attempts, fastpath, terminal, throwsOnProgram, reasons);
    }
}
