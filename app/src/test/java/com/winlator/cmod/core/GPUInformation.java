package com.winlator.cmod.core;

import android.content.Context;

/**
 * Test double that shadows the production class of the same name (test classes come first on the unit-test classpath).
 * The real one calls System.loadLibrary("winlator") in its static initialiser, and DefaultVersion (hence Container)
 * calls it while loading, so no Container can exist on the JVM without this seam.
 */
public abstract class GPUInformation {
    public static String renderer = "Adreno (TM) 830";

    public static boolean isAdrenoGPU(Context context) {
        return renderer.toLowerCase().contains("adreno");
    }

    public static boolean isDriverSupported(String driverName, Context context) {
        return isAdrenoGPU(context) || "System".equals(driverName);
    }

    public static String getVulkanVersion(String driverName, Context context) { return "1.3.0"; }

    public static int getVendorID(String driverName, Context context) { return 0x5143; }

    public static String getRenderer(String driverName, Context context) { return renderer; }

    public static String[] enumerateExtensions(String driverName, Context context) { return new String[0]; }
}
