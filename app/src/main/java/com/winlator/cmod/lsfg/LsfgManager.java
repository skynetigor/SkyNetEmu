package com.winlator.cmod.lsfg;

import android.content.Context;
import com.skynetemu.app.launch.linux.LsfgHostFacts;
import com.skynetemu.app.launch.linux.LsfgHostPlan;
import com.skynetemu.app.launch.linux.LsfgHostRenderer;
import android.net.Uri;
import android.util.Log;
import android.content.SharedPreferences;
import androidx.preference.PreferenceManager;

import com.winlator.cmod.container.Container;
import com.winlator.cmod.container.ContainerManager;
import com.winlator.cmod.core.EnvVars;
import com.winlator.cmod.core.FileUtils;
import com.winlator.cmod.xenvironment.ImageFs;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lossless Scaling frame generation (LSFG) through the lsfg-vk Vulkan layer.
 *
 * The layer binary ships in jniLibs and its manifest in assets. Both are installed once into
 * the imagefs. The user's Lossless.dll is a single app-wide component (see {@link #getDllFile}),
 * with app-wide defaults for flow scale, performance mode and present mode. A container only
 * stores its multiplier ("Off" by default) and optional overrides of those defaults; its
 * conf.toml lives in the container's home. The manifest is placed outside every directory the
 * Vulkan loader searches by default, so the layer only loads when {@link #prepareLaunch} adds it
 * through VK_ADD_IMPLICIT_LAYER_PATH.
 */
public final class LsfgManager {
    private static final String TAG = "LsfgManager";

    /** Legacy per-container switch, folded into the multiplier ("Off") by {@link #getMultiplier}. */
    private static final String EXTRA_ENABLED = "lsfgEnabled";
    public static final String EXTRA_MULTIPLIER = com.skynetemu.app.features.FrameGenerationFeature.EXTRA_MULTIPLIER;
    public static final String EXTRA_FLOW_SCALE = com.skynetemu.app.features.FrameGenerationFeature.EXTRA_FLOW_SCALE;
    public static final String EXTRA_PERFORMANCE_MODE = com.skynetemu.app.features.FrameGenerationFeature.EXTRA_PERFORMANCE_MODE;
    public static final String EXTRA_PRESENT_MODE = com.skynetemu.app.features.FrameGenerationFeature.EXTRA_PRESENT_MODE;
    /** "0" keeps the layer out of the game's Vulkan pipeline entirely; anything else loads it when Lossless.dll is imported. */
    public static final String EXTRA_LAYER = com.skynetemu.app.features.FrameGenerationFeature.EXTRA_LAYER;

    /** Frame generation off: the layer is not loaded at all. */
    public static final int MULTIPLIER_OFF = 0;
    public static final int DEFAULT_MULTIPLIER = MULTIPLIER_OFF;
    public static final float DEFAULT_FLOW_SCALE = 0.80f;
    private static final String PREF_FLOW_SCALE = com.skynetemu.app.features.FrameGenerationFeature.PREF_FLOW_SCALE;
    private static final String PREF_PERFORMANCE_MODE = com.skynetemu.app.features.FrameGenerationFeature.PREF_PERFORMANCE_MODE;
    private static final String PREF_PRESENT_MODE = com.skynetemu.app.features.FrameGenerationFeature.PREF_PRESENT_MODE;
    public static final String PRESENT_MODE_MAILBOX = com.skynetemu.app.features.FrameGenerationFeature.PRESENT_MODE_MAILBOX;
    public static final String PRESENT_MODE_FIFO = com.skynetemu.app.features.FrameGenerationFeature.PRESENT_MODE_FIFO;

    /** Bump whenever the bundled layer binary changes so existing installs are refreshed. */
    private static final String RUNTIME_VERSION = "lsfg-vk-android v1.0.4-android, display-clock present pacing";

    private static final String LAYER_LIBRARY = "liblsfg-vk-layer.so";
    private static final String LAYER_MANIFEST = "VkLayer_LS_frame_generation.json";
    private static final String ASSET_MANIFEST = "lsfg_vk/" + LAYER_MANIFEST;
    /** Relative to the imagefs root. Deliberately not a vulkan/implicit_layer.d search path. */
    private static final String LAYER_DIR = "usr/share/lsfg-vk/layer";
    private static final String VERSION_FILE = ".version";

    /** Relative to the container root, which is what $HOME points to inside the guest. */
    private static final String CONFIG_FILE = ".config/lsfg-vk/conf.toml";
    private static final String LEGACY_DLL_FILE = ".local/share/lsfg-vk/Lossless.dll";
    /** Under the app's files dir (not the imagefs) so it survives imagefs reinstalls. */
    private static final String GLOBAL_DLL_FILE = "lsfg-vk/Lossless.dll";

    /** Under Wine /proc/self/exe is the Wine loader, so the [[game]] profile matches this instead. */
    private static final String PROCESS_ID = "winlator-lsfg";

    /**
     * Linux containers: the layer is a glibc aarch64 build (tools/lsfg-linux), shipped as an asset and installed
     * under the app's files, which the proot session sees at the same path. Bump when the binary changes.
     */
    private static final String LINUX_RUNTIME_VERSION = "lsfg-vk-android v1.0.4-android, linux-arm64 glibc build 3 (single device, no null-instance entry point lookup)";
    private static final String LINUX_ASSET_LIBRARY = "lsfg_vk/linux-arm64/liblsfg-vk.so";
    private static final String LINUX_LAYER_DIR = "linux-lsfg/layer";

    /**
     * Where conf.toml (and vsync.txt, which the layer looks for beside it) live. The layer reads them by this
     * absolute path (LSFG_CONFIG). A Linux container's home is its linux-home folder, not the container root.
     */
    private static File configFile(Container container) {
        File home = container.isLinux() ? container.getLinuxHomeDir() : container.getRootDir();
        return new File(home, CONFIG_FILE);
    }

    /** The display's vsync phase and period for the layer's pacing; no longer written (see {@link #baseFrameLimit}). */
    private static File vsyncFile(Container container) {
        return new File(configFile(container).getParentFile(), "vsync.txt");
    }

    private LsfgManager() {}

    // ---- Global defaults ---------------------------------------------------

    private static SharedPreferences prefs(Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context);
    }

    public static float getDefaultFlowScale(Context context) {
        return clampFlowScale(prefs(context).getFloat(PREF_FLOW_SCALE, DEFAULT_FLOW_SCALE));
    }

    public static void setDefaultFlowScale(Context context, float flowScale) {
        prefs(context).edit().putFloat(PREF_FLOW_SCALE, clampFlowScale(flowScale)).apply();
    }

    public static boolean getDefaultPerformanceMode(Context context) {
        return prefs(context).getBoolean(PREF_PERFORMANCE_MODE, true);
    }

    public static void setDefaultPerformanceMode(Context context, boolean performanceMode) {
        prefs(context).edit().putBoolean(PREF_PERFORMANCE_MODE, performanceMode).apply();
    }

    /**
     * Mailbox by default: the layer already paces to vsync, and a FIFO queue underneath it
     * breaks the display cadence.
     */
    public static String getDefaultPresentMode(Context context) {
        return normalizePresentMode(prefs(context).getString(PREF_PRESENT_MODE, PRESENT_MODE_MAILBOX));
    }

    public static void setDefaultPresentMode(Context context, String presentMode) {
        prefs(context).edit().putString(PREF_PRESENT_MODE, normalizePresentMode(presentMode)).apply();
    }

    // ---- Container settings ------------------------------------------------

    // A shortcut may carry its own multiplier and flow scale; they apply to the session that was started from it
    // (set when it starts, cleared when it ends) and win over the container's.
    private static volatile Integer sessionMultiplier;
    private static volatile Float sessionFlowScale;
    private static volatile Boolean sessionLayer;
    private static volatile String sessionPresentMode;
    private static volatile Boolean sessionPerformance;

    /** @param multiplier the shortcut's multiplier, or null to follow the container; @param flowScale likewise */
    public static void beginSession(Integer multiplier, Float flowScale) {
        beginSession(multiplier, flowScale, null);
    }

    /** @param layer whether the shortcut loads the layer at all, or null to follow the container */
    public static void beginSession(Integer multiplier, Float flowScale, Boolean layer) {
        beginSession(multiplier, flowScale, layer, null, null);
    }

    /**
     * @param presentMode the shortcut's present mode, or null to follow the container
     * @param performance the shortcut's performance-model choice, or null to follow the container
     */
    public static void beginSession(Integer multiplier, Float flowScale, Boolean layer,
            String presentMode, Boolean performance) {
        sessionMultiplier = multiplier;
        sessionFlowScale = flowScale == null ? null : clampFlowScale(flowScale);
        sessionLayer = layer;
        sessionPresentMode = presentMode == null ? null : normalizePresentMode(presentMode);
        sessionPerformance = performance;
        activeMultiplier = MULTIPLIER_OFF;
    }

    public static void endSession() {
        sessionMultiplier = null;
        sessionFlowScale = null;
        sessionLayer = null;
        sessionPresentMode = null;
        sessionPerformance = null;
        activeMultiplier = MULTIPLIER_OFF;
        hostRenderer = false;
        Runnable listener = presentCadenceListener;
        if (listener != null) listener.run();
    }

    /** The multiplier last handed to the running game's layer: 0 or 1 when it generates no frames. */
    private static volatile int activeMultiplier = MULTIPLIER_OFF;
    private static volatile float activeFlow = 0.80f;
    private static volatile boolean hostRenderer = false;

    /** Linux frame generation runs in the host compositor. Windows keeps the guest layer. */
    public static void useHostRenderer(boolean enabled) {
        hostRenderer = enabled;
    }

    public static boolean isHostRenderer() {
        return hostRenderer;
    }

    public static float activeFlowScale() {
        return activeFlow;
    }

    public static File hostCacheFile(Context context) {
        return new File(context.getFilesDir(), "lsfg-native/shaders.cache");
    }

    /** Whether the running game's layer generates frames, so the X server should space out the presents (see PresentExtension). */
    public static boolean isGeneratingFrames() {
        return activeMultiplier >= 2;
    }

    /** Multiplier last handed to the running layer. Below 2, the layer is not generating frames. */
    public static int activeFrameMultiplier() {
        return activeMultiplier;
    }

    /** Whether the layer is loaded into the game (when Lossless.dll is imported): the session's choice, else the container's. */
    public static boolean isLayerEnabled(Container container) {
        Boolean session = sessionLayer;
        return session != null ? session : isContainerLayerEnabled(container);
    }

    public static boolean isContainerLayerEnabled(Container container) {
        return !"0".equals(container.getExtra(EXTRA_LAYER));
    }

    public static void setLayerEnabled(Container container, boolean enabled) {
        container.putExtra(EXTRA_LAYER, enabled ? null : "0");
        container.saveData();
    }

    /** 0 ({@link #MULTIPLIER_OFF}) or 2..4. There is no separate enable switch. */
    public static int getMultiplier(Container container) {
        Integer session = sessionMultiplier;
        if (session != null) return session < 2 ? MULTIPLIER_OFF : Math.min(4, session);
        migrateLegacySwitch(container);
        try {
            int value = Integer.parseInt(container.getExtra(EXTRA_MULTIPLIER, String.valueOf(DEFAULT_MULTIPLIER)));
            return value < 2 ? MULTIPLIER_OFF : Math.min(4, value);
        }
        catch (NumberFormatException e) {
            return DEFAULT_MULTIPLIER;
        }
    }

    public static void setMultiplier(Container container, int multiplier) {
        container.putExtra(EXTRA_ENABLED, null);
        container.putExtra(EXTRA_MULTIPLIER, String.valueOf(multiplier < 2 ? MULTIPLIER_OFF : Math.min(4, multiplier)));
        container.saveData();
    }

    /** The old per-container switch: switched off meant Off whatever the stored multiplier was. */
    private static void migrateLegacySwitch(Container container) {
        String legacy = container.getExtra(EXTRA_ENABLED, null);
        if (legacy == null) return;
        String multiplier = container.getExtra(EXTRA_MULTIPLIER, "2");
        container.putExtra(EXTRA_MULTIPLIER, parseBool(legacy) ? multiplier : String.valueOf(MULTIPLIER_OFF));
        container.putExtra(EXTRA_ENABLED, null);
        container.saveData();
    }

    /** Effective flow scale: the container's override, else the app-wide default. */
    public static float getFlowScale(Context context, Container container) {
        Float session = sessionFlowScale;
        if (session != null) return session;
        Float override = getFlowScaleOverride(container);
        return override != null ? override : getDefaultFlowScale(context);
    }

    /** @return the container's own flow scale, or null when it follows the default */
    public static Float getFlowScaleOverride(Container container) {
        try {
            String value = container.getExtra(EXTRA_FLOW_SCALE, null);
            return value == null ? null : clampFlowScale(Float.parseFloat(value));
        }
        catch (NumberFormatException e) {
            return null;
        }
    }

    /** @param flowScale null to follow the app-wide default */
    public static void setFlowScale(Container container, Float flowScale) {
        container.putExtra(EXTRA_FLOW_SCALE, flowScale == null ? null : formatFlowScale(flowScale));
        container.saveData();
    }

    public static boolean isPerformanceMode(Context context, Container container) {
        Boolean session = sessionPerformance;
        if (session != null) return session;
        Boolean override = getPerformanceModeOverride(container);
        return override != null ? override : getDefaultPerformanceMode(context);
    }

    public static Boolean getPerformanceModeOverride(Container container) {
        String value = container.getExtra(EXTRA_PERFORMANCE_MODE, null);
        return value == null ? null : parseBool(value);
    }

    /** @param performanceMode null to follow the app-wide default */
    public static void setPerformanceMode(Container container, Boolean performanceMode) {
        container.putExtra(EXTRA_PERFORMANCE_MODE, performanceMode == null ? null : (performanceMode ? "1" : "0"));
        container.saveData();
    }

    public static String getPresentMode(Context context, Container container) {
        String session = sessionPresentMode;
        if (session != null) return session;
        String override = getPresentModeOverride(container);
        return override != null ? override : getDefaultPresentMode(context);
    }

    public static String getPresentModeOverride(Container container) {
        String value = container.getExtra(EXTRA_PRESENT_MODE, null);
        return value == null ? null : normalizePresentMode(value);
    }

    /** @param presentMode null to follow the app-wide default */
    public static void setPresentMode(Container container, String presentMode) {
        container.putExtra(EXTRA_PRESENT_MODE, presentMode == null ? null : normalizePresentMode(presentMode));
        container.saveData();
    }

    // ---- Lossless.dll ------------------------------------------------------

    /** The single Lossless.dll shared by every container. */
    public static File getDllFile(Context context) {
        return new File(context.getFilesDir(), GLOBAL_DLL_FILE);
    }

    public static boolean hasDll(Context context) {
        File dll = getDllFile(context);
        return dll.isFile() && dll.length() > 0;
    }

    /**
     * The layer is loaded when a Lossless.dll was imported and the layer is not switched off, whatever the multiplier:
     * with "Off" it passes frames through, and the in-game sidebar can turn frame generation on, which cannot be done
     * once the game has started without the layer. Switched off, nothing of it is in the game's Vulkan pipeline.
     */
    public static boolean isArmed(Context context, Container container) {
        return hasDll(context) && isLayerEnabled(container);
    }

    /**
     * Copies the user's Lossless.dll into the app. The DLL is proprietary to Lossless Scaling, so
     * it is never bundled with the app.
     *
     * @return null on success, otherwise a message describing why the file was rejected
     */
    public static String importDll(Context context, Uri uri) {
        File target = getDllFile(context);
        File parent = target.getParentFile();
        if (parent == null || (!parent.isDirectory() && !parent.mkdirs())) return "Unable to create " + parent;

        File tmp = new File(parent, target.getName() + ".tmp");
        if (!FileUtils.copy(context, uri, tmp)) {
            tmp.delete();
            return "Unable to read the selected file";
        }
        if (!isPortableExecutable(tmp)) {
            tmp.delete();
            return "Not a Windows DLL — select Lossless.dll from your Lossless Scaling install";
        }
        if (!tmp.renameTo(target)) {
            tmp.delete();
            return "Unable to save Lossless.dll";
        }
        FileUtils.chmod(target, 0644);
        Log.i(TAG, "Imported Lossless.dll (" + target.length() + " bytes) into " + target);
        return null;
    }

    public static void removeDll(Context context) {
        File dll = getDllFile(context);
        if (dll.exists() && !dll.delete()) Log.w(TAG, "Unable to delete " + dll);
    }

    /**
     * Earlier versions kept one Lossless.dll per container. Moves the first one found into the
     * shared location (when none is imported yet) and deletes the per-container copies.
     * Blocking; call off the main thread.
     */
    public static void migrateLegacyDlls(Context context) {
        try {
            for (Container container : new ContainerManager(context).getContainers()) {
                File legacy = new File(container.getRootDir(), LEGACY_DLL_FILE);
                if (!legacy.isFile()) continue;
                if (!hasDll(context)) {
                    File target = getDllFile(context);
                    File parent = target.getParentFile();
                    if (parent != null && (parent.isDirectory() || parent.mkdirs())) {
                        FileUtils.copy(legacy, target);
                        if (target.length() == legacy.length()) {
                            FileUtils.chmod(target, 0644);
                            Log.i(TAG, "Moved Lossless.dll from " + legacy + " to " + target);
                        }
                        else target.delete();
                    }
                }
                if (hasDll(context)) legacy.delete();
            }
        }
        catch (RuntimeException e) {
            Log.w(TAG, "Unable to migrate per-container Lossless.dll files", e);
        }
    }

    private static boolean isPortableExecutable(File file) {
        try (InputStream in = new FileInputStream(file)) {
            byte[] header = new byte[2];
            return in.read(header) == 2 && header[0] == 'M' && header[1] == 'Z';
        }
        catch (IOException e) {
            return false;
        }
    }

    // ---- Launch ------------------------------------------------------------

    /**
     * Installs the layer, writes conf.toml and exposes the layer to the guest's Vulkan loader.
     * Does nothing when frame generation is not armed, leaving any user-set variables alone.
     *
     * @return true if the layer will be loaded
     */
    private static boolean armHostRenderer(Context context, Container container) {
        return applyHostRenderer(context, container, LsfgHostRenderer.plan(hostRendererFacts(context, container)));
    }

    /**
     * What arming the host compositor reads (the edge of {@link LsfgHostRenderer}). Reads only what the old code read in each case: with the layer
     * switched off nothing but the switch, and the multiplier only when the layer is enabled (reading it may migrate an old container setting).
     */
    public static LsfgHostFacts hostRendererFacts(Context context, Container container) {
        boolean armed = isArmed(context, container);
        boolean enabled = armed || isLayerEnabled(container);
        int multiplier = enabled ? getMultiplier(container) : 0;
        File config = configFile(container);
        if (!armed) return new LsfgHostFacts(false, enabled, multiplier, "", 0f, false, 0, "", PROCESS_ID, config.getPath());
        return new LsfgHostFacts(true, true, multiplier, getDllFile(context).getAbsolutePath(), getFlowScale(context, container),
                isPerformanceMode(context, container), baseFrameLimit(context, multiplier), getPresentMode(context, container), PROCESS_ID,
                config.getPath());
    }

    /**
     * Performs a {@link LsfgHostPlan} (the applier at the edge): log, then for an armed plan delete the stale vsync file, write the config
     * atomically and publish the multiplier and flow scale to the compositor; a plan that is not armed switches the compositor's multiplier off.
     */
    public static boolean applyHostRenderer(Context context, Container container, LsfgHostPlan plan) {
        if (!plan.getArmed()) {
            if ("i".equals(plan.getLogLevel())) Log.i(TAG, plan.getLogLine());
            else if ("w".equals(plan.getLogLevel())) Log.w(TAG, plan.getLogLine());
            activeMultiplier = MULTIPLIER_OFF;
            Runnable listener = presentCadenceListener;
            if (listener != null) listener.run();
            return false;
        }
        activeFlow = plan.getFlowScale();
        Log.i(TAG, plan.getLogLine());
        vsyncFile(container).delete();
        if (!writeAtomic(new File(plan.getConfigPath()), plan.getConfigToml())) return false;
        activeFlow = plan.getFlowScale();
        activeMultiplier = plan.getMultiplier();
        Runnable listener = presentCadenceListener;
        if (listener != null) listener.run();
        return true;
    }

    public static boolean prepareLaunch(Context context, ImageFs imageFs, Container container, EnvVars envVars) {
        if (hostRenderer) return armHostRenderer(context, container);
        if (!isArmed(context, container)) {
            logNotArmed(context, container);
            return false;
        }

        File layerDir = new File(imageFs.getRootDir(), LAYER_DIR);
        if (!ensureRuntimeInstalled(context, layerDir)) return false;
        if (!writeConfig(context, container, getMultiplier(container))) return false;

        envVars.put("LSFG_CONFIG", configFile(container).getAbsolutePath());
        envVars.put("LSFG_PROCESS", PROCESS_ID);

        String implicitPath = envVars.get("VK_ADD_IMPLICIT_LAYER_PATH");
        String layerPath = layerDir.getAbsolutePath();
        envVars.put("VK_ADD_IMPLICIT_LAYER_PATH", implicitPath.isEmpty() ? layerPath : implicitPath + ":" + layerPath);

        Log.i(TAG, String.format(Locale.US, "LSFG armed: multiplier=%d flowScale=%s performance=%b presentMode=%s",
                getMultiplier(container), formatFlowScale(getFlowScale(context, container)),
                isPerformanceMode(context, container), getPresentMode(context, container)));
        return true;
    }

    /**
     * Puts the present-pacing layer after the frame-generation layer. Native WSI presents straight to the
     * activity surface, so the X server never sees the pair. The loader calls implicit layers in path order;
     * the later path sees the generated present. The layer returns immediately and submits one image per vsync.
     * A shortcut that is not generating must not call this.
     */
    public static void armNativePresentPace(Context context, EnvVars env) {
        String library = new File(context.getApplicationInfo().nativeLibraryDir, "liblsfg_pace.so").getPath();
        if (!new File(library).isFile()) {
            Log.w(TAG, "Frame-pace layer is not in this build");
            return;
        }
        File dir = new File(context.getFilesDir(), "lsfg-pace");
        if (!dir.isDirectory() && !dir.mkdirs()) return;
        String manifest = "{\n"
                + "  \"file_format_version\": \"1.0.0\",\n"
                + "  \"layer\": {\n"
                + "    \"name\": \"VK_LAYER_SKY_fg_pace\",\n"
                + "    \"type\": \"GLOBAL\",\n"
                + "    \"api_version\": \"1.3.0\",\n"
                + "    \"library_path\": \"" + library + "\",\n"
                + "    \"implementation_version\": \"2\",\n"
                + "    \"description\": \"Present one generated frame per vsync without blocking the game\",\n"
                + "    \"functions\": {\n"
                + "      \"vkGetInstanceProcAddr\": \"vkGetInstanceProcAddr\",\n"
                + "      \"vkGetDeviceProcAddr\": \"vkGetDeviceProcAddr\"\n"
                + "    },\n"
                + "    \"disable_environment\": { \"DISABLE_SKY_FG_PACE\": \"1\" },\n"
                + "    \"enable_environment\": { \"SKY_FG_PACE\": \"1\" }\n"
                + "  }\n"
                + "}\n";
        if (!FileUtils.writeString(new File(dir, "VkLayer_SKY_fg_pace.json"), manifest)) return;
        String path = env.get("VK_ADD_IMPLICIT_LAYER_PATH");
        env.put("VK_ADD_IMPLICIT_LAYER_PATH", path == null || path.isEmpty() ? dir.getPath() : path + ":" + dir.getPath());
        env.put("SKY_FG_PACE", "1");
        /* The framegen layer tags its swapchain only when this is set. Without the tag the
           pacer must ignore the present, or CEF and the splash are delayed too. */
        env.put("SKY_FG_READY_FENCE", "1");
        Log.i(TAG, "Frame generation paces native presents from the vsync thread");
    }

    /**
     * The same as {@link #prepareLaunch} for a Linux container: installs the glibc build of the layer, writes
     * conf.toml and adds the layer and its settings to the session's environment.
     *
     * The layer is loaded by the guest's own (native) Vulkan loader, so it works under an emulated program too:
     * Box64 hands the program's Vulkan calls to that loader. It needs the dma-buf ("native") output to pay off:
     * each generated frame is one more Present, and with the CPU-copy output each of them is a copy on the CPU.
     *
     * @return true if the layer will be loaded
     */
    public static boolean prepareLinuxLaunch(Context context, Container container, Map<String, String> env) {
        if (hostRenderer) return armHostRenderer(context, container);
        if (!isArmed(context, container)) {
            logNotArmed(context, container);
            return false;
        }

        File layerDir = new File(context.getFilesDir(), LINUX_LAYER_DIR);
        if (!ensureLinuxRuntimeInstalled(context, layerDir)) return false;
        if (!writeConfig(context, container, getMultiplier(container))) return false;

        env.put("LSFG_CONFIG", configFile(container).getAbsolutePath());
        env.put("LSFG_PROCESS", PROCESS_ID);
        // Mesa's device-select layer (an implicit layer of the runtime, for machines with several GPUs) sits below
        // this one and crashes when the frame generation asks it for an entry point with a null instance, which is
        // how its Vulkan loader library is initialised. The phone has one GPU, so there is nothing to select.
        env.put("NODEVICE_SELECT", "1");
        String implicitPath = env.get("VK_ADD_IMPLICIT_LAYER_PATH");
        String layerPath = layerDir.getAbsolutePath();
        env.put("VK_ADD_IMPLICIT_LAYER_PATH", implicitPath == null || implicitPath.isEmpty() ? layerPath : implicitPath + ":" + layerPath);

        Log.i(TAG, String.format(Locale.US, "LSFG armed (Linux): multiplier=%d flowScale=%s performance=%b presentMode=%s",
                getMultiplier(container), formatFlowScale(getFlowScale(context, container)),
                isPerformanceMode(context, container), getPresentMode(context, container)));
        return true;
    }

    private static void logNotArmed(Context context, Container container) {
        if (!isLayerEnabled(container)) Log.i(TAG, "LSFG layer switched off; not loaded");
        else if (getMultiplier(container) >= 2) Log.w(TAG, "LSFG multiplier set but no Lossless.dll imported; skipping");
    }

    private static boolean ensureLinuxRuntimeInstalled(Context context, File layerDir) {
        File library = new File(layerDir, LAYER_LIBRARY);
        File manifest = new File(layerDir, LAYER_MANIFEST);
        File version = new File(layerDir, VERSION_FILE);

        if (library.isFile() && manifest.isFile() && version.isFile()
                && LINUX_RUNTIME_VERSION.equals(FileUtils.readString(version).trim())) {
            return true;
        }
        if (!layerDir.isDirectory() && !layerDir.mkdirs()) {
            Log.e(TAG, "Unable to create " + layerDir);
            return false;
        }

        File tmp = new File(layerDir, LAYER_LIBRARY + ".tmp");
        try (InputStream in = context.getAssets().open(LINUX_ASSET_LIBRARY);
             java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
        }
        catch (IOException e) {
            Log.e(TAG, "Unable to install the Linux layer from " + LINUX_ASSET_LIBRARY, e);
            tmp.delete();
            return false;
        }
        if (!tmp.renameTo(library)) {
            tmp.delete();
            return false;
        }
        FileUtils.chmod(library, 0755);

        String manifestText = FileUtils.readString(context, ASSET_MANIFEST);
        if (manifestText == null || manifestText.isEmpty()) {
            Log.e(TAG, "Unable to read asset " + ASSET_MANIFEST);
            return false;
        }
        manifestText = manifestText.replaceFirst("\"library_path\"\\s*:\\s*\"[^\"]*\"",
                "\"library_path\": \"" + library.getAbsolutePath() + "\"");
        if (!FileUtils.writeString(manifest, manifestText) || !FileUtils.writeString(version, LINUX_RUNTIME_VERSION)) {
            Log.e(TAG, "Unable to write the layer manifest");
            return false;
        }
        Log.i(TAG, "Installed " + LINUX_RUNTIME_VERSION + " into " + layerDir);
        return true;
    }

    private static boolean ensureRuntimeInstalled(Context context, File layerDir) {
        File library = new File(layerDir, LAYER_LIBRARY);
        File manifest = new File(layerDir, LAYER_MANIFEST);
        File version = new File(layerDir, VERSION_FILE);

        if (library.isFile() && manifest.isFile() && version.isFile()
                && RUNTIME_VERSION.equals(FileUtils.readString(version).trim())) {
            return true;
        }

        File source = new File(context.getApplicationInfo().nativeLibraryDir, LAYER_LIBRARY);
        if (!source.isFile()) {
            Log.e(TAG, "Bundled layer not found: " + source);
            return false;
        }
        if (!layerDir.isDirectory() && !layerDir.mkdirs()) {
            Log.e(TAG, "Unable to create " + layerDir);
            return false;
        }
        // FileUtils.copy reports success even when the copy throws, so verify the size instead.
        FileUtils.copy(source, library);
        if (library.length() != source.length()) {
            Log.e(TAG, "Unable to copy " + source + " to " + library);
            library.delete();
            return false;
        }
        FileUtils.chmod(library, 0755);

        String manifestText = FileUtils.readString(context, ASSET_MANIFEST);
        if (manifestText == null || manifestText.isEmpty()) {
            Log.e(TAG, "Unable to read asset " + ASSET_MANIFEST);
            return false;
        }
        manifestText = manifestText.replaceFirst("\"library_path\"\\s*:\\s*\"[^\"]*\"",
                "\"library_path\": \"" + library.getAbsolutePath() + "\"");
        if (!FileUtils.writeString(manifest, manifestText) || !FileUtils.writeString(version, RUNTIME_VERSION)) {
            Log.e(TAG, "Unable to write the layer manifest");
            return false;
        }
        Log.i(TAG, "Installed " + RUNTIME_VERSION + " into " + layerDir);
        return true;
    }

    /** The layer rereads conf.toml when its mtime changes, so it must never see a partial write. */
    /** @param multiplier written verbatim; 1 keeps the layer resident but passes frames through. */
    private static boolean writeConfig(Context context, Container container, int multiplier) {
        String toml = LsfgHostRenderer.toml(getDllFile(context).getAbsolutePath(), PROCESS_ID, multiplier, getFlowScale(context, container),
                isPerformanceMode(context, container), baseFrameLimit(context, multiplier), getPresentMode(context, container));

        // Left by earlier versions; the layer would read its stale phase.
        vsyncFile(container).delete();
        if (!writeAtomic(configFile(container), toml)) return false;
        activeFlow = getFlowScale(context, container);
        activeMultiplier = multiplier;
        Runnable listener = presentCadenceListener;
        if (listener != null) listener.run();
        return true;
    }

    /** The compositor asks this so it can stop quantizing presents while frames are being generated. */
    private static volatile Runnable presentCadenceListener;

    public static void setPresentCadenceListener(Runnable listener) {
        presentCadenceListener = listener;
        if (listener != null) listener.run();
    }

    /**
     * The layer's base frame cap (fps_limit): the display refresh divided by the multiplier, 0 (none) when frames pass
     * through. Without a cap the layer presents a generated frame and the real one right after each other, and only a
     * display already filled by them (base rate = refresh / multiplier) spaces them out: a game at 30 FPS with 2x on a
     * 120 Hz screen showed each pair on adjacent refreshes (8 ms, then 25 ms), so the counter said 60 and motion looked
     * like 30. With a cap the layer holds the real frame back by its share of the frame time. The output cannot exceed
     * the refresh rate anyway, so the cap costs nothing. vsync.txt must not exist alongside: the layer then snaps the
     * real frame to its vsync grid, and a game slower than the cap was uneven again (8 to 33 ms).
     */
    private static int baseFrameLimit(Context context, int multiplier) {
        if (multiplier < 2) return 0;
        float refreshRate = 60f;
        try {
            android.view.Display display = ((android.hardware.display.DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE))
                    .getDisplay(android.view.Display.DEFAULT_DISPLAY);
            // getRefreshRate() stays at 60 on a 120 Hz panel (RedMagic Astra 2). The mode is the
            // rate the layer must divide, or fps_limit is 30 and the real frame is held to the
            // wrong slot.
            if (display != null) {
                float modeRate = display.getMode() != null ? display.getMode().getRefreshRate() : 0f;
                if (modeRate > 1f) refreshRate = modeRate;
                else if (display.getRefreshRate() > 1f) refreshRate = display.getRefreshRate();
            }
        }
        catch (RuntimeException ignored) {}
        return Math.max(1, Math.round(refreshRate) / Math.min(4, multiplier));
    }

    /** In-game "off": layer stays loaded, frames pass through unmodified. */
    public static final int RUNTIME_OFF_MULTIPLIER = 1;

    private static final ExecutorService runtimeWriter = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "lsfg-runtime");
        thread.setDaemon(true);
        return thread;
    });

    /**
     * Rewrites conf.toml for the running container so the layer reloads live. Multiplier and flow
     * scale changes force a swapchain recreation inside the layer; the file write happens off the
     * UI thread. Persists the multiplier as the container's (Off as {@link #MULTIPLIER_OFF}, so a
     * relaunch starts the way the game was left) and the flow scale as its own override.
     */
    public static void applyRuntimeConfig(Context context, Container container, int multiplier, float flowScale) {
        applyRuntimeConfig(context, container, multiplier, flowScale, true);
    }

    /** @param persist false when the values belong to a shortcut: the caller saves them there, the container keeps its own */
    public static void applyRuntimeConfig(Context context, Container container, int multiplier, float flowScale, boolean persist) {
        final int m = Math.max(RUNTIME_OFF_MULTIPLIER, Math.min(4, multiplier));
        if (persist) {
            setFlowScale(container, flowScale);
            setMultiplier(container, m);
        } else {
            sessionMultiplier = m;
            sessionFlowScale = clampFlowScale(flowScale);
        }
        final Context appContext = context.getApplicationContext();
        runtimeWriter.execute(() -> writeConfig(appContext, container, m));
    }

    // ---- Helpers -----------------------------------------------------------

    private static boolean writeAtomic(File file, String text) {
        File parent = file.getParentFile();
        if (parent == null || (!parent.isDirectory() && !parent.mkdirs())) return false;
        File tmp = new File(parent, file.getName() + ".tmp");
        if (!FileUtils.writeString(tmp, text)) return false;
        FileUtils.chmod(tmp, 0644);
        if (!tmp.renameTo(file)) {
            tmp.delete();
            return false;
        }
        return true;
    }

    private static String tomlString(String value) {
        return '"' + value.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
    }

    private static float clampFlowScale(float value) {
        return Math.max(0.25f, Math.min(1.0f, value));
    }

    private static String formatFlowScale(float value) {
        return String.format(Locale.US, "%.2f", clampFlowScale(value));
    }

    private static String normalizePresentMode(String value) {
        return PRESENT_MODE_FIFO.equals(value) ? PRESENT_MODE_FIFO : PRESENT_MODE_MAILBOX;
    }

    private static boolean parseBool(String value) {
        return "1".equals(value) || "true".equalsIgnoreCase(value);
    }
}
