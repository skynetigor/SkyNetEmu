package com.winlator.cmod.linux;

import android.content.Context;

import java.io.File;

/** Where each kind of Linux package (runtime, x86 emulator, x86 root filesystem) is installed. */
public final class LinuxPackages {
    public static final String KIND_RUNTIME = "runtime";
    public static final String KIND_EMULATOR = "emulator";
    public static final String KIND_ROOTFS = "rootfs";
    /** A Vulkan driver zip; it is installed by LinuxDriverManager, not unpacked into a folder of its own here. */
    public static final String KIND_DRIVER = "driver";
    /**
     * A program that runs beside a game, unpacked into a folder of its own and started by the app (BeamNG.Earth's world server). Installed like a
     * runtime (checked, swapped into place) but never listed or chosen as one: its own code finds it by id.
     */
    public static final String KIND_COMPANION = "companion";
    /** The XFCE desktop: a tarball whose files are added to the runtimes' own root (never replacing one), see LinuxDesktop. */
    public static final String KIND_DESKTOP = "desktop";

    private LinuxPackages() {}

    public static File baseDir(Context context, String kind) {
        String name;
        switch (kind) {
            case KIND_EMULATOR:
                name = "linux-emulators";
                break;
            case KIND_ROOTFS:
                name = "linux-rootfs";
                break;
            case KIND_COMPANION:
                name = "linux-companions";
                break;
            default:
                name = "linux-runtimes";
        }
        return new File(context.getFilesDir(), name);
    }

    public static File rootDir(Context context, String kind, String id) {
        return new File(baseDir(context, kind), id);
    }
}
