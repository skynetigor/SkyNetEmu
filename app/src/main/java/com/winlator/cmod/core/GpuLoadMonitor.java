package com.winlator.cmod.core;

import android.os.SystemClock;

import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

/**
 * The GPU's load for the HUD. The system's own file ({@link GpuLoad}) is used while it answers. Many phones block that file for apps
 * (Xiaomi, vivo, Honor and Motorola with Adreno) or leave it at 0 while a game runs; then the Adreno driver's timestamps
 * ({@link KgslBusy}) say how busy the GPU is. Nothing is given up for good: what does not answer is tried again after a while.
 */
public final class GpuLoadMonitor {
    /** Running totals of a second source: samples in which the GPU was busy, all samples, samples in which new work had started. */
    interface Counter {
        /** Starts counting (again); false when this device does not have the source. */
        boolean start();

        long[] totals();

        void stop();
    }

    private static final int ZEROS_IN_DOUBT = 3;
    /** The counter must see at least this load, this often in a row, before a file that says 0 counts as wrong. */
    private static final int WRONG_FROM_PERCENT = 5, WRONG_AFTER = 3;
    private static final int GIVE_UP_SAMPLES = 2500;
    private static final long RETRY_MS = 30_000L;

    private final IntSupplier file;
    private final Counter counter;
    private final LongSupplier clock;

    private int zeros, disagreements;
    private boolean fileIsWrong;
    private boolean counting, moved;
    private long retryAt = Long.MIN_VALUE;
    private long[] previous;
    private long unmoved;

    public GpuLoadMonitor() {
        this(newFile(), new KgslBusy(), SystemClock::elapsedRealtime);
    }

    GpuLoadMonitor(IntSupplier file, Counter counter, LongSupplier clock) {
        this.file = file;
        this.counter = counter;
        this.clock = clock;
    }

    private static IntSupplier newFile() {
        GpuLoad load = new GpuLoad();
        return load::read;
    }

    /** The load in percent since the previous call, or -1 when no source knows it (yet). */
    public synchronized int read() {
        int fromFile = file.getAsInt();
        if (fromFile > 0 && !fileIsWrong) {
            zeros = 0;
            disagreements = 0;
            stop();
            return fromFile;
        }
        if (fromFile == 0 && zeros < ZEROS_IN_DOUBT) zeros++;
        if (fromFile == 0 && !fileIsWrong && zeros < ZEROS_IN_DOUBT) return 0;

        int counted = count();
        if (counted < 0) return fromFile;
        if (fromFile >= 0 && !fileIsWrong) {
            disagreements = counted >= WRONG_FROM_PERCENT ? disagreements + 1 : 0;
            if (disagreements >= WRONG_AFTER) fileIsWrong = true;
        }
        return counted;
    }

    /** Ends the counting; the next {@link #read} starts it again when it is needed. */
    public synchronized void stop() {
        if (!counting) return;
        counter.stop();
        counting = false;
        previous = null;
    }

    private int count() {
        long now = clock.getAsLong();
        if (now < retryAt) return -1;
        if (!counter.start()) {
            counting = false;
            retryAt = now + RETRY_MS;
            return -1;
        }
        if (!counting) {
            counting = true;
            moved = false;
            unmoved = 0;
        }
        long[] totals = counter.totals(), before = previous;
        previous = totals;
        if (totals == null || before == null) return -1;
        long samples = totals[1] - before[1];
        if (samples <= 0) return -1;
        if (totals[2] > before[2]) moved = true;
        if (!moved) {   // timestamps that never change say nothing about the load
            unmoved += samples;
            if (unmoved >= GIVE_UP_SAMPLES) {
                stop();
                retryAt = now + RETRY_MS;
            }
            return -1;
        }
        return (int) Math.max(0L, Math.min(100L, Math.round((totals[0] - before[0]) * 100.0 / samples)));
    }
}
