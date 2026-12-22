package com.winlator.cmod.lsfg;

import android.content.Context;
import com.skynetemu.app.launch.linux.LsfgHostFacts;
import com.skynetemu.app.launch.linux.LsfgHostPlan;
import com.skynetemu.app.launch.linux.LsfgHostRenderer;
import android.net.Uri;
import android.util.Log;

import com.winlator.cmod.container.Container;
import com.winlator.cmod.core.EnvVars;
import com.winlator.cmod.core.FileUtils;
import com.winlator.cmod.xenvironment.ImageFs;

import java.io.File;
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
 *
 * This class is the stable entry point (Java callers use it unchanged) and holds the launch flow and the compositor-facing state.
 * The work is split into Kotlin helpers it delegates to: {@code LsfgSettings} (defaults, container and session resolution),
 * {@code LsfgDll} (Lossless.dll), {@code LsfgConfigWriter} (conf.toml paths, atomic write, fps_limit) and {@code LsfgLayerLocator}
 * (layer install). {@code FrameGenerationFeatures} is the plugin face of the same behaviour.
 */
public final class LsfgManager {
    private static final String TAG = "LsfgManager";

    public static final String EXTRA_MULTIPLIER = com.skynetemu.app.features.FrameGenerationFeature.EXTRA_MULTIPLIER;
    public static final String EXTRA_FLOW_SCALE = com.skynetemu.app.features.FrameGenerationFeature.EXTRA_FLOW_SCALE;
    public static final String EXTRA_PERFORMANCE_MODE = com.skynetemu.app.features.FrameGenerationFeature.EXTRA_PERFORMANCE_MODE;
    public static final String EXTRA_PRESENT_MODE = com.skynetemu.app.features.FrameGenerationFeature.EXTRA_PRESENT_MODE;
    /** "lsfg" (default, also when absent) or "zerofg": see {@code FrameGenerationFeature.EXTRA_ENGINE}. */
    public static final String EXTRA_ENGINE = com.skynetemu.app.features.FrameGenerationFeature.EXTRA_ENGINE;
    public static final String ENGINE_LSFG = com.skynetemu.app.features.FrameGenerationFeature.ENGINE_LSFG;
    public static final String ENGINE_ZEROFG = com.skynetemu.app.features.FrameGenerationFeature.ENGINE_ZEROFG;
    /** "0" keeps the layer out of the game's Vulkan pipeline entirely; anything else loads it when Lossless.dll is imported. */
    public static final String EXTRA_LAYER = com.skynetemu.app.features.FrameGenerationFeature.EXTRA_LAYER;

    /** Frame generation off: the layer is not loaded at all. */
    public static final int MULTIPLIER_OFF = LsfgSettings.MULTIPLIER_OFF;
    public static final int DEFAULT_MULTIPLIER = LsfgSettings.DEFAULT_MULTIPLIER;
    public static final float DEFAULT_FLOW_SCALE = LsfgSettings.DEFAULT_FLOW_SCALE;
    public static final String PRESENT_MODE_MAILBOX = com.skynetemu.app.features.FrameGenerationFeature.PRESENT_MODE_MAILBOX;
    public static final String PRESENT_MODE_FIFO = com.skynetemu.app.features.FrameGenerationFeature.PRESENT_MODE_FIFO;

    private static final String PROCESS_ID = LsfgConfigWriter.PROCESS_ID;

    private LsfgManager() {}

    // ---- Settings (resolved by LsfgSettings) -------------------------------

    public static float getDefaultFlowScale(Context context) { return LsfgSettings.INSTANCE.getDefaultFlowScale(context); }

    public static void setDefaultFlowScale(Context context, float flowScale) { LsfgSettings.INSTANCE.setDefaultFlowScale(context, flowScale); }

    public static boolean getDefaultPerformanceMode(Context context) { return LsfgSettings.INSTANCE.getDefaultPerformanceMode(context); }

    public static void setDefaultPerformanceMode(Context context, boolean performanceMode) {
        LsfgSettings.INSTANCE.setDefaultPerformanceMode(context, performanceMode);
    }

    /** Mailbox by default: the layer already paces to vsync, and a FIFO queue underneath it breaks the display cadence. */
    public static String getDefaultPresentMode(Context context) { return LsfgSettings.INSTANCE.getDefaultPresentMode(context); }

    public static void setDefaultPresentMode(Context context, String presentMode) { LsfgSettings.INSTANCE.setDefaultPresentMode(context, presentMode); }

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
        beginSession(multiplier, flowScale, layer, presentMode, performance, null);
    }

    /** @param engine the shortcut's engine ("lsfg" or "zerofg"), or null to follow the container */
    public static void beginSession(Integer multiplier, Float flowScale, Boolean layer,
            String presentMode, Boolean performance, String engine) {
        LsfgSettings.INSTANCE.beginSession(multiplier, flowScale, layer, presentMode, performance, engine);
        activeMultiplier = MULTIPLIER_OFF;
        activeEngine = ENGINE_LSFG;
    }

    public static void endSession() {
        LsfgSettings.INSTANCE.endSession();
        activeMultiplier = MULTIPLIER_OFF;
        activeEngine = ENGINE_LSFG;
        hostRenderer = false;
        Runnable listener = presentCadenceListener;
        if (listener != null) listener.run();
    }

    /** The multiplier last handed to the running game's layer: 0 or 1 when it generates no frames. */
    private static volatile int activeMultiplier = MULTIPLIER_OFF;
    private static volatile float activeFlow = 0.80f;
    private static volatile boolean hostRenderer = false;
    /** The engine last handed to the host compositor ("lsfg" or "zerofg"). */
    private static volatile String activeEngine = ENGINE_LSFG;

    /** The engine id of {@link #activeEngine}, as the renderer takes it: 0 Lossless Scaling (LSFG), 1 ZeroFG. */
    public static int activeEngineId() {
        return ENGINE_ZEROFG.equals(activeEngine) ? 1 : 0;
    }

    public static String activeEngine() {
        return activeEngine;
    }

    /** The engine of this container's session: the shortcut's, else the container's, else "lsfg" (also for every Windows container). */
    public static String getEngine(Container container) { return LsfgSettings.INSTANCE.getEngine(container); }

    public static String getContainerEngine(Container container) { return LsfgSettings.INSTANCE.getContainerEngine(container); }

    public static void setEngine(Container container, String engine) { LsfgSettings.INSTANCE.setEngine(container, engine); }

    /** A Windows ARM64 native container or shortcut: ZeroFG is its only engine (the Lossless Scaling guest layer is x64). */
    public static boolean isNativeArm64(Container container) { return LsfgSettings.INSTANCE.isNativeArm64(container); }

    /** The engine a new shortcut or container starts with: "lsfg" when Lossless.dll is imported, else "zerofg". */
    public static String defaultEngineForNew(Context context) { return LsfgSettings.INSTANCE.defaultEngineForNew(context); }

    /**
     * The frame generation settings a new shortcut starts with, each as a value of its own (a Linux and a Windows shortcut alike): the
     * container's settings, and its engine, or for a container without one the default decided now (LSFG with a Lossless.dll, else ZeroFG;
     * ZeroFG for a Windows ARM64 native program). The container may change later; the shortcut keeps running the way it does today.
     */
    public static java.util.Map<String, String> shortcutDefaults(Context context, Container container) {
        java.util.Map<String, String> values = new java.util.LinkedHashMap<>();
        values.put(EXTRA_MULTIPLIER, String.valueOf(getMultiplier(container)));
        values.put(EXTRA_LAYER, isContainerLayerEnabled(container) ? "1" : "0");
        values.put(EXTRA_PERFORMANCE_MODE, isPerformanceMode(context, container) ? "1" : "0");
        values.put(EXTRA_PRESENT_MODE, getPresentMode(context, container));
        values.put(EXTRA_ENGINE,
                isNativeArm64(container) || !container.getExtra(EXTRA_ENGINE).isEmpty()
                        ? getContainerEngine(container) : defaultEngineForNew(context));
        values.put(EXTRA_FLOW_SCALE, String.format(java.util.Locale.US, "%.2f", getFlowScale(context, container)));
        return values;
    }

    /** LSFG needs the imported Lossless.dll; ZeroFG is built in. */
    public static boolean isEngineAvailable(Context context, String engine) { return LsfgSettings.INSTANCE.isEngineAvailable(context, engine); }

    /**
     * Whether a Windows session generates its frames in the app's Vulkan renderer (ZeroFG, nothing in the game) instead of the Lossless Scaling
     * guest layer. It needs the Vulkan renderer: with the GLES one ({@code glesOutput}: DisplayX, or the "native" EGL output) nothing would
     * generate frames. Linux always generates in the renderer.
     */
    public static boolean usesHostEngineOnWindows(Container container, boolean glesOutput) {
        return container != null && LsfgSettings.runsInRenderer(getEngine(container), glesOutput);
    }

    /** Linux frame generation, and ZeroFG on Windows, run in the host compositor. A Windows game with LSFG keeps the guest layer. */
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
    public static boolean isLayerEnabled(Container container) { return LsfgSettings.INSTANCE.isLayerEnabled(container); }

    public static boolean isContainerLayerEnabled(Container container) { return LsfgSettings.INSTANCE.isContainerLayerEnabled(container); }

    public static void setLayerEnabled(Container container, boolean enabled) { LsfgSettings.INSTANCE.setLayerEnabled(container, enabled); }

    /** 0 ({@link #MULTIPLIER_OFF}) or 2..4. There is no separate enable switch. */
    public static int getMultiplier(Container container) { return LsfgSettings.INSTANCE.getMultiplier(container); }

    public static void setMultiplier(Container container, int multiplier) { LsfgSettings.INSTANCE.setMultiplier(container, multiplier); }

    /** Effective flow scale: the session's, else the container's override, else the app-wide default. */
    public static float getFlowScale(Context context, Container container) { return LsfgSettings.INSTANCE.getFlowScale(context, container); }

    /** @return the container's own flow scale, or null when it follows the default */
    public static Float getFlowScaleOverride(Container container) { return LsfgSettings.INSTANCE.getFlowScaleOverride(container); }

    /** @param flowScale null to follow the app-wide default */
    public static void setFlowScale(Container container, Float flowScale) { LsfgSettings.INSTANCE.setFlowScale(container, flowScale); }

    public static boolean isPerformanceMode(Context context, Container container) { return LsfgSettings.INSTANCE.isPerformanceMode(context, container); }

    public static Boolean getPerformanceModeOverride(Container container) { return LsfgSettings.INSTANCE.getPerformanceModeOverride(container); }

    /** @param performanceMode null to follow the app-wide default */
    public static void setPerformanceMode(Container container, Boolean performanceMode) {
        LsfgSettings.INSTANCE.setPerformanceMode(container, performanceMode);
    }

    public static String getPresentMode(Context context, Container container) { return LsfgSettings.INSTANCE.getPresentMode(context, container); }

    public static String getPresentModeOverride(Container container) { return LsfgSettings.INSTANCE.getPresentModeOverride(container); }

    /** @param presentMode null to follow the app-wide default */
    public static void setPresentMode(Container container, String presentMode) { LsfgSettings.INSTANCE.setPresentMode(container, presentMode); }

    // ---- Lossless.dll (LsfgDll) --------------------------------------------

    /** The single Lossless.dll shared by every container. */
    public static File getDllFile(Context context) { return LsfgDll.INSTANCE.file(context); }

    public static boolean hasDll(Context context) { return LsfgDll.INSTANCE.has(context); }

    /**
     * Frame generation is armed when "Load frame generation" is on and the engine is available (LSFG needs an imported Lossless.dll),
     * whatever the multiplier: with "Off" it passes frames through, and the in-game sidebar can turn frame generation on, which cannot
     * be done once the game has started without it. Switched off, nothing of it is in the pipeline, with any engine.
     */
    public static boolean isArmed(Context context, Container container) {
        // "Load frame generation" off leaves it out of the pipeline whatever the engine (ZeroFG included, though it loads no layer).
        if (!isLayerEnabled(container)) return false;
        return isEngineAvailable(context, getEngine(container));
    }

    /**
     * Copies the user's Lossless.dll into the app. The DLL is proprietary to Lossless Scaling, so
     * it is never bundled with the app.
     *
     * @return null on success, otherwise a message describing why the file was rejected
     */
    public static String importDll(Context context, Uri uri) { return LsfgDll.INSTANCE.importFile(context, uri); }

    public static void removeDll(Context context) { LsfgDll.INSTANCE.remove(context); }

    /**
     * Earlier versions kept one Lossless.dll per container. Moves the first one found into the
     * shared location (when none is imported yet) and deletes the per-container copies.
     * Blocking; call off the main thread.
     */
    public static void migrateLegacyDlls(Context context) { LsfgDll.INSTANCE.migrateLegacy(context); }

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
        File config = LsfgConfigWriter.INSTANCE.configFile(container);
        String engine = getEngine(container);
        if (ENGINE_ZEROFG.equals(engine)) {
            // ZeroFG needs no Lossless.dll and no conf.toml; the flow scale and performance model are LSFG's.
            return new LsfgHostFacts(armed, enabled, multiplier, "", 0f, false, 0, getPresentMode(context, container), PROCESS_ID, config.getPath(), ENGINE_ZEROFG);
        }
        if (!armed) return new LsfgHostFacts(false, enabled, multiplier, "", 0f, false, 0, "", PROCESS_ID, config.getPath());
        return new LsfgHostFacts(true, true, multiplier, getDllFile(context).getAbsolutePath(), getFlowScale(context, container),
                isPerformanceMode(context, container), LsfgConfigWriter.INSTANCE.baseFrameLimit(context, multiplier), getPresentMode(context, container), PROCESS_ID,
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
        if (ENGINE_ZEROFG.equals(plan.getEngine())) {
            Log.i(TAG, plan.getLogLine());
            activeEngine = ENGINE_ZEROFG;
            activeMultiplier = plan.getMultiplier();
            Runnable zeroListener = presentCadenceListener;
            if (zeroListener != null) zeroListener.run();
            return true;
        }
        activeEngine = ENGINE_LSFG;
        activeFlow = plan.getFlowScale();
        Log.i(TAG, plan.getLogLine());
        LsfgConfigWriter.INSTANCE.vsyncFile(container).delete();
        if (!LsfgConfigWriter.INSTANCE.writeAtomic(new File(plan.getConfigPath()), plan.getConfigToml())) return false;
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

        File layerDir = LsfgLayerLocator.INSTANCE.layerDir(imageFs.getRootDir());
        if (!LsfgLayerLocator.INSTANCE.ensureRuntimeInstalled(context, layerDir)) return false;
        if (!writeConfig(context, container, getMultiplier(container))) return false;

        envVars.put("LSFG_CONFIG", LsfgConfigWriter.INSTANCE.configFile(container).getAbsolutePath());
        envVars.put("LSFG_PROCESS", PROCESS_ID);

        String implicitPath = envVars.get("VK_ADD_IMPLICIT_LAYER_PATH");
        String layerPath = layerDir.getAbsolutePath();
        envVars.put("VK_ADD_IMPLICIT_LAYER_PATH", implicitPath.isEmpty() ? layerPath : implicitPath + ":" + layerPath);

        Log.i(TAG, String.format(Locale.US, "LSFG armed: multiplier=%d flowScale=%s performance=%b presentMode=%s",
                getMultiplier(container), LsfgSettings.INSTANCE.formatFlowScale(getFlowScale(context, container)),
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

        File layerDir = LsfgLayerLocator.INSTANCE.linuxLayerDir(context);
        if (!LsfgLayerLocator.INSTANCE.ensureLinuxRuntimeInstalled(context, layerDir)) return false;
        if (!writeConfig(context, container, getMultiplier(container))) return false;

        env.put("LSFG_CONFIG", LsfgConfigWriter.INSTANCE.configFile(container).getAbsolutePath());
        env.put("LSFG_PROCESS", PROCESS_ID);
        // Mesa's device-select layer (an implicit layer of the runtime, for machines with several GPUs) sits below
        // this one and crashes when the frame generation asks it for an entry point with a null instance, which is
        // how its Vulkan loader library is initialised. The phone has one GPU, so there is nothing to select.
        env.put("NODEVICE_SELECT", "1");
        String implicitPath = env.get("VK_ADD_IMPLICIT_LAYER_PATH");
        String layerPath = layerDir.getAbsolutePath();
        env.put("VK_ADD_IMPLICIT_LAYER_PATH", implicitPath == null || implicitPath.isEmpty() ? layerPath : implicitPath + ":" + layerPath);

        Log.i(TAG, String.format(Locale.US, "LSFG armed (Linux): multiplier=%d flowScale=%s performance=%b presentMode=%s",
                getMultiplier(container), LsfgSettings.INSTANCE.formatFlowScale(getFlowScale(context, container)),
                isPerformanceMode(context, container), getPresentMode(context, container)));
        return true;
    }

    private static void logNotArmed(Context context, Container container) {
        if (!isLayerEnabled(container)) Log.i(TAG, "Frame generation switched off; not loaded");
        else if (getMultiplier(container) >= 2) Log.w(TAG, "LSFG multiplier set but no Lossless.dll imported; skipping");
    }

    /** The layer rereads conf.toml when its mtime changes, so it must never see a partial write. */
    /** @param multiplier written verbatim; 1 keeps the layer resident but passes frames through. */
    private static boolean writeConfig(Context context, Container container, int multiplier) {
        if (ENGINE_ZEROFG.equals(getEngine(container))) {
            // ZeroFG runs in the Vulkan renderer. A Windows session that was not armed there (a game on the GLES output) has nothing to
            // generate frames, and a multiplier would only make the X server hold presents for frames that never come.
            if (!hostRenderer && !container.isLinux()) {
                Log.w(TAG, "ZeroFG is not armed in this session (needs the Vulkan renderer); multiplier ignored");
                return true;
            }
            // ZeroFG: nothing to write; the compositor is told the multiplier and the engine.
            activeEngine = ENGINE_ZEROFG;
            activeMultiplier = multiplier;
            Runnable zeroListener = presentCadenceListener;
            if (zeroListener != null) zeroListener.run();
            return true;
        }
        String toml = LsfgHostRenderer.toml(getDllFile(context).getAbsolutePath(), PROCESS_ID, multiplier, getFlowScale(context, container),
                isPerformanceMode(context, container), LsfgConfigWriter.INSTANCE.baseFrameLimit(context, multiplier), getPresentMode(context, container));

        // Left by earlier versions; the layer would read its stale phase.
        LsfgConfigWriter.INSTANCE.vsyncFile(container).delete();
        if (!LsfgConfigWriter.INSTANCE.writeAtomic(LsfgConfigWriter.INSTANCE.configFile(container), toml)) return false;
        activeFlow = getFlowScale(context, container);
        activeEngine = ENGINE_LSFG;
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

    /**
     * Switches the engine of the running session and applies the multiplier and flow scale with it (the sidebar's Engine choice).
     * LSFG is refused when no Lossless.dll is imported. The renderer rebuilds its frame generation resources on the next frame.
     *
     * @param persist false when the values belong to a shortcut: the caller saves them there, the container keeps its own
     * @return false when the engine is not available (nothing changed)
     */
    public static boolean applyRuntimeEngine(Context context, Container container, String engine, int multiplier,
            float flowScale, boolean persist) {
        // Switched off in the settings: nothing of it is in the pipeline, so the game cannot turn it on or change its engine.
        if (!isLayerEnabled(container) || !isEngineAvailable(context, engine)) return false;
        if (persist) LsfgSettings.INSTANCE.setEngine(container, engine);
        else LsfgSettings.INSTANCE.setSessionEngine(engine);
        applyRuntimeConfig(context, container, multiplier, flowScale, persist);
        return true;
    }

    /** @param persist false when the values belong to a shortcut: the caller saves them there, the container keeps its own */
    public static void applyRuntimeConfig(Context context, Container container, int multiplier, float flowScale, boolean persist) {
        if (!isLayerEnabled(container)) return;
        final int m = Math.max(RUNTIME_OFF_MULTIPLIER, Math.min(4, multiplier));
        if (persist) {
            setFlowScale(container, flowScale);
            setMultiplier(container, m);
        } else {
            LsfgSettings.INSTANCE.setSessionRuntime(m, flowScale);
        }
        final Context appContext = context.getApplicationContext();
        runtimeWriter.execute(() -> writeConfig(appContext, container, m));
    }
}
