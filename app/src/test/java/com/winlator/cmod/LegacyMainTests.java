package com.winlator.cmod;

import org.junit.Test;

/** Runs the two existing main()-style host checks under JUnit so Gradle executes them (they were never run by testDebugUnitTest). */
public class LegacyMainTests {
    @Test
    public void gpuIdentity() {
        com.winlator.cmod.core.GpuIdentityTest.main(new String[0]);
    }

    @Test
    public void venusRoute() {
        com.winlator.cmod.core.VenusRouteTest.main(new String[0]);
    }
}
