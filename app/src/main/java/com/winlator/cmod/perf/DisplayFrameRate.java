package com.winlator.cmod.perf;

import android.app.Activity;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Display;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.WindowManager;

import java.util.ArrayList;
import java.util.function.IntConsumer;

public final class DisplayFrameRate implements SurfaceHolder.Callback, DisplayManager.DisplayListener {
    private static final String TAG = "DisplayFrameRate";
    /** {@link #setFixedSourceRate}: vote for the panel rate itself instead of a lower source rate. */
    public static final int PANEL_RATE = -1;
    /**
     * RedMagic puts a game back to 60 Hz 1.5 s after its screen opens and again whenever the window gets focus.
     * Ask again during this time only, so that a rate picked by hand later is left alone.
     */
    private static final long ASK_WINDOW_MS = 5000;
    private static final long ASK_RECHECK_MS = 2500;
    private final SurfaceView view;
    private final Activity activity;
    private final DisplayManager manager;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private float originalRate;
    private int originalMode;
    private int cap;
    private int fixedSourceRate;
    private boolean active = true;
    private boolean attached;
    private boolean policyCaptured;
    private Surface lastSurface;
    private int lastCap = -1;
    private int lastCompatibility = -1;
    private float lastObserved;
    private int lastStrategy = -1;
    private long askUntil;
    private int reportedRate;
    private final IntConsumer onPanelRate;
    private final Runnable recheck = this::apply;

    /** @param onPanelRate called on the main thread with the panel's refresh rate each time it changes */
    public DisplayFrameRate(SurfaceView view, Activity activity, IntConsumer onPanelRate) {
        this.onPanelRate = onPanelRate;
        this.view = view;
        this.activity = activity;
        manager = activity.getSystemService(DisplayManager.class);
        view.getHolder().addCallback(this);
    }

    public void attach() {
        if (attached) return;
        attached = true;
        if (!policyCaptured) {
            WindowManager.LayoutParams params = activity.getWindow().getAttributes();
            originalRate = params.preferredRefreshRate;
            originalMode = params.preferredDisplayModeId;
            policyCaptured = true;
        }
        if (manager != null) manager.registerDisplayListener(this, handler);
        apply();
    }

    public void detach() {
        if (!attached) return;
        boolean wasActive = active;
        active = false;
        apply();
        active = wasActive;
        handler.removeCallbacks(recheck);
        if (manager != null) manager.unregisterDisplayListener(this);
        attached = false;
    }

    public void setCap(int value) {
        handler.post(() -> { cap = value; apply(); });
    }

    /**
     * Frame generation: hold each frame for a fixed number of display refreshes, at {@code value} frames per second or
     * {@link #PANEL_RATE}, and keep the panel fast enough to show the extra frames. 0 when nothing is generated.
     */
    public void setFixedSourceRate(int value) {
        handler.post(() -> {
            if (fixedSourceRate == value) return;
            boolean started = fixedSourceRate == 0;
            fixedSourceRate = value;
            lastCap = -1;
            if (started) askForPanelRate(); else apply();
        });
    }

    /** The window got focus: some systems choose their own rate for a game again at this moment. */
    public void onWindowFocused() {
        handler.post(this::askForPanelRate);
    }

    private void askForPanelRate() {
        askUntil = SystemClock.uptimeMillis() + ASK_WINDOW_MS;
        handler.removeCallbacks(recheck);
        if (active && fixedSourceRate != 0) handler.postDelayed(recheck, ASK_RECHECK_MS);
        apply();
    }

    public void setActive(boolean value) {
        handler.post(() -> { active = value; askForPanelRate(); });
    }

    private void apply() {
        if (!attached) return;
        Display display = view.getDisplay();
        if (display == null) return;
        Display.Mode current = display.getMode();
        ArrayList<Float> available = new ArrayList<>();
        for (Display.Mode mode : display.getSupportedModes()) {
            if (mode.getPhysicalWidth() == current.getPhysicalWidth()
                    && mode.getPhysicalHeight() == current.getPhysicalHeight())
                available.add(mode.getRefreshRate());
        }
        float[] rates = new float[available.size()];
        for (int i = 0; i < rates.length; i++) rates[i] = available.get(i);
        int contentCap = active ? cap : 0;
        boolean generating = active && fixedSourceRate != 0;
        // The mode is the rate being scanned out; getRefreshRate() can be the window's own preference.
        float observed = current.getRefreshRate();
        float wanted = generating ? RefreshRatePolicy.forGeneration(rates, observed) : 0f;
        int surfaceRate = !generating ? contentCap
                : fixedSourceRate == PANEL_RATE ? Math.round(wanted) : fixedSourceRate;
        int compatibility = generating
                ? Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE
                : Surface.FRAME_RATE_COMPATIBILITY_DEFAULT;
        float selected = contentCap > 0 ? RefreshRatePolicy.choose(rates, contentCap) : 0;
        float panelRate = 0f;
        for (float rate : rates) if (rate > panelRate) panelRate = rate;
        WindowManager.LayoutParams params = activity.getWindow().getAttributes();
        float requested;
        int requestedMode;
        if (!active) {
            requested = 0f;
            requestedMode = 0;
        } else if (generating) {
            requested = panelRate > 1f ? panelRate : originalRate;
            requestedMode = 0;
        } else if (contentCap > 0) {
            requested = selected;
            requestedMode = 0;
        } else {
            requested = originalRate;
            requestedMode = originalMode;
        }
        if (params.preferredRefreshRate != requested || params.preferredDisplayModeId != requestedMode) {
            params.preferredRefreshRate = requested;
            params.preferredDisplayModeId = requestedMode;
            activity.getWindow().setAttributes(params);
        }
        Surface surface = view.getHolder().getSurface();
        if (observed != lastObserved) {
            lastObserved = observed;
            Log.i(TAG, "display=" + display.getDisplayId() + " cap=" + contentCap
                    + " requestedHz=" + requested + " observedHz=" + observed);
        }
        int panel = Math.round(observed);
        if (panel != reportedRate) {
            reportedRate = panel;
            onPanelRate.accept(panel);
        }
        if (surface.isValid() && generating && observed + 1f < wanted && SystemClock.uptimeMillis() < askUntil) {
            // RedMagic takes this call as the game's own choice of panel rate, and only with CHANGE_FRAME_RATE_ALWAYS.
            Log.i(TAG, "frame generation asks for " + Math.round(wanted) + " Hz, the panel is at " + observed);
            vote(surface, Math.round(wanted), compatibility, true);
            lastCap = -1;
        }
        // A source rate below the panel's must not be taken as a wish for a slower panel.
        boolean always = generating && fixedSourceRate == PANEL_RATE && observed + 1f >= wanted;
        int strategy = always ? 1 : 0;
        if (surface != lastSurface || surfaceRate != lastCap || compatibility != lastCompatibility
                || strategy != lastStrategy) {
            if (surface.isValid() && !vote(surface, surfaceRate, compatibility, always)) return;
            lastSurface = surface.isValid() ? surface : null;
            lastCap = surface.isValid() ? surfaceRate : -1;
            lastCompatibility = surface.isValid() ? compatibility : -1;
            lastStrategy = surface.isValid() ? strategy : -1;
            Log.i(TAG, "backend=" + view.getClass().getSimpleName() + " cap=" + surfaceRate
                    + " fixed=" + generating + " requestedHz=" + requested + " observedHz=" + observed);
        }
    }

    private static boolean vote(Surface surface, int rate, int compatibility, boolean always) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return true;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                surface.setFrameRate(rate, compatibility, always
                        ? Surface.CHANGE_FRAME_RATE_ALWAYS : Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS);
            else surface.setFrameRate(rate, compatibility);
            return true;
        } catch (IllegalArgumentException | IllegalStateException e) {
            Log.w(TAG, "Surface frame-rate request failed: cap=" + rate, e);
            return false;
        }
    }

    @Override public void surfaceCreated(SurfaceHolder holder) { lastSurface = null; askForPanelRate(); }
    @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) { apply(); }
    @Override public void surfaceDestroyed(SurfaceHolder holder) { lastSurface = null; lastCap = -1; lastCompatibility = -1; }
    @Override public void onDisplayAdded(int id) {}
    @Override public void onDisplayRemoved(int id) {}
    @Override public void onDisplayChanged(int id) {
        Display display = view.getDisplay();
        if (display != null && display.getDisplayId() == id) apply();
    }
}
