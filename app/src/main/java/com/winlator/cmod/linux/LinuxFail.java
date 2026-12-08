package com.winlator.cmod.linux;

import android.util.Log;

import com.winlator.cmod.telemetry.ErrorReporter;

/** Logs a failure of the Linux side and sends it (with its stack trace, when there is a throwable) when the user has turned telemetry on. */
public final class LinuxFail {
    private LinuxFail() {}

    public static void e(String tag, String message) { e(tag, message, null); }

    public static void e(String tag, String message, Throwable error) {
        Log.e(tag, message, error);
        ErrorReporter.linux(tag, message, error);
    }

    public static void w(String tag, String message) { w(tag, message, null); }

    public static void w(String tag, String message, Throwable error) {
        Log.w(tag, message, error);
        ErrorReporter.linux(tag, message, error);
    }
}
