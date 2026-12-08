package com.winlator.cmod.linux;

import android.content.Context;
import android.util.Log;

import com.winlator.cmod.container.Container;
import com.winlator.cmod.lsfg.LsfgManager;

import java.io.File;
import java.lang.reflect.Field;
import java.util.Locale;

/**
 * TEMPORARY ORACLE (phase 2d): the host-renderer path of LsfgManager as it was on branch 0.3 (tip 2f782ec): useHostRenderer(true), then
 * prepareLaunch, which for the host renderer is armHostRenderer + writeConfig (+ logNotArmed, writeAtomic, baseFrameLimit and the file
 * names). The bodies are copied verbatim; the private static state of LsfgManager (activeMultiplier, activeFlow, presentCadenceListener) is
 * reached by reflection, and the private helpers are copied here. DELETE AT THE END OF PHASE 2, with the oracle test that uses it.
 */
public final class OldLsfgHostRendererOracle {
    private static final String TAG = "LsfgManager";
    private static final String CONFIG_FILE = ".config/lsfg-vk/conf.toml";
    private static final String PROCESS_ID = "winlator-lsfg";

    private OldLsfgHostRendererOracle() {}

    /** useHostRenderer(true); prepareLaunch(...) as the old L4/L5/L6 builders called them. */
    public static boolean useHostRendererAndPrepare(Context context, Container container) {
        LsfgManager.useHostRenderer(true);
        return armHostRenderer(context, container);
    }

    private static Object get(String name) {
        try {
            Field f = LsfgManager.class.getDeclaredField(name);
            f.setAccessible(true);
            return f.get(null);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    private static void set(String name, Object value) {
        try {
            Field f = LsfgManager.class.getDeclaredField(name);
            f.setAccessible(true);
            f.set(null, value);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    private static File configFile(Container container) {
        File home = container.isLinux() ? container.getLinuxHomeDir() : container.getRootDir();
        return new File(home, CONFIG_FILE);
    }

    private static File vsyncFile(Container container) {
        return new File(configFile(container).getParentFile(), "vsync.txt");
    }

    private static boolean armHostRenderer(Context context, Container container) {
        if (!LsfgManager.isArmed(context, container)) {
            logNotArmed(context, container);
            set("activeMultiplier", LsfgManager.MULTIPLIER_OFF);
            Runnable listener = (Runnable) get("presentCadenceListener");
            if (listener != null) listener.run();
            return false;
        }
        set("activeFlow", LsfgManager.getFlowScale(context, container));
        Log.i(TAG, String.format(Locale.US,
            "LSFG host compositor: multiplier=%d flowScale=%s",
            LsfgManager.getMultiplier(container), formatFlowScale(LsfgManager.getFlowScale(context, container))));
        return writeConfig(context, container, LsfgManager.getMultiplier(container));
    }

    private static void logNotArmed(Context context, Container container) {
        if (!LsfgManager.isLayerEnabled(container)) Log.i(TAG, "LSFG layer switched off; not loaded");
        else if (LsfgManager.getMultiplier(container) >= 2) Log.w(TAG, "LSFG multiplier set but no Lossless.dll imported; skipping");
    }

    private static boolean writeConfig(Context context, Container container, int multiplier) {
        StringBuilder toml = new StringBuilder();
        toml.append("version = 1\n\n");
        toml.append("[global]\n");
        toml.append("dll = ").append(tomlString(LsfgManager.getDllFile(context).getAbsolutePath())).append('\n');
        toml.append("no_fp16 = false\n\n");
        toml.append("[[game]]\n");
        toml.append("exe = ").append(tomlString(PROCESS_ID)).append('\n');
        toml.append("multiplier = ").append(Math.max(1, Math.min(4, multiplier))).append('\n');
        toml.append("flow_scale = ").append(formatFlowScale(LsfgManager.getFlowScale(context, container))).append('\n');
        toml.append("performance_mode = ").append(LsfgManager.isPerformanceMode(context, container)).append('\n');
        toml.append("hdr_mode = false\n");
        toml.append("fps_limit = ").append(baseFrameLimit(context, multiplier)).append('\n');
        toml.append("experimental_present_mode = ").append(tomlString(LsfgManager.getPresentMode(context, container))).append('\n');

        // Left by earlier versions; the layer would read its stale phase.
        vsyncFile(container).delete();
        if (!writeAtomic(configFile(container), toml.toString())) return false;
        set("activeFlow", LsfgManager.getFlowScale(context, container));
        set("activeMultiplier", multiplier);
        Runnable listener = (Runnable) get("presentCadenceListener");
        if (listener != null) listener.run();
        return true;
    }

    private static int baseFrameLimit(Context context, int multiplier) {
        if (multiplier < 2) return 0;
        float refreshRate = 60f;
        try {
            android.view.Display display = ((android.hardware.display.DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE))
                    .getDisplay(android.view.Display.DEFAULT_DISPLAY);
            if (display != null) {
                float modeRate = display.getMode() != null ? display.getMode().getRefreshRate() : 0f;
                if (modeRate > 1f) refreshRate = modeRate;
                else if (display.getRefreshRate() > 1f) refreshRate = display.getRefreshRate();
            }
        }
        catch (RuntimeException ignored) {}
        return Math.max(1, Math.round(refreshRate) / Math.min(4, multiplier));
    }

    private static boolean writeAtomic(File file, String text) {
        File parent = file.getParentFile();
        if (parent == null || (!parent.isDirectory() && !parent.mkdirs())) return false;
        File tmp = new File(parent, file.getName() + ".tmp");
        if (!com.winlator.cmod.core.FileUtils.writeString(tmp, text)) return false;
        com.winlator.cmod.core.FileUtils.chmod(tmp, 0644);
        if (!tmp.renameTo(file)) {
            tmp.delete();
            return false;
        }
        return true;
    }

    private static String tomlString(String value) {
        return '"' + value.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
    }

    private static String formatFlowScale(float value) {
        return String.format(Locale.US, "%.2f", Math.max(0.25f, Math.min(1.0f, value)));
    }
}
