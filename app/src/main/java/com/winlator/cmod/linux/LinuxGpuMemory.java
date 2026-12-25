package com.winlator.cmod.linux;

import android.content.Context;
import android.util.Log;
import com.winlator.cmod.container.Container;
import com.skynetemu.app.launch.PlanExecutor;
import com.skynetemu.app.launch.linux.GpuMemoryLayer;
import com.skynetemu.app.launch.linux.GpuMemoryLayerFacts;
import com.skynetemu.core.api.PlanEffect;
import java.io.File;
import java.util.*;

/** Per-game Vulkan reporting only: no allocator, CPU memory or Android renderer changes. */
public final class LinuxGpuMemory {
    public static final String EXTRA = "linuxGpuMemoryMB";
    public static final String ENV = "SKY_GPU_MEMORY_MB";
    /** The number of queues the layer makes the graphics family report (2 to 8); set by a game profile whose start-up needs that many. */
    public static final String QUEUES_ENV = "SKY_VK_GRAPHICS_QUEUES";
    public static final String LAYER = "VK_LAYER_SKYNET_gpu_memory";
    private LinuxGpuMemory() {}

    public static String normalize(String value) {
        if (value == null) return "0";
        switch (value) {
            case "512": case "1024": case "2048": case "4096": case "8192": case "12288": case "16384": return value;
            default: return "0";
        }
    }

    /** The value of [key] in a graphics driver config (`key=value;key=value`), or null. */
    public static String configValue(String config, String key) {
        if (config == null) return null;
        for (String token : config.split(";")) {
            int at = token.indexOf('=');
            if (at > 0 && token.substring(0, at).trim().equals(key)) return token.substring(at + 1).trim();
        }
        return null;
    }

    /**
     * The budget a shortcut asks for, in MB, as the Windows editor's "Max Device Memory" stores it: {@code maxDeviceMemory} inside the shortcut's graphics
     * driver config when it is above 0, else the older {@link #EXTRA} of Linux shortcuts (so a shortcut that only has the old key keeps its budget).
     * A value that is not one of the choices counts as 0 (the driver's own).
     */
    public static String resolve(String graphicsDriverConfig, String legacy) {
        String fromConfig = normalize(configValue(graphicsDriverConfig, "maxDeviceMemory"));
        return "0".equals(fromConfig) ? normalize(legacy) : fromConfig;
    }

    /**
     * The config with {@code maxDeviceMemory} set to [value], for a shortcut that already has a config (an empty config means "the container's, automatic"
     * and is left empty: writing a key into it would turn that into a copy of the container's). A config without the key gets it only for a value above 0.
     */
    public static String withMaxDeviceMemory(String config, String value) {
        if (config == null || config.trim().isEmpty()) return config == null ? "" : config;
        String v = normalize(value);
        boolean has = configValue(config, "maxDeviceMemory") != null;
        if (!has && "0".equals(v)) return config;
        StringBuilder out = new StringBuilder();
        boolean replaced = false;
        for (String token : config.split(";")) {
            if (token.trim().isEmpty()) continue;
            if (out.length() > 0) out.append(';');
            int at = token.indexOf('=');
            if (at > 0 && token.substring(0, at).trim().equals("maxDeviceMemory")) { out.append("maxDeviceMemory=").append(v); replaced = true; }
            else out.append(token);
        }
        if (!replaced) { if (out.length() > 0) out.append(';'); out.append("maxDeviceMemory=").append(v); }
        return out.toString();
    }

    public static String normalizeQueues(String value) {
        if (value == null) return "0";
        try {
            int n = Integer.parseInt(value.trim());
            return n >= 2 && n <= 8 ? String.valueOf(n) : "0";
        } catch (NumberFormatException e) { return "0"; }
    }

    /** stage all loader ABIs for a Steam client whose next game may use a different emulator */
    public static void prepare(Context context, Container container, Map<String,String> env, boolean bionic, boolean activate) {
        prepare(context,container,env,bionic,activate,0);
    }

    /**
     * The edge of the GPU memory layer: reads the container and the device into {@link GpuMemoryLayerFacts} (staging the helper script and, with a
     * budget, the layer libraries out of the APK), lets the pure {@link GpuMemoryLayer} say which manifests to write and how the environment
     * changes, and applies both. Planning is in {@code com.skynetemu.app.launch.linux.GpuMemoryLayer}.
     */
    public static void prepare(Context context, Container container, Map<String,String> env, boolean bionic, boolean activate, int elfMachine) {
        GpuMemoryLayerFacts facts=readFacts(context,container,env,bionic,activate,elfMachine);
        for (PlanEffect effect:GpuMemoryLayer.effects(facts)) {
            try { PlanExecutor.INSTANCE.apply(effect); }
            catch (java.io.IOException e) { throw new IllegalStateException("Cannot prepare GPU memory budget",e); }
        }
        GpuMemoryLayer.applyEnvironment(facts,env);
        logPrepared(facts);
    }

    /** The line every build writes once the budget layer is in place (the Android-libc launch edges call it after their plan's effects). */
    public static void logPrepared(GpuMemoryLayerFacts facts) {
        Log.i("LinuxGpuMemory","budget_mib="+facts.getMegabytes()+" loader="+facts.getVariant()+" active="+facts.getActivate()+" (reported budget)");
    }

    /** Reads what the plan needs (not pure: stages files out of the APK). {@code env} is read for SKY_FEX_GL32 and SKY_VK_GRAPHICS_QUEUES. */
    public static GpuMemoryLayerFacts readFacts(Context context, Container container, Map<String,String> env, boolean bionic, boolean activate, int elfMachine) {
        String value=normalize(container.getExtra(EXTRA));
        File root=new File(context.getFilesDir(),"linux-gpu-memory");
        File script=LinuxSession.stageAsset(context,"linux-shim","skynet-gpu-memory.sh");
        LinuxEmulator.Installed emulator=LinuxEmulator.resolve(context,container);
        boolean fexWithoutThunks=emulator!=null && LinuxEmulator.FEX.equals(emulator.emulator) && !LinuxFex.thunksEnabled(container,emulator);
        String variant=GpuMemoryLayer.variant(bionic,!bionic && fexWithoutThunks,elfMachine,"1".equals(env.get("SKY_FEX_GL32")));
        String queues=normalizeQueues(env.get(QUEUES_ENV));
        Map<String,String> libraries=new LinkedHashMap<>();
        if (!"0".equals(value) || !"0".equals(queues)) {
            for (String abi : new String[]{"aarch64","x86_64","i686","bionic"}) {
                if (activate && !abi.equals(variant)) continue;
                File library=LinuxSession.stageAsset(context,"linux-shim","libVkLayer_skynet_gpu_memory_"+abi+".so");
                if (library==null) throw new IllegalStateException("Cannot prepare GPU memory budget",new IllegalStateException("Missing GPU memory budget library: "+abi));
                libraries.put(abi,library.getAbsolutePath());
            }
        }
        return new GpuMemoryLayerFacts(value,root.getAbsolutePath(),script==null ? null : script.getAbsolutePath(),variant,bionic,activate,libraries,queues);
    }

    /** Shared semantics with skynet-gpu-memory.sh; preserve every unrelated layer and search path. */
    public static void apply(Map<String,String> env, boolean bionic, boolean activate) {
        String root=env.get("SKY_GPU_MEMORY_LAYER_ROOT");
        remove(env,"VK_INSTANCE_LAYERS",LAYER,false);
        if (root!=null) {
            remove(env,"VK_ADD_LAYER_PATH",root+"/",true);
            remove(env,"VK_LAYER_PATH",root+"/",true);
        }
        String value=normalize(env.get(ENV));env.put(ENV,value);
        boolean queues=!"0".equals(normalizeQueues(env.get(QUEUES_ENV)));
        if (("0".equals(value) && !queues) || !activate) return;
        if (root==null) throw new IllegalStateException("GPU memory layer directory missing");
        String dir=new File(root,env.getOrDefault("SKY_GPU_MEMORY_VARIANT","aarch64")).getAbsolutePath();
        append(env,bionic ? "VK_LAYER_PATH" : "VK_ADD_LAYER_PATH",dir);
        append(env,"VK_INSTANCE_LAYERS",LAYER);
    }

    private static void remove(Map<String,String> env,String key,String match,boolean prefix) {
        String old=env.get(key); if (old==null) return;
        List<String> kept=new ArrayList<>();
        for (String item:old.split(":")) if (!item.isEmpty() && !(prefix ? item.startsWith(match) : item.equals(match))) kept.add(item);
        if (kept.isEmpty()) env.remove(key);else env.put(key,String.join(":",kept));
    }
    private static void append(Map<String,String> env,String key,String value) {
        String old=env.get(key);env.put(key,old==null || old.isEmpty() ? value : old+":"+value);
    }
}
