package com.winlator.cmod.linux;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/**
 * What FEX needs to run a program: a FEX build and an x86-64 root filesystem (it runs the program inside that userland).
 * Both are downloaded from the catalog, so "FEX works" means both are installed.
 */
public final class FexComponents {
    private FexComponents() {}

    public static boolean fexInstalled(Context context) {
        return emulatorInstalled(context, LinuxEmulator.FEX);
    }

    /** A build of this emulator ({@link LinuxEmulator#FEX} or {@link LinuxEmulator#CROSS86}: the ones that run in a root filesystem) is installed. */
    public static boolean emulatorInstalled(Context context, String emulator) {
        return !LinuxEmulator.list(context, emulator).isEmpty();
    }

    public static boolean rootfsInstalled(Context context) {
        return !LinuxRootfs.list(context).isEmpty();
    }

    /** Everything FEX needs is installed (cheap: looks at the disk only). */
    public static boolean complete(Context context) {
        return complete(context, LinuxEmulator.FEX);
    }

    public static boolean complete(Context context, String emulator) {
        return emulatorInstalled(context, emulator) && rootfsInstalled(context);
    }

    /**
     * The packages still to be downloaded for FEX to work: empty when everything is installed, null when the catalog cannot be
     * read. Blocking (reads the catalog): call it off the main thread.
     * @param preferredFex the id of the FEX build to take, or the first one of the catalog when it has none by this id
     * @param preferredRootfs likewise for the root filesystem
     */
    public static List<LinuxRuntimeCatalog.Entry> missing(Context context, String preferredFex, String preferredRootfs) {
        return missing(context, LinuxEmulator.FEX, preferredFex, preferredRootfs);
    }

    /** As {@link #missing(Context, String, String)} for any emulator that runs in a root filesystem. */
    public static List<LinuxRuntimeCatalog.Entry> missing(Context context, String emulator, String preferredBuild, String preferredRootfs) {
        List<LinuxRuntimeCatalog.Entry> result = new ArrayList<>();
        if (!emulatorInstalled(context, emulator)) {
            List<LinuxRuntimeCatalog.Entry> builds = LinuxRuntimeCatalog.fetchEmulators();
            LinuxRuntimeCatalog.Entry entry = pick(only(builds, emulator), preferredBuild);
            if (entry == null) return null;
            result.add(entry);
        }
        if (!rootfsInstalled(context)) {
            LinuxRuntimeCatalog.Entry entry = pick(LinuxRuntimeCatalog.fetchRootfs(), preferredRootfs);
            if (entry == null) return null;
            result.add(entry);
        }
        return result;
    }

    /** The FEX build whose 32-bit thunks ship in the app (assets/linux/fex-thunks32-<version>). */
    private static final String THUNKS32_VERSION = "2610";

    /**
     * Gives FEX {@value #THUNKS32_VERSION} the guest side of the 32-bit Vulkan thunk that a 32-bit game needs to draw on the GPU (the catalog's package has
     * none; the app carries it, built from the same FEX release: thunk32/build.sh). Does nothing for another FEX version. Cheap when there is nothing
     * to do: call it before every start.
     */
    public static void ensureThunks32(Context context, LinuxEmulator.Installed fex) {
        if (fex == null || !LinuxEmulator.FEX.equals(fex.emulator) || !THUNKS32_VERSION.equals(fex.version)) return;
        try {
            copyNewer(context.getAssets(), "linux/fex-thunks32-" + THUNKS32_VERSION, fex.dir);
        }
        catch (java.io.IOException e) {
            LinuxFail.w("FexComponents", "Cannot add the 32-bit thunks to " + fex.id, e);
        }
    }

    private static void copyNewer(android.content.res.AssetManager assets, String assetPath, java.io.File target) throws java.io.IOException {
        String[] children = assets.list(assetPath);
        if (children == null || children.length == 0) {
            // A file (an asset folder lists its children, a file lists none).
            byte[] data;
            try (java.io.InputStream in = assets.open(assetPath)) { data = in.readAllBytes(); }
            if (target.isFile() && target.length() == data.length && java.util.Arrays.equals(java.nio.file.Files.readAllBytes(target.toPath()), data)) return;
            java.io.File parent = target.getParentFile();
            if (parent != null) parent.mkdirs();
            java.io.File temp = new java.io.File(target.getPath() + ".tmp");
            java.nio.file.Files.write(temp.toPath(), data);
            com.winlator.cmod.core.FileUtils.chmod(temp, 0755);
            if (!temp.renameTo(target)) throw new java.io.IOException("cannot create " + target);
            return;
        }
        for (String child : children) copyNewer(assets, assetPath + "/" + child, new java.io.File(target, child));
    }

    private static List<LinuxRuntimeCatalog.Entry> only(List<LinuxRuntimeCatalog.Entry> entries, String emulator) {
        List<LinuxRuntimeCatalog.Entry> result = new ArrayList<>();
        if (entries == null) return result;
        for (LinuxRuntimeCatalog.Entry entry : entries) if (emulator.equals(entry.emulator)) result.add(entry);
        return result;
    }

    private static LinuxRuntimeCatalog.Entry pick(List<LinuxRuntimeCatalog.Entry> entries, String preferred) {
        if (entries == null || entries.isEmpty()) return null;
        for (LinuxRuntimeCatalog.Entry entry : entries) if (entry.id.equals(preferred)) return entry;
        return entries.get(0);
    }
}
