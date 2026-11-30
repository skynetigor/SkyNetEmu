package com.winlator.cmod.core;

/** Host checks for the Mali Venus selection rule. No Android APIs. */
public final class VenusRouteTest {
    public static void main(String[] args) {
        expect(VenusRoute.selected(GpuIdentity.Kind.SYSTEM, true, "1.3.279"), "Mali with Vulkan 1.3");
        expect(VenusRoute.selected(GpuIdentity.Kind.SYSTEM, true, null), "unreadable version does not block");
        expect(VenusRoute.selected(GpuIdentity.Kind.SYSTEM, true, "Unknown"), "Unknown version does not block");
        expect(!VenusRoute.selected(GpuIdentity.Kind.SYSTEM, true, "1.1.128"), "below 1.2 is refused");
        expect(!VenusRoute.selected(GpuIdentity.Kind.SYSTEM, true, "1.1"), "1.1 is refused");
        expect(!VenusRoute.selected(GpuIdentity.Kind.SYSTEM, false, "1.3"), "missing component");
        expect(!VenusRoute.selected(GpuIdentity.Kind.TURNIP, true, "1.3"), "Adreno stays on Turnip");
        expect(!VenusRoute.selected(GpuIdentity.Kind.UNKNOWN, true, "1.3"), "unidentified GPU is not guessed");
        expect(VenusRoute.hostVulkanTooOld("1.0.42") != null, "1.0 is too old");
        expect(VenusRoute.hostVulkanTooOld("1.2") == null, "1.2 is enough");
        expect(VenusRoute.hostVulkanTooOld("not-a-version") == null, "garbage does not block");
        System.out.println("VenusRouteTest ok");
    }

    private static void expect(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }
}
