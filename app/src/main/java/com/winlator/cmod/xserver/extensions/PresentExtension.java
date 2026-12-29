package com.winlator.cmod.xserver.extensions;

import android.util.Log;
import static com.winlator.cmod.xserver.XClientRequestHandler.RESPONSE_CODE_SUCCESS;

import android.util.SparseArray;

import com.winlator.cmod.renderer.GPUImage;
import com.winlator.cmod.xconnector.XInputStream;
import com.winlator.cmod.xconnector.XOutputStream;
import com.winlator.cmod.xconnector.XStreamLock;
import com.winlator.cmod.xserver.Bitmask;
import com.winlator.cmod.xserver.Drawable;
import com.winlator.cmod.xserver.Pixmap;
import com.winlator.cmod.xserver.Window;
import com.winlator.cmod.xserver.WindowManager;
import com.winlator.cmod.xserver.XClient;
import com.winlator.cmod.xserver.XLock;
import com.winlator.cmod.xserver.XResource;
import com.winlator.cmod.xserver.XResourceManager;
import com.winlator.cmod.xserver.XServer;
import com.winlator.cmod.xserver.errors.BadImplementation;
import com.winlator.cmod.xserver.errors.BadMatch;
import com.winlator.cmod.xserver.errors.BadPixmap;
import com.winlator.cmod.xserver.errors.BadWindow;
import com.winlator.cmod.xserver.errors.XRequestError;
import com.winlator.cmod.xserver.events.PresentCompleteNotify;
import com.winlator.cmod.xserver.events.PresentConfigureNotify;
import com.winlator.cmod.xserver.events.PresentIdleNotify;

import java.io.IOException;
import java.util.HashMap;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

public class PresentExtension implements Extension, XResourceManager.OnResourceLifecycleListener, WindowManager.OnWindowModificationListener {
    public static final byte MAJOR_OPCODE = -103;
    private static final int FAKE_INTERVAL = 1000000 / 60;
    public enum Kind {PIXMAP, MSC_NOTIFY}
    public enum Mode {COPY, FLIP, SKIP}
    private final SparseArray<Event> events = new SparseArray<>();
    private SyncExtension syncExtension;
    private XServer xServer;
    private int presentCount;
    private long presentWindowStart = System.nanoTime();
    private final Object limiterLock = new Object();
    private HashMap<Integer, Long> limiterDeadlines;
    private PrecisionTimer limiterTimer;
    /** Frame smoothing (shortcut extra graphicsFramePacing=1): frames are shown on an even grid instead of when they arrive. */
    public static volatile boolean smoothing;
    private HashMap<Integer, Smooth> smooth;
    private PrecisionTimer smoothTimer;
    private float displayHz = 60f;
    private long displayHzReadNs;
    private HashMap<Integer, Pacing> pacing;
    private ScheduledThreadPoolExecutor pacingExecutor;
    private long pacedLogNs;

    private static abstract class ClientOpcodes {
        private static final byte QUERY_VERSION = 0;
        private static final byte PRESENT_PIXMAP = 1;
        private static final byte SELECT_INPUT = 3;
        private static final byte QUERY_CAPABILITIES = 4;
    }

    private static class Event {
        private Window window;
        private XClient client;
        private int id;
        private Bitmask mask;
    }
    
    public PresentExtension(XServer xserver) {
        this.xServer = xserver;
        this.xServer.windowManager.addOnResourceLifecycleListener(this);
        this.xServer.windowManager.addOnWindowModificationListener(this);
    }

    @Override
    public String getName() {
        return "Present";
    }

    @Override
    public byte getMajorOpcode() {
        return MAJOR_OPCODE;
    }

    @Override
    public byte getFirstErrorId() {
        return 0;
    }

    @Override
    public byte getFirstEventId() {
        return 0;
    }

    private void sendConfigureNotify(Window window, int pixmapFlags) {
        synchronized (events) {
            for (int i = 0; i < events.size(); i++) {
                Event event = events.valueAt(i);
                if (event.window == window && event.mask.isSet(PresentConfigureNotify.getEventMask())) {
                    event.client.sendEvent(new PresentConfigureNotify(event.id, window, pixmapFlags));
                }
            }
        }
    }

    private void sendIdleNotify(Window window, Pixmap pixmap, int serial, int idleFence) {
        if (idleFence != 0) syncExtension.setTriggered(idleFence);

        synchronized (events) {
            for (int i = 0; i < events.size(); i++) {
                Event event = events.valueAt(i);
                if (event.window == window && event.mask.isSet(PresentIdleNotify.getEventMask())) {
                    event.client.sendEvent(new PresentIdleNotify(event.id, window, pixmap, serial, idleFence));
                }
            }
        }
    }

    private void sendCompleteNotify(Window window, int serial, Kind kind, Mode mode, long ust, long msc) {
        synchronized (events) {
            for (int i = 0; i < events.size(); i++) {
                Event event = events.valueAt(i);
                if (event.window == window && event.mask.isSet(PresentCompleteNotify.getEventMask())) {
                    event.client.sendEvent(new PresentCompleteNotify(event.id, window, serial, kind, mode, ust, msc));
                }
            }
        }
    }

    private void scheduleIdleNotify(Window window, Pixmap pixmap, int serial,
                                    int idleFence, int targetFps) {
        final long frameDurationNs = 1_000_000_000L / targetFps;
        final long now = System.nanoTime();
        final long deadline;
        final PrecisionTimer timer;

        synchronized (limiterLock) {
            if (limiterDeadlines == null) limiterDeadlines = new HashMap<>();
            Long previous = limiterDeadlines.get(window.id);
            deadline = previous == null || previous < now
                    ? now + frameDurationNs : previous + frameDurationNs;
            limiterDeadlines.put(window.id, deadline);

            if (limiterTimer == null) limiterTimer = new PrecisionTimer("PresentFpsLimiter");
            timer = limiterTimer;
        }

        timer.schedule(() -> sendIdleNotify(window, pixmap, serial, idleFence), deadline);
    }

    private static void queryVersion(XClient client, XInputStream inputStream, XOutputStream outputStream) throws IOException, XRequestError {
        inputStream.skip(8);

        try (XStreamLock lock = outputStream.lock()) {
            outputStream.writeByte(RESPONSE_CODE_SUCCESS);
            outputStream.writeByte((byte)0);
            outputStream.writeShort(client.getSequenceNumber());
            outputStream.writeInt(0);
            outputStream.writeInt(1);
            outputStream.writeInt(2);
            outputStream.writePad(16);
        }
    }

    private static void queryCapabilities(XClient client, XInputStream inputStream, XOutputStream outputStream) throws IOException, XRequestError {
        inputStream.skip(4);

        try (XStreamLock lock = outputStream.lock()) {
            outputStream.writeByte(RESPONSE_CODE_SUCCESS);
            outputStream.writeByte((byte)0);
            outputStream.writeShort(client.getSequenceNumber());
            outputStream.writeInt(0);
            outputStream.writeInt(0);
            outputStream.writePad(20);
        }
    }

    private void presentPixmap(XClient client, XInputStream inputStream, XOutputStream outputStream) throws IOException, XRequestError {
        int windowId = inputStream.readInt();
        int pixmapId = inputStream.readInt();
        int serial = inputStream.readInt();
        inputStream.skip(8);
        short xOff = inputStream.readShort();
        short yOff = inputStream.readShort();
        inputStream.skip(8);
        int idleFence = inputStream.readInt();
        inputStream.skip(client.getRemainingRequestLength());

        final Window window = client.xServer.windowManager.getWindow(windowId);
        if (window == null) throw new BadWindow(windowId);

        com.winlator.cmod.linux.FramePipelineDiagnostics.received(windowId);
        com.winlator.cmod.perf.PerformanceSession.frame();
        if (com.winlator.cmod.xserver.XClientRequestHandler.stats) PresentPacing.record(System.nanoTime());
        final Pixmap pixmap = client.xServer.pixmapManager.getPixmap(pixmapId);
        if (pixmap == null) throw new BadPixmap(pixmapId);

        if (com.winlator.cmod.xserver.XClientRequestHandler.trace) {
            presentCount++;
            long now = System.nanoTime();
            if (now - presentWindowStart >= 1_000_000_000L) {
                Log.d("Present", presentCount + " presents in " + (now - presentWindowStart) / 1_000_000 + " ms");
                presentCount = 0;
                presentWindowStart = now;
            }
        }

        if (com.winlator.cmod.lsfg.LsfgManager.isGeneratingFrames()) {
            long now = System.nanoTime();
            long due = pacedPresentTime(window.id, now);
            if (due > now || pacingPending(window.id)) {
                long delay = due - now;
                if (delay > 1_000_000L && now - pacedLogNs > 1_000_000_000L) {
                    pacedLogNs = now;
                    Log.i("Present", "FG pace hold " + (delay / 1_000_000L) + " ms");
                }
                schedulePacedPresent(window, pixmap, serial, idleFence, delay);
                return;
            }
        }
        if (smoothing) {
            long now = System.nanoTime();
            long due = smoothDue(window.id, now);
            if (due - now > 200_000L || smoothPending(window.id)) {
                scheduleSmoothed(window, pixmap, serial, idleFence, due);
                return;
            }
        }
        applyPresent(window, pixmap, serial, idleFence);
    }

    private static class Smooth {
        private long lastArrivalNs;
        private long lastDueNs;
        private long emaNs;
        private int pending;
    }

    /** The refresh rate the panel is scanning out at, read once a second. */
    private float displayRefreshHz(long now) {
        if (now - displayHzReadNs > 1_000_000_000L) {
            displayHzReadNs = now;
            try {
                android.view.View view = (android.view.View) xServer.getXServerView();
                android.view.Display display = view != null ? view.getDisplay() : null;
                if (display != null) displayHz = Math.max(30f, display.getMode().getRefreshRate());
            }
            catch (RuntimeException ignored) { }
        }
        return displayHz;
    }

    /**
     * When a frame should be shown so that frames come out evenly spaced however they arrive. The grid is one frame period
     * apart: the frame limit's period when there is one, else the running mean of the arrival gaps, snapped to a whole
     * number of display refresh periods when it is within 8 % of one (a 59 FPS program on a 60 Hz panel then gets exactly
     * one frame per refresh, not a beat every 60 frames). A frame that arrives before its grid time waits for it (never
     * longer than one period, so a burst of two frames is spread out); one that arrives after it is shown at once and the
     * grid restarts from there. Costs the wait of the early frames, at most one period.
     */
    private long smoothDue(int windowId, long now) {
        synchronized (limiterLock) {
            if (smooth == null) smooth = new HashMap<>();
            Smooth state = smooth.get(windowId);
            if (state == null) smooth.put(windowId, state = new Smooth());
            long gap = state.lastArrivalNs == 0 ? 0 : now - state.lastArrivalNs;
            state.lastArrivalNs = now;
            if (gap == 0 || gap > 100_000_000L) {   // first frame, a pause, a loading screen: start again
                state.emaNs = 0;
                state.lastDueNs = state.pending > 0 ? Math.max(now, state.lastDueNs) : now;
                return state.lastDueNs;
            }
            state.emaNs = state.emaNs == 0 ? gap : state.emaNs + (gap - state.emaNs) / 16;
            long period = state.emaNs;
            int limit = xServer.getXServerView() != null ? xServer.getXServerView().getFpsLimit() : 0;
            if (limit > 0) period = 1_000_000_000L / Math.min(limit, 1000);
            long refresh = (long) (1e9 / displayRefreshHz(now));
            long whole = Math.round((double) period / refresh);
            if (whole >= 1 && Math.abs(period - whole * refresh) < whole * refresh * 0.08) period = whole * refresh;
            long due = state.lastDueNs + period;
            if (due < now) due = now;
            else if (due > now + period) due = now + period;
            // held back: the program could go faster than the grid, so let the mean fall a little
            if (limit <= 0 && due > now + 300_000L) state.emaNs -= state.emaNs / 512;
            state.lastDueNs = due;
            return due;
        }
    }

    private boolean smoothPending(int windowId) {
        synchronized (limiterLock) {
            Smooth state = smooth != null ? smooth.get(windowId) : null;
            return state != null && state.pending > 0;
        }
    }

    private void scheduleSmoothed(Window window, Pixmap pixmap, int serial, int idleFence, long dueNs) {
        final PrecisionTimer timer;
        synchronized (limiterLock) {
            smooth.get(window.id).pending++;
            if (smoothTimer == null) smoothTimer = new PrecisionTimer("PresentSmoothing");
            timer = smoothTimer;
        }
        timer.schedule(() -> {
            try (XLock lock = xServer.lock(XServer.Lockable.WINDOW_MANAGER, XServer.Lockable.PIXMAP_MANAGER)) {
                synchronized (limiterLock) {
                    smooth.get(window.id).pending--;
                }
                // the window or the pixmap went away while the present waited
                if (xServer.windowManager.getWindow(window.id) != window || xServer.pixmapManager.getPixmap(pixmap.id) != pixmap) return;
                applyPresent(window, pixmap, serial, idleFence);
            }
            catch (RuntimeException e) {
                Log.w("Present", "Smoothed present failed", e);
            }
        }, dueNs);
    }

    private static class Pacing {
        private long lastArrivalNs;
        private long lastApplyNs;
        private long intervalNs;
        private long lastShortNs;
        private long pairPeriodNs;
        private int pending;
    }

    /**
     * When frame generation is on, when a present should be shown. The layer hands the X server a generated frame and the
     * real one right after each other, and when the GPU is the limit both are finished at about the same time however the
     * layer spaces its present calls: shown as they arrive, each pair lands on adjacent display refreshes (8 ms, then
     * 25 ms at 30 FPS with 2x on a 120 Hz screen) and motion looks like the base frame rate. A present that comes sooner
     * than 80 % of the average interval after the previous one is held back to that point, never by more than one
     * interval, so the pair is shown evenly at the cost of that wait for the later frame. 80 % was the steadiest of 70 to
     * 110 % for BeamNG 0.34 on a RedMagic Astra 2 (2026-11-15; more than 100 % was clearly worse). A lifted build's
     * layer has already spent the start of the slot generating, so that pair arrives at about 8 ms then 25 ms and 80 %
     * of the mean only reaches 15 ms. That early frame is held to half the measured pair instead. The hold stays on
     * this thread: delaying the compositor keeps the game's buffer outstanding and the GPU falls off its clocks.
     */
    private long pacedPresentTime(int windowId, long now) {
        synchronized (limiterLock) {
            if (pacing == null) pacing = new HashMap<>();
            Pacing state = pacing.get(windowId);
            if (state == null) pacing.put(windowId, state = new Pacing());
            long interval = 0;
            if (state.lastArrivalNs != 0) {
                interval = now - state.lastArrivalNs;
                // a pause, a loading screen or a stall: start measuring again
                if (interval > 100_000_000L) {
                    state.intervalNs = 0;
                    state.lastShortNs = 0;
                    state.pairPeriodNs = 0;
                } else state.intervalNs = state.intervalNs == 0 ? interval : (state.intervalNs * 15 + interval) / 16;
            }
            // The Android layer's generated frame is not back-to-back: frame generation
            // already used the start of the slot, so the pair arrives about 8-17 ms then
            // 25-40 ms once the copy through X is in the path. 80 % of the mean only
            // stretches 8 ms to 15 ms. Half the measured pair is the even point. A
            // near-zero gap is the FEX case and stays on 80 %.
            if (state.lastShortNs >= 4_000_000L && state.lastShortNs < 18_000_000L
                    && interval > 16_000_000L && interval < 45_000_000L) {
                long period = state.lastShortNs + interval;
                if (period >= 20_000_000L && period <= 60_000_000L
                        && (state.pairPeriodNs == 0 || (period > state.pairPeriodNs / 2 && period < state.pairPeriodNs * 3 / 2)))
                    state.pairPeriodNs = state.pairPeriodNs == 0 ? period : (state.pairPeriodNs * 7 + period) / 8;
            }
            if (interval > 0 && interval <= 100_000_000L) state.lastShortNs = interval;
            state.lastArrivalNs = now;
            long due = now;
            if (state.intervalNs > 0)
                due = Math.max(now, Math.min(state.lastApplyNs + state.intervalNs * 4 / 5, now + state.intervalNs));
            if (interval >= 4_000_000L && interval < 18_000_000L && state.pairPeriodNs > 0) {
                long half = state.pairPeriodNs / 2;
                due = Math.max(due, Math.min(state.lastApplyNs + half, now + state.pairPeriodNs));
            }
            // presents are shown in the order they came
            if (state.pending > 0) due = Math.max(due, state.lastApplyNs);
            state.lastApplyNs = due;
            return due;
        }
    }

    private boolean pacingPending(int windowId) {
        synchronized (limiterLock) {
            Pacing state = pacing != null ? pacing.get(windowId) : null;
            return state != null && state.pending > 0;
        }
    }

    private void schedulePacedPresent(Window window, Pixmap pixmap, int serial, int idleFence, long delayNs) {
        final ScheduledThreadPoolExecutor executor;
        synchronized (limiterLock) {
            pacing.get(window.id).pending++;
            if (pacingExecutor == null) {
                pacingExecutor = new ScheduledThreadPoolExecutor(1, runnable -> {
                    Thread thread = new Thread(runnable, "PresentPacing");
                    thread.setDaemon(true);
                    return thread;
                });
            }
            executor = pacingExecutor;
        }
        executor.schedule(() -> {
            try (XLock lock = xServer.lock(XServer.Lockable.WINDOW_MANAGER, XServer.Lockable.PIXMAP_MANAGER)) {
                synchronized (limiterLock) {
                    pacing.get(window.id).pending--;
                }
                // the window or the pixmap went away while the present waited
                if (xServer.windowManager.getWindow(window.id) != window || xServer.pixmapManager.getPixmap(pixmap.id) != pixmap) return;
                applyPresent(window, pixmap, serial, idleFence);
            }
            catch (RuntimeException e) {
                Log.w("Present", "Paced present failed", e);
            }
        }, Math.max(0L, delayNs), TimeUnit.NANOSECONDS);
    }

    private void applyPresent(Window window, Pixmap pixmap, int serial, int idleFence) {
        int targetFps = xServer.getXServerView() != null
                ? xServer.getXServerView().getFpsLimit() : 0;
        if (targetFps > 1000) targetFps = 1000;

        if (targetFps <= 0) {
            long ust = System.nanoTime() / 1000;
            long msc = ust / FAKE_INTERVAL;

            pixmap.drawable.updateDirect();
            sendIdleNotify(window, pixmap, serial, idleFence);
            sendCompleteNotify(window, serial, Kind.PIXMAP, Mode.COPY, ust, msc);
            return;
        }

        long ust = System.nanoTime() / 1000;
        long msc = ust / (1_000_000L / targetFps);

        pixmap.drawable.updateDirect();
        sendCompleteNotify(window, serial, Kind.PIXMAP, Mode.COPY, ust, msc);
        scheduleIdleNotify(window, pixmap, serial, idleFence, targetFps);
    }

    private void selectInput(XClient client, XInputStream inputStream, XOutputStream outputStream) throws IOException, XRequestError {
        int eventId = inputStream.readInt();
        int windowId = inputStream.readInt();
        Bitmask mask = new Bitmask(inputStream.readInt());

        Window window = client.xServer.windowManager.getWindow(windowId);
        if (window == null) throw new BadWindow(windowId);

        synchronized (events) {
            Event event = events.get(eventId);
            if (event != null) {
                if (event.window != window || event.client != client) throw new BadMatch();

                if (!mask.isEmpty()) {
                    event.mask = mask;
                }
                else events.remove(eventId);
            }
            else {
                event = new Event();
                event.id = eventId;
                event.window = window;
                event.client = client;
                event.mask = mask;
                events.put(eventId, event);
            }
        }
    }
    
    
    @Override
    public void onUpdateWindowGeometry(Window window, boolean resized) {
        sendConfigureNotify(window, 0);
    }

    @Override
    public void onFreeResource(XResource resource) {
        if (resource instanceof Window) {
            Window window = (Window) resource;
            synchronized (limiterLock) {
                Pacing state = pacing != null ? pacing.get(window.id) : null;
                if (state != null && state.pending == 0) pacing.remove(window.id);
                Smooth smoothState = smooth != null ? smooth.get(window.id) : null;
                if (smoothState != null && smoothState.pending == 0) smooth.remove(window.id);
            }
            synchronized (events) {
                for (int i = events.size() - 1; i >= 0; i--) {
                    Event event = events.valueAt(i);
                    if (event.window == window) {
                        if (event.mask.isSet(PresentConfigureNotify.getEventMask())) {
                            event.client.sendEvent(new PresentConfigureNotify(
                                    event.id,
                                    window,
                                    PresentConfigureNotify.PIXMAP_FLAG_WINDOW_DESTROYED));
                        }
                        events.removeAt(i);
                    }
                }
            }
        }
    }

    @Override
    public void handleRequest(XClient client, XInputStream inputStream, XOutputStream outputStream) throws IOException, XRequestError {
        int opcode = client.getRequestData();
        if (syncExtension == null) syncExtension = client.xServer.getExtension(SyncExtension.MAJOR_OPCODE);

        switch (opcode) {
            case ClientOpcodes.QUERY_VERSION :
                queryVersion(client, inputStream, outputStream);
                break;
            case ClientOpcodes.PRESENT_PIXMAP:
                try (XLock lock = client.xServer.lock(XServer.Lockable.WINDOW_MANAGER, XServer.Lockable.PIXMAP_MANAGER)) {
                    presentPixmap(client, inputStream, outputStream);
                }
                break;
            case ClientOpcodes.SELECT_INPUT:
                try (XLock lock = client.xServer.lock(XServer.Lockable.WINDOW_MANAGER)) {
                    selectInput(client, inputStream, outputStream);
                }
                break;
            case ClientOpcodes.QUERY_CAPABILITIES:
                queryCapabilities(client, inputStream, outputStream);
                break;
            default:
                throw new BadImplementation();
        }
    }
}
