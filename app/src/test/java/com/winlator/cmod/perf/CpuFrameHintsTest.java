package com.winlator.cmod.perf;

import static org.junit.Assert.assertEquals;

import java.util.Map;
import java.util.Set;
import org.junit.Test;

public class CpuFrameHintsTest {
    @Test public void picksTheBusiestThreadsAndSkipsIdleAndNewOnes() {
        Map<Integer, Long> before = Map.of(1, 0L, 2, 50L, 3, 0L, 4, 0L, 5, 0L, 6, 0L, 7, 0L);
        Map<Integer, Long> now = Map.of(1, 900L, 2, 149L, 3, 800L, 4, 700L, 5, 600L, 6, 500L, 7, 400L, 8, 9999L);
        assertEquals(Set.of(1, 3, 4, 5, 6), CpuFrameHints.busiest(before, now, 100));
    }

    @Test public void aLevelNeverAimsAboveWhatCanBeShown() {
        assertEquals(0, PerformanceTuning.cpuTargetFps("0", 185));
        assertEquals(185, PerformanceTuning.cpuTargetFps("1", 185));
        assertEquals(60, PerformanceTuning.cpuTargetFps("60", 185));
        assertEquals(30, PerformanceTuning.cpuTargetFps("60", 30));
        assertEquals(185, PerformanceTuning.cpuTargetFps("max", 185));
        assertEquals(0, PerformanceTuning.cpuTargetFps("nonsense", 185));
    }

    @Test public void nothingIsPickedWhenEveryThreadIsIdle() {
        assertEquals(Set.of(), CpuFrameHints.busiest(Map.of(1, 0L), Map.of(1, 99L), 100));
    }
}
