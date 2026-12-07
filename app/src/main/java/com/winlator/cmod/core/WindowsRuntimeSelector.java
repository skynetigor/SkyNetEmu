package com.winlator.cmod.core;

/**
 * The emulator choice of the Windows launch (variants W1 to W3 of docs/inventory-runtime-emulator-matrix-2026-12-07.md in the companion
 * repository), extracted unchanged from GuestProgramLauncherComponent as a pure function. Which PE is native ARM64 is decided earlier by
 * WindowsLaunchPlan.resolve (architecture and WineInfo.supportsNativeArm64, which read files) and arrives here as a boolean.
 */
public final class WindowsRuntimeSelector {
    private WindowsRuntimeSelector() {}

    public enum Variant {
        /** nativeArm64Arguments != null: ARM64 Wine, no translator; HODLL and the command override are removed. */
        W3_NATIVE_ARM64,
        /** GUEST_PROGRAM_LAUNCHER_COMMAND is set (checked before the Wine architecture): no Box64 or HODLL decision is made. QUIRK: not a variant of the inventory. */
        OVERRIDE_COMMAND,
        /** ARM64EC Wine, emulator "fexcore" (compared lower-case): HODLL=libwow64fex.dll. */
        W2_FEXCORE,
        /** ARM64EC Wine, any other emulator string (QUIRK: "Box64", empty and typos all become WOWBox64): HODLL=wowbox64.dll. */
        W2_WOWBOX64,
        /** Any other Wine (x86, x86-64): imagefs/usr/bin/box64 wine. QUIRK: the emulator string is ignored here. */
        W1_BOX64
    }

    public static Variant select(boolean nativeArm64, String overrideCommand, boolean wineIsArm64Ec, String emulator) {
        if (nativeArm64) return Variant.W3_NATIVE_ARM64;
        if (overrideCommand != null && !overrideCommand.isEmpty()) return Variant.OVERRIDE_COMMAND;
        if (wineIsArm64Ec) return emulator.toLowerCase().equals("fexcore") ? Variant.W2_FEXCORE : Variant.W2_WOWBOX64;
        return Variant.W1_BOX64;
    }
}
