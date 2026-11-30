package com.winlator.cmod.core;

/** Host checks for the Dimensity/Mali driver decision. No Android APIs. */
public final class GpuIdentityTest {
    public static void main(String[] args) {
        reset();
        expect(GpuIdentity.classify(null) == GpuIdentity.Kind.UNKNOWN, "null");
        expect(GpuIdentity.classify("") == GpuIdentity.Kind.UNKNOWN, "empty");
        expect(GpuIdentity.classify("Unknown") == GpuIdentity.Kind.UNKNOWN, "Unknown");
        expect(GpuIdentity.classify("unknown device") == GpuIdentity.Kind.UNKNOWN, "unknown device");
        expect(GpuIdentity.classify("Adreno (TM) 740") == GpuIdentity.Kind.TURNIP, "Adreno 740");
        expect(GpuIdentity.classify("adreno 830") == GpuIdentity.Kind.TURNIP, "adreno 830");
        expect(GpuIdentity.classify("Mali-G610 MC6") == GpuIdentity.Kind.SYSTEM, "Mali-G610");
        expect(GpuIdentity.classify("Mali-G720-Immortalis MC12") == GpuIdentity.Kind.SYSTEM, "Immortalis Mali");
        expect(GpuIdentity.classify("PowerVR Rogue GE8320") == GpuIdentity.Kind.SYSTEM, "PowerVR");

        expect("sw".equals(GpuIdentity.linuxVulkanPresent("native", "Mali-G610 MC6")), "Mali native falls back");
        expect("native".equals(GpuIdentity.linuxVulkanPresent("native", "Adreno (TM) 740")), "Adreno stays native");
        expect("sw".equals(GpuIdentity.linuxVulkanPresent("sw", "Adreno (TM) 740")), "explicit software stays");
        expect("sw".equals(GpuIdentity.linuxVulkanPresent("", "Adreno (TM) 740")), "empty request is software");
        reset();
        expect("native".equals(GpuIdentity.linuxVulkanPresent("native", null)), "unreadable stays native");
        expect("native".equals(GpuIdentity.linuxVulkanPresent("native", "Unknown")), "Unknown stays native");

        reset();
        expect("native".equals(GpuIdentity.linuxVulkanPresent("native", "Unknown")), "failed probe first");
        expect("sw".equals(GpuIdentity.linuxVulkanPresent("native", "Mali-G720-Immortalis MC12")), "later Mali wins");
        expect("sw".equals(GpuIdentity.linuxVulkanPresent("native", "Unknown")), "failed reread keeps Mali");
        expect("native".equals(GpuIdentity.linuxVulkanPresent("native", "Adreno (TM) 830")), "later Adreno restores native");

        expect(GpuIdentity.useSystemDriver(GpuIdentity.Kind.SYSTEM, true), "named non-Adreno beats Turnip evidence");
        expect(!GpuIdentity.useSystemDriver(GpuIdentity.Kind.TURNIP, false), "Adreno stays on the catalog");
        expect(GpuIdentity.useSystemDriver(GpuIdentity.Kind.UNKNOWN, false), "unreadable without Turnip evidence");
        expect(!GpuIdentity.useSystemDriver(GpuIdentity.Kind.UNKNOWN, true), "unreadable Adreno kernel stays Turnip");
        System.out.println("GpuIdentityTest ok");
    }

    private static void reset() {
        GpuIdentity.resetForTest();
    }

    private static void expect(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }
}
