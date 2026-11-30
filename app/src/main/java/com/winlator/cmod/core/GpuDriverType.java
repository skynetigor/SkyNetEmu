package com.winlator.cmod.core;

import android.content.Context;
import android.os.Environment;
import android.util.Log;

import java.io.File;
import java.util.Locale;

/**
 * Which kind of Vulkan driver the device's GPU can use: Turnip (Adreno), or the phone's own system driver for every GPU without a
 * Turnip build (Mali and the others). The device decides; the settings show the type and do not
 * let it be changed.
 */
public enum GpuDriverType {
    TURNIP("Turnip"),
    SYSTEM("System");

    public final String label;

    GpuDriverType(String label) {
        this.label = label;
    }

    /** A file named like this in Winlator/ on shared storage forces a type ("turnip" or "system"), to try one on a device of the other kind. */
    private static final String OVERRIDE_FILE = "Winlator/gpu-driver-type";

    private static volatile GpuDriverType cached;
    private static volatile boolean rendererProbed;
    private static volatile boolean loggedSystemDriver;
    private static volatile boolean loggedPresentFallback;

    public static GpuDriverType forDevice(Context context) {
        // A named Mali, PowerVR or other non-Adreno GPU has no Turnip build. That beats a failed earlier probe, a
        // kgsl false positive, and a turnip override file.
        if (GpuIdentity.known() == GpuIdentity.Kind.SYSTEM || probeKind(context) == GpuIdentity.Kind.SYSTEM) {
            cached = SYSTEM;
            logSystemDriver(GpuIdentity.identified());
            return SYSTEM;
        }
        GpuDriverType forced = override();
        if (forced != null) return forced;
        GpuDriverType type = cached;
        if (type == null) {
            type = fromDeviceFiles();
            if (type == null) {
                GpuIdentity.Kind kind = probeKind(context);
                // No kernel interface and no named Adreno renderer is not evidence for Turnip.
                if (kind != GpuIdentity.Kind.TURNIP) return SYSTEM;
                type = TURNIP;
            }
            cached = type;
        }
        return type;
    }

    /**
     * The present mode a Linux session should use. A saved native selection becomes a CPU copy when the GPU has no
     * Turnip build. The saved extra is left unchanged.
     */
    public static String linuxVulkanPresent(Context context, String requested) {
        String present = GpuIdentity.linuxVulkanPresent(requested, probe(context));
        if ("native".equals(requested == null ? "" : requested.trim()) && "sw".equals(present) && !loggedPresentFallback) {
            loggedPresentFallback = true;
            Log.i("GpuDriverType", "Software Vulkan present; no Turnip driver for " + GpuIdentity.identified());
        }
        return present;
    }

    /** For a renderer name already in hand (the preset lists filter by it). A known non-Adreno GPU is never Turnip. */
    public static GpuDriverType forRenderer(String renderer) {
        if (GpuIdentity.classify(renderer) == GpuIdentity.Kind.SYSTEM) return SYSTEM;
        GpuDriverType forced = override();
        if (forced != null) return forced;
        String name = renderer == null ? "" : renderer.trim().toLowerCase(Locale.ROOT);
        if (name.isEmpty() || name.contains("unknown")) return TURNIP;
        return fromRenderer(name);
    }

    private static GpuIdentity.Kind probeKind(Context context) {
        return GpuIdentity.classify(GpuIdentity.note(probe(context)));
    }

    /** One Vulkan probe per process until a renderer names a GPU. A failed probe can be replaced by a later read. */
    private static String probe(Context context) {
        if (GpuIdentity.known() != GpuIdentity.Kind.UNKNOWN) return GpuIdentity.identified();
        if (rendererProbed) return "";
        rendererProbed = true;
        String renderer = "";
        try {
            renderer = GPUInformation.getRenderer(null, context);
        }
        catch (Throwable ignored) {
        }
        return GpuIdentity.note(renderer);
    }

    private static void logSystemDriver(String renderer) {
        if (loggedSystemDriver) return;
        loggedSystemDriver = true;
        Log.i("GpuDriverType", "System Vulkan driver for " + renderer);
    }

    static GpuDriverType fromRenderer(String renderer) {
        return renderer.toLowerCase(Locale.ROOT).contains("adreno") ? TURNIP : SYSTEM;
    }

    /** The GPU's kernel interface says it without starting Vulkan: kgsl is Adreno's, /dev/mali0 is Arm's; null when neither is there. */
    private static GpuDriverType fromDeviceFiles() {
        if (new File("/sys/class/kgsl/kgsl-3d0").exists() || new File("/vendor/lib64/hw/vulkan.adreno.so").exists()) return TURNIP;
        if (new File("/dev/mali0").exists()) return SYSTEM;
        return null;
    }

    private static GpuDriverType override() {
        try {
            File file = new File(Environment.getExternalStorageDirectory(), OVERRIDE_FILE);
            if (!file.isFile()) return null;
            String text = FileUtils.readString(file);
            String value = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
            if (value.equals("system")) return SYSTEM;
            if (value.equals("turnip")) return TURNIP;
        }
        catch (Throwable ignored) {
        }
        return null;
    }
}
