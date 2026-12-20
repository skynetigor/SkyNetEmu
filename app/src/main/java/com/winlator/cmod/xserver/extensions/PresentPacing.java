package com.winlator.cmod.xserver.extensions;

import java.io.FileWriter;
import java.io.IOException;
import java.util.Arrays;

/**
 * Frame pacing as the X server sees it: the time between one Present request and the next from the program, summarised every
 * five seconds (median, 90th and 99th percentile, longest, and how many were over 25, 33 and 50 ms) and every gap over 40 ms
 * with its wall-clock time, appended to Winlator/xstats.txt. Only runs while the container's `.xstats` file exists
 * (XClientRequestHandler.stats). The display shows exactly these gaps (a program's frames are shown when they arrive), so a
 * long gap here is a hitch the player sees.
 */
final class PresentPacing {
    private static final long WINDOW_NS = 5_000_000_000L;
    private static long last;
    private static long windowStart;
    private static long[] gaps = new long[2048];
    private static int count;

    private PresentPacing() {}

    static synchronized void record(long now) {
        if (last != 0) {
            long gap = now - last;
            if (count == gaps.length) gaps = Arrays.copyOf(gaps, count * 2);
            gaps[count++] = gap;
            if (gap > 40_000_000L) write("hitch t=" + System.currentTimeMillis() / 1000 + "." + (System.currentTimeMillis() % 1000 / 100) + " gap=" + gap / 1_000_000 + "ms\n");
        }
        last = now;
        if (windowStart == 0) windowStart = now;
        if (now - windowStart >= WINDOW_NS && count > 0) {
            long[] sorted = Arrays.copyOf(gaps, count);
            Arrays.sort(sorted);
            int over25 = 0, over33 = 0, over50 = 0;
            for (long g : sorted) { if (g > 25_000_000L) over25++; if (g > 33_400_000L) over33++; if (g > 50_000_000L) over50++; }
            write("pace t=" + System.currentTimeMillis() / 1000 + " n=" + count + " p50=" + ms(sorted[count / 2]) + " p90=" + ms(sorted[count * 9 / 10])
                    + " p99=" + ms(sorted[Math.min(count - 1, count * 99 / 100)]) + " max=" + ms(sorted[count - 1])
                    + " >25=" + over25 + " >33=" + over33 + " >50=" + over50 + "\n");
            StringBuilder seq = new StringBuilder("seq");
            for (int i = Math.max(0, count - 40); i < count; i++) seq.append(' ').append(Math.round(gaps[i] / 1e5) / 10.0);
            write(seq + "\n");
            count = 0;
            windowStart = now;
        }
    }

    private static String ms(long ns) { return String.format(java.util.Locale.ROOT, "%.1f", ns / 1e6); }

    private static void write(String line) {
        try (FileWriter w = new FileWriter("/storage/emulated/0/Winlator/xstats.txt", true)) { w.write(line); } catch (IOException ignored) { }
    }
}
