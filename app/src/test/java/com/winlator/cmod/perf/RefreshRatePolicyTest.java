package com.winlator.cmod.perf;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class RefreshRatePolicyTest {
    private static final float[] ASTRA_2 = {60.000004f, 185.00002f, 165f, 144.00002f, 120.00001f, 90f};

    private static void generation(String what, float expected, float current, float... rates) {
        assertEquals(what, expected, RefreshRatePolicy.forGeneration(rates, current), 0.01f);
    }

    @Test
    public void frameGenerationAsksForMoreThanTheSixtyHertzAPhoneGivesToGames() {
        generation("RedMagic ignores a game that asks for more than 120", 120f, 60.000004f, ASTRA_2);
        generation("nothing at 120", 90f, 60f, 60f, 90f);
        generation("nothing between 60 and 144", 144f, 60f, 60f, 144f, 165f);
        generation("a 60 Hz panel", 60f, 60f, 60f);
    }

    @Test
    public void frameGenerationLeavesAFasterPanelAlone() {
        generation("185 Hz picked by hand", 185.00002f, 185.00002f, ASTRA_2);
        generation("already at 120", 120.00001f, 120.00001f, ASTRA_2);
    }
}
