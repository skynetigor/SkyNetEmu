package com.winlator.cmod.telemetry;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the app was doing when it froze, out of the thread dump Android keeps for such an exit: the main thread's stack, and the stack of the thread that holds the
 * lock it waits for. Of a native library only its name is kept, so the text has no file paths.
 */
final class AnrTrace {
    private static final int MAX_FRAMES = 45;
    private static final int MAX_LINES_READ = 200_000;
    private static final Pattern THREAD = Pattern.compile("^\"[^\"]*\".*\\btid=(\\d+)\\s*(\\S*)");
    private static final Pattern HOLDER = Pattern.compile("held by thread (\\d+)");
    private static final Pattern NATIVE = Pattern.compile("^native: (#\\d+) pc \\S+\\s+(\\S+)(?:\\s+(\\(.*))?$");
    private static final Pattern BUILD_ID = Pattern.compile("\\s*\\(BuildId: [^)]*\\)");

    private AnrTrace() {}

    /** The text, or null when the dump has no main thread. */
    static String read(InputStream in) throws IOException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        StringBuilder out = new StringBuilder();
        String wanted = "1", holder = null;
        boolean inside = false;
        int frames = 0;
        String line;
        for (int n = 0; n < MAX_LINES_READ && (line = reader.readLine()) != null; n++) {
            String text = line.trim();
            if (!inside) {
                Matcher thread = THREAD.matcher(text);
                if (!thread.find() || !thread.group(1).equals(wanted)) continue;
                out.append(holder == null ? "main thread" : "thread " + holder + ", which holds the lock").append(": ").append(thread.group(2)).append('\n');
                inside = true;
                frames = 0;
                continue;
            }
            if (text.isEmpty()) {   // the end of the thread
                if (holder == null || wanted.equals(holder) && out.indexOf("which holds the lock") >= 0) break;
                wanted = holder;
                inside = false;
                continue;
            }
            Matcher waits = HOLDER.matcher(text);
            if (holder == null && waits.find()) holder = waits.group(1);
            String frame = frame(text);
            if (frame != null && frames++ < MAX_FRAMES) out.append("  ").append(frame).append('\n');
        }
        return out.length() == 0 ? null : out.toString();
    }

    private static String frame(String text) {
        if (text.startsWith("at ") || text.startsWith("- ")) return text;
        Matcher frame = NATIVE.matcher(text);
        if (!frame.matches()) return null;
        String library = frame.group(2).substring(frame.group(2).lastIndexOf('/') + 1);
        String symbol = frame.group(3) == null ? "" : BUILD_ID.matcher(frame.group(3)).replaceAll("");
        return frame.group(1) + " " + library + (symbol.isEmpty() ? "" : " " + symbol);
    }
}
