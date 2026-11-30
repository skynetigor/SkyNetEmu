package com.winlator.cmod.core;

import java.util.Locale;

/**
 * Names a GPU from a renderer string without starting Vulkan or reading device files.
 * An empty or failed probe is unknown, not Adreno. A later successful read replaces it.
 */
public final class GpuIdentity {
    public enum Kind {
        TURNIP,
        SYSTEM,
        UNKNOWN
    }

    private static volatile String identified;

    private GpuIdentity() {}

    public static Kind classify(String renderer) {
        String name = renderer == null ? "" : renderer.trim().toLowerCase(Locale.ROOT);
        if (name.isEmpty() || name.contains("unknown")) return Kind.UNKNOWN;
        return name.contains("adreno") ? Kind.TURNIP : Kind.SYSTEM;
    }

    /** Remember a renderer that names a GPU. "Unknown" does not erase an earlier identification. */
    public static synchronized String note(String renderer) {
        if (classify(renderer) != Kind.UNKNOWN) identified = renderer.trim();
        return identified != null ? identified : (renderer == null ? "" : renderer);
    }

    public static synchronized Kind known() {
        return classify(identified);
    }

    public static synchronized String identified() {
        return identified == null ? "" : identified;
    }

    static synchronized void resetForTest() {
        identified = null;
    }

    /**
     * Saved native present becomes a CPU copy when this read, or an earlier successful read, names a GPU with no
     * Turnip build. An unreadable renderer stays as requested so a failed Adreno probe is not forced onto the CPU path.
     */
    public static String linuxVulkanPresent(String requested, String renderer) {
        String present = requested == null || requested.trim().isEmpty() ? "sw" : requested.trim();
        if ("native".equals(present) && classify(note(renderer)) == Kind.SYSTEM) return "sw";
        return present;
    }

    /** True when the renderer is a known non-Adreno GPU, or when nothing identifies a Turnip device. */
    public static boolean useSystemDriver(Kind renderer, boolean kernelOrForcedTurnip) {
        if (renderer == Kind.SYSTEM) return true;
        if (renderer == Kind.TURNIP) return false;
        return !kernelOrForcedTurnip;
    }
}
