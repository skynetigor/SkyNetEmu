package com.winlator.cmod.perf;

public final class RefreshRatePolicy {
    /** RedMagic ignores a game that asks for more than 120 Hz while its own setting is automatic. */
    private static final float GENERATION_RATE = 120f;

    private RefreshRatePolicy() {}

    public static float choose(float[] rates, int cap) {
        float highest = 0, above = Float.POSITIVE_INFINITY, multiple = Float.POSITIVE_INFINITY;
        for (float rate : rates) {
            if (!Float.isFinite(rate) || rate <= 0) continue;
            highest = Math.max(highest, rate);
            if (cap <= 0 || rate + 0.25f < cap) continue;
            above = Math.min(above, rate);
            int divisor = Math.round(rate / cap);
            if (divisor > 0 && Math.abs(rate - divisor * (float) cap) <= 0.25f)
                multiple = Math.min(multiple, rate);
        }
        if (cap <= 0) return highest;
        return Float.isFinite(multiple) ? multiple : Float.isFinite(above) ? above : highest;
    }

    /**
     * The panel rate frame generation should run at: the rate in use when it is already enough, otherwise the
     * highest one up to {@link #GENERATION_RATE}, or the lowest one above it when the panel has nothing between.
     */
    public static float forGeneration(float[] rates, float current) {
        float below = 0, above = Float.POSITIVE_INFINITY;
        for (float rate : rates) {
            if (!Float.isFinite(rate) || rate <= 0) continue;
            if (rate <= GENERATION_RATE + 0.5f) below = Math.max(below, rate);
            else above = Math.min(above, rate);
        }
        float wanted = below > 60.5f || !Float.isFinite(above) ? below : above;
        return Math.max(wanted, current);
    }
}
