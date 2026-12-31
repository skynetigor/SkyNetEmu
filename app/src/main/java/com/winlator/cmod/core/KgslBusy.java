package com.winlator.cmod.core;

import android.util.Log;

/**
 * The whole GPU's busy share on Adreno, counted from the timestamps the driver shows to every app (cpp/gpuusage/kgsl_busy.c). It only
 * reads: no work is given to the GPU and no clock is changed. A native thread samples every two milliseconds between {@link #start} and
 * {@link #stop}, and ends by itself when nobody asks for five seconds.
 */
final class KgslBusy implements GpuLoadMonitor.Counter {
    private static final String TAG = "GpuLoad";
    private static final boolean LOADED = load();

    private long handle;

    private static boolean load() {
        try {
            System.loadLibrary("gpuusage");
            return true;
        }
        catch (Throwable e) {
            Log.w(TAG, "The GPU load library did not load: " + e);
            return false;
        }
    }

    @Override
    public boolean start() {
        if (!LOADED) return false;
        if (handle == 0L) {
            int[] error = new int[1];
            handle = nativeOpen(error);
            if (handle == 0L) {
                Log.i(TAG, "No GPU load from the Adreno driver (error " + error[0] + ")");
                return false;
            }
            Log.i(TAG, "GPU load from the Adreno driver's timestamps, mode " + nativeMode(handle));
        }
        nativeRun(handle, true);
        return true;
    }

    @Override
    public long[] totals() {
        long[] out = new long[3];
        return handle != 0L && nativeRead(handle, out) ? out : null;
    }

    @Override
    public void stop() {
        if (handle != 0L) nativeClose(handle);
        handle = 0L;
    }

    private static native long nativeOpen(int[] error);
    private static native int nativeMode(long handle);
    private static native void nativeRun(long handle, boolean on);
    private static native boolean nativeRead(long handle, long[] out);
    private static native void nativeClose(long handle);
}
