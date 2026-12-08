package com.winlator.cmod.linux;

import android.content.Context;
import android.os.Environment;
import android.util.Log;

import com.winlator.cmod.container.Container;
import com.winlator.cmod.contentdialog.GraphicsDriverConfigDialog;
import com.winlator.cmod.contents.AdrenotoolsManager;
import com.winlator.cmod.core.EnvVars;
import com.winlator.cmod.core.FileUtils;
import com.winlator.cmod.core.TarCompressorUtils;
import com.winlator.cmod.xconnector.UnixSocketConfig;
import com.winlator.cmod.xenvironment.ImageFs;

import java.io.File;
import java.util.HashMap;
import java.util.List;

/**
 * A Linux x86-64 program run the way Wine is: by a Box64 built for Android (bionic), started straight from the app, with no proot and no glibc
 * runtime. The program's own x86-64 libraries come from the x86-64 root filesystem (and the Box64 package's), Box64 maps the C library calls
 * of the program onto Android's (the build in assets/linux/box64-bionic knows glibc's names: __errno_location, the ctype tables, ...), and the
 * display, the audio, the GPU (the Wine wrapper ICD on an adrenotools driver) and SysV shared memory are the ones of the imagefs.
 *
 * Experimental: for a program started from a shortcut (not the Steam client); see docs/linux-bionic.md.
 */
public final class LinuxBionicSession {
    private static final String TAG = "LinuxBionicSession";

    /** Container extra: "1" runs the container's x86-64 programs through the Android Box64. */
    public static final String EXTRA = "linuxBionic";

    private LinuxBionicSession() {}

    public static boolean enabled(Container container) {
        // An explicit proot choice takes precedence over an old experimental bionic setting.
        return "1".equals(container.getExtra(EXTRA))
                && !LinuxSession.prootEnabled(container.getExtra(LinuxSession.EXTRA_NO_PROOT));
    }

    /**
     * IMPURE EDGE STEP (kept: the old builders tolerate its failure and go without the library path entry, so the result is a fact): the folder of
     * links that point libcrypto/libssl back at the platform's, or null when they cannot be made.
     */
    static String platformTlsOrNull(Context context, String tag, boolean report) {
        try {
            File linuxBionic = new File(context.getFilesDir(), "linux-bionic");
            return LinuxFexBionicSession.platformTlsDirectory(linuxBionic).getPath();
        }
        catch (java.io.IOException e) {
            // the Box64 builder also reports the failure, the lifted one only logs it (as each did)
            if (report) LinuxFail.w(tag, "Cannot link the platform's libcrypto: " + e.getMessage());
            else Log.w(tag, "Cannot link the platform's libcrypto: " + e.getMessage());
            return null;
        }
    }

    /** The Android-libc base environment: the edge (installs, reads) in {@link LinuxNativeEnvironment}, the entries in the pure {@code NativeEnvironment}. */
    static EnvVars nativeEnvironment(Context context, ImageFs imageFs, Container container, File home) {
        return LinuxNativeEnvironment.build(context, imageFs, container, home);
    }

    /** IMPURE EDGE STEP: the wrapper library and layers Wine's first boot installs into the imagefs (extracts tarballs; whether the wrapper exists afterwards is a fact). */
    static void ensureGraphicsRuntime(Context context, ImageFs imageFs) {
        File root = imageFs.getRootDir();
        if (new File(imageFs.getLibDir(), "libvulkan_wrapper.so").exists()) return;
        Log.i(TAG, "Installing the graphics runtime into the imagefs");
        TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, context, "graphics_driver/wrapper.tzst", root);
        TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, context, "layers.tzst", root);
        TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, context, "graphics_driver/extra_libs.tzst", root);
    }

    /** IMPURE EDGE STEP (kept: the old code tolerates a failed write and then leaves VK_ICD_FILENAMES out, so the result is a fact). The text is the pure NativeEnvironment.wrapperIcdJson. */
    static File writeIcd(Context context, ImageFs imageFs) {
        File wrapper = new File(imageFs.getLibDir(), "libvulkan_wrapper.so");
        if (!wrapper.exists()) return null;
        File out = new File(new File(context.getFilesDir(), "linux-bionic"), "wrapper_icd.json");
        String json = com.skynetemu.app.launch.linux.NativeEnvironment.wrapperIcdJson(wrapper.getPath());
        out.getParentFile().mkdirs();
        return FileUtils.writeString(out, json) ? out : null;
    }
}
