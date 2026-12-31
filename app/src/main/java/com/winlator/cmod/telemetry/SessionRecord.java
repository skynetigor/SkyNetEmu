package com.winlator.cmod.telemetry;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.os.Build;
import android.os.Process;

import com.winlator.cmod.BuildConfig;
import com.winlator.cmod.core.FileUtils;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * The game session that is running, in one small file. A session that ends the usual way removes it. When the process went away without that (the system ended it, the
 * app was swiped away, it froze or crashed), the next start finds the file and sends the {@code session_ended} the session could not send, with the reason Android gives.
 */
final class SessionRecord {
    private static final String FILE = "telemetry/session.json", LAST = "telemetry/session-last.json";

    private static JSONObject current;

    /** How Android says a process ended. */
    static final class Exit {
        final String reason, description;
        final int status;
        final long time;

        Exit(String reason, String description, int status, long time) {
            this.reason = reason;
            this.description = description;
            this.status = status;
            this.time = time;
        }
    }

    private SessionRecord() {}

    /** A session starts. {@code fields} are names and values as for {@link Telemetry#event}. */
    static synchronized void begin(Object... fields) {
        if (!Telemetry.isEnabled()) return;
        try {
            current = new JSONObject().put("start", System.currentTimeMillis()).put("pid", Process.myPid())
                    .put("session", Telemetry.SESSION_ID).put("version", BuildConfig.VERSION_NAME);
            write(0, fields);
        }
        catch (JSONException e) {
            current = null;
        }
    }

    /** What is known by now; ignored once the session has ended, so a late caller cannot bring it back. */
    static synchronized void update(long elapsedMs, Object... fields) {
        if (current == null) return;
        try { write(elapsedMs, fields); }
        catch (JSONException ignored) {}
    }

    /** The user swiped the app away: the process ends in a moment, and that is no failure. */
    static synchronized void leave() {
        if (current == null) return;
        try {
            current.put("left", true);
            store();
        }
        catch (JSONException ignored) {}
    }

    /** The session ended the usual way. */
    static synchronized void end() {
        if (current == null) return;
        current = null;
        Context context = Telemetry.context();
        if (context != null) new File(context.getFilesDir(), FILE).delete();
    }

    private static void write(long elapsedMs, Object... fields) throws JSONException {
        JSONObject values = new JSONObject();
        for (int i = 0; i + 1 < fields.length; i += 2) values.putOpt(String.valueOf(fields[i]), fields[i + 1]);
        current.put("elapsed", elapsedMs).put("fields", values);
        store();
    }

    /** Written beside and renamed: a process that ends in the middle leaves the previous state, not half a file. */
    private static void store() {
        Context context = Telemetry.context();
        if (context == null) return;
        File file = new File(context.getFilesDir(), FILE), part = new File(file.getPath() + ".part");
        File dir = file.getParentFile();
        if (!dir.isDirectory()) dir.mkdirs();
        if (FileUtils.writeString(part, current.toString())) part.renameTo(file);
    }

    /** At the start of the app, before a new session can begin: what the last run left is put aside for {@link #report}. */
    static void setAside(Context context) {
        File file = new File(context.getFilesDir(), FILE);
        if (file.isFile()) file.renameTo(new File(context.getFilesDir(), LAST));
    }

    static void report(Context context) {
        File file = new File(context.getFilesDir(), LAST);
        if (!file.isFile()) return;
        String text = FileUtils.readString(file);
        file.delete();
        if (text == null) return;
        try {
            JSONObject record = new JSONObject(text);
            JSONObject ending = ending(record, exit(context, record.getInt("pid"), record.getLong("start")));
            List<Object> fields = new ArrayList<>();
            for (Iterator<String> keys = ending.keys(); keys.hasNext(); ) {
                String key = keys.next();
                fields.add(key);
                fields.add(ending.get(key));
            }
            Telemetry.event("skynet.game_session", "session_ended",
                    "user".equals(ending.getString("skynet.exit.kind")) ? "success" : "failure", fields.toArray());
        }
        catch (JSONException ignored) {}
    }

    /** Telemetry was turned off: nothing of the session is kept. */
    static synchronized void forget(Context context) {
        current = null;
        new File(context.getFilesDir(), FILE).delete();
        new File(context.getFilesDir(), LAST).delete();
    }

    /** The fields of the event for a session that did not end the usual way. {@code exit} is null when Android has no record of it (a restarted phone, Android 10). */
    static JSONObject ending(JSONObject record, Exit exit) throws JSONException {
        JSONObject fields = new JSONObject(record.getJSONObject("fields").toString());
        long start = record.getLong("start"), elapsed = record.optLong("elapsed");
        boolean left = record.optBoolean("left");
        String reason = left ? "swiped_away" : exit == null ? "unknown" : exit.reason;
        // A program that had ended by itself before stays that: what followed was only the message about it.
        if (!"wine_exit".equals(fields.optString("skynet.exit.kind"))) fields.put("skynet.exit.kind", left ? "user" : kind(reason));
        fields.put("event.duration", Math.max(0, exit != null && exit.time > start ? exit.time - start : elapsed) * 1_000_000L);
        fields.put("error.type", reason);
        fields.put("error.message", (exit == null || exit.description.isEmpty() ? "" : exit.description + "; ")
                + "status " + (exit == null ? "unknown" : exit.status) + ", last note after " + elapsed / 1000 + " s, "
                + (fields.has("skynet.time_to_window_ms") ? "a window was shown" : "no window yet"));
        if (exit != null) fields.put("skynet.error.occurred_at", exit.time);
        // The event belongs to the run that started the game, not to the one that reports it.
        fields.put("session.id", record.getString("session"));
        fields.put("service.version", record.getString("version"));
        return fields;
    }

    private static String kind(String reason) {
        switch (reason) {
            case "crash": case "crash_native": case "anr": return "crash";
            case "user_requested": case "user_stopped": case "package_updated": return "user";
            default: return "killed";
        }
    }

    private static Exit exit(Context context, int pid, long since) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null;
        try {
            ActivityManager manager = context.getSystemService(ActivityManager.class);
            for (ApplicationExitInfo info : manager.getHistoricalProcessExitReasons(context.getPackageName(), pid, 5)) {
                if (info.getTimestamp() < since) continue;
                return new Exit(reasonName(info.getReason()), info.getDescription() == null ? "" : info.getDescription(), info.getStatus(), info.getTimestamp());
            }
        }
        catch (RuntimeException ignored) {}
        return null;
    }

    /** Android's reasons, by number: some are newer than the oldest Android the app runs on. */
    private static String reasonName(int reason) {
        switch (reason) {
            case 1: return "exit_self";
            case 2: return "signaled";
            case 3: return "low_memory";
            case 4: return "crash";
            case 5: return "crash_native";
            case 6: return "anr";
            case 7: return "initialization_failure";
            case 8: return "permission_change";
            case 9: return "excessive_resource_usage";
            case 10: return "user_requested";
            case 11: return "user_stopped";
            case 12: return "dependency_died";
            case 13: return "other";
            case 14: return "freezer";
            case 15: return "package_state_change";
            case 16: return "package_updated";
            default: return "unknown";
        }
    }
}
