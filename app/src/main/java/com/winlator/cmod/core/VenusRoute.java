package com.winlator.cmod.core;

/**
 * When a known non-Adreno GPU may use the Venus guest ICD. Host Vulkan below 1.2 cannot run it.
 * An unreadable version does not block: a failed probe is not evidence the driver is too old.
 */
public final class VenusRoute {
    private VenusRoute() {}

    public static boolean selected(GpuIdentity.Kind kind, boolean packaged, String api) {
        return kind == GpuIdentity.Kind.SYSTEM && packaged && hostVulkanTooOld(api) == null;
    }

    /** The reported API string when it is below 1.2; null when it is new enough or cannot be read. */
    public static String hostVulkanTooOld(String api) {
        if (api == null) return null;
        String trimmed = api.trim();
        if (trimmed.isEmpty() || trimmed.equalsIgnoreCase("Unknown")) return null;
        String[] parts = trimmed.split("\\.");
        if (parts.length < 2) return null;
        int major;
        int minor;
        try {
            major = Integer.parseInt(parts[0].trim());
            minor = Integer.parseInt(parts[1].trim());
        } catch (NumberFormatException e) {
            return null;
        }
        if (major < 1 || (major == 1 && minor < 2)) return trimmed;
        return null;
    }
}
