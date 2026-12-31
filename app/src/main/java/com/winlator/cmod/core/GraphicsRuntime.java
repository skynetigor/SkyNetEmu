package com.winlator.cmod.core;

import android.content.Context;
import android.util.Log;

import java.io.File;

/** The Vulkan wrapper and the libraries around it in the imagefs, which Windows and Linux sessions share. */
public final class GraphicsRuntime {
    private GraphicsRuntime() {}

    /** Change the name with any of the archives: installs that have the old files get the new ones at the next start of a game. */
    public static final String MARKER = "usr/lib/.winlator-graphics-runtime-skynet2-25b50a11-v4";

    /** Extracts the archives when this version of them is not in {@code root} yet, or always when {@code force}. */
    public static void install(Context context, File root, boolean force) {
        File marker = new File(root, MARKER);
        if (!force && marker.isFile() && new File(root, "usr/lib/libvulkan_wrapper.so").isFile()) return;
        Log.i("GraphicsRuntime", "Installing the Vulkan wrapper and its libraries");
        boolean installed = true;
        for (String archive : new String[]{"graphics_driver/wrapper.tzst", "layers.tzst", "graphics_driver/extra_libs.tzst"})
            installed &= TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, context, archive, root);
        if (installed) FileUtils.writeString(marker, "wrapper=774f252+skynet2;extra_libs=25b50a11;layers=9d57736d;opengl=split-v1");
    }
}
