package com.winlator.cmod.perf;

import android.content.Context;
import android.os.Build;
import android.os.PerformanceHintManager;
import android.util.Log;
import java.io.File;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntSupplier;

/**
 * Tells Android how long the game's frames take, so the CPU governor raises the clocks while the game misses its target.
 * An emulated game's main and driver threads often run in turns. Each looks half idle, and the governor left them near 1 GHz
 * of 4.6 (Euro Truck Simulator 2: about 55 FPS, and 155-184 with the clocks up). The reports are measured frame times, so the
 * request fades once the target is reached. All calls except {@link #frame} come from the {@link PerformanceSession} worker.
 */
final class CpuFrameHints {
    static final long PERIOD_MS = 100;
    private static final int MAX_THREADS = 5;
    private static final long SCAN_NS = 2_000_000_000L;
    private static final long STALL_NS = 2_000_000_000L;
    private static final AtomicLong frames = new AtomicLong();
    private final PerformanceHintManager manager;
    private final IntSupplier reachableFps;
    private PerformanceHintManager.Session session;
    private Map<Integer, Long> usage = new HashMap<>();
    private Set<Integer> hinted = Collections.emptySet();
    private long scannedNs, lastFrames, lastNs, targetNs;
    private double fps;
    private boolean maximum;

    /** One frame of the game arrived (any thread). */
    static void frame() { frames.incrementAndGet(); }

    CpuFrameHints(Context context, IntSupplier reachableFps) {
        manager = Build.VERSION.SDK_INT >= 31 ? context.getSystemService(PerformanceHintManager.class) : null;
        this.reachableFps = reachableFps;
    }

    /** @param level see {@link PerformanceTuning#cpuTargetFps} */
    void update(String level) {
        if (manager == null) return;
        int wanted = level.equals("0") ? 0 : PerformanceTuning.cpuTargetFps(level, reachableFps.getAsInt());
        if (wanted == 0) { close(); return; }
        maximum = level.equals(PerformanceTuning.CPU_LEVEL_MAX);
        long target = 1_000_000_000L / Math.max(30, wanted);
        long now = System.nanoTime(), count = frames.get();
        if (now - scannedNs >= SCAN_NS) { scan(now - scannedNs, target); scannedNs = now; }
        long elapsed = now - lastNs, drawn = count - lastFrames;
        // A few frames per report: one slow frame must not swing the clocks, and a loading screen reports nothing.
        if (elapsed < STALL_NS && drawn < 3) return;
        lastNs = now; lastFrames = count;
        fps = elapsed < STALL_NS ? drawn * 1e9 / elapsed : 0;
        if (session == null || fps == 0) return;
        if (target != targetNs) { session.updateTargetWorkDuration(target); targetNs = target; }
        long actual = elapsed / drawn;
        // Maximum: always late, so Android keeps raising the clocks as far as its own heat limits allow.
        session.reportActualWorkDuration(maximum ? Math.max(actual, target * 2) : actual);
    }

    String status() {
        return manager == null ? "unsupported" : session == null ? "waiting"
                : maximum ? String.format(Locale.US, "%.0f FPS, no limit (%d threads)", fps, hinted.size())
                : String.format(Locale.US, "%.0f FPS, target %.0f (%d threads)", fps, 1e9 / targetNs, hinted.size());
    }

    private void close() {
        if (session != null) session.close();
        session = null; hinted = Collections.emptySet(); usage = new HashMap<>(); scannedNs = 0; lastNs = 0;
    }

    /** Picks the busiest threads of the guest's processes (every other process of this app's user). */
    private void scan(long elapsedNs, long target) {
        Map<Integer, Long> now = new HashMap<>();
        File[] processes = new File("/proc").listFiles();
        if (processes == null) return;
        for (File process : processes) {
            int pid = number(process.getName());
            if (pid <= 0 || pid == android.os.Process.myPid()) continue;
            File[] tasks = new File(process, "task").listFiles();
            if (tasks == null) continue;
            for (File task : tasks) {
                try {
                    String stat = new String(Files.readAllBytes(new File(task, "schedstat").toPath()));
                    now.put(number(task.getName()), Long.parseLong(stat.substring(0, stat.indexOf(' '))));
                } catch (Exception ignored) {}
            }
        }
        Set<Integer> busiest = busiest(usage, now, elapsedNs / 10);
        usage = now;
        if (busiest.isEmpty() || busiest.equals(hinted)) return;
        int[] tids = new int[busiest.size()];
        int i = 0;
        for (int tid : busiest) tids[i++] = tid;
        try {
            if (session != null && Build.VERSION.SDK_INT >= 34) session.setThreads(tids);
            else {
                if (session != null) session.close();
                targetNs = target;
                session = manager.createHintSession(tids, targetNs);
            }
            hinted = session == null ? Collections.emptySet() : busiest;
        } catch (RuntimeException e) {
            // A thread ended between the scan and the call: the next scan picks again.
            Log.d("PerformanceTuning", "CPU hint threads refused", e);
            hinted = Collections.emptySet();
        }
    }

    /** The threads that used at least {@code minimum} ns of CPU time since the last scan, at most {@link #MAX_THREADS}. */
    static Set<Integer> busiest(Map<Integer, Long> before, Map<Integer, Long> now, long minimum) {
        List<long[]> used = new ArrayList<>();
        for (Map.Entry<Integer, Long> e : now.entrySet()) {
            Long old = before.get(e.getKey());
            if (old != null && e.getValue() - old >= minimum) used.add(new long[]{e.getValue() - old, e.getKey()});
        }
        used.sort((a, b) -> Long.compare(b[0], a[0]));
        Set<Integer> result = new TreeSet<>();
        for (int i = 0; i < Math.min(MAX_THREADS, used.size()); i++) result.add((int) used.get(i)[1]);
        return result;
    }

    private static int number(String value) {
        try { return Integer.parseInt(value); } catch (NumberFormatException e) { return -1; }
    }
}
