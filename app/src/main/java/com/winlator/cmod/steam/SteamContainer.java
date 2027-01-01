package com.winlator.cmod.steam;

import android.content.Context;
import android.util.Log;

import com.winlator.cmod.container.Container;
import com.winlator.cmod.contents.RegistryCache;
import com.winlator.cmod.linux.LinuxDriverManager;
import com.winlator.cmod.linux.LinuxEmulator;
import com.winlator.cmod.linux.LinuxRuntime;
import com.winlator.cmod.linux.LinuxRuntimeCatalog;
import com.winlator.cmod.linux.LinuxRuntimeInstaller;
import com.winlator.cmod.linux.LinuxSteamGames;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Steam and all Linux games use the app's one protected Linux container. Existing Steam homes are preferred during
 * migration to preserve login and installed games. Its defaults come from the "steam" block of linux.json;
 * each shortcut owns its launch settings. Finding, marking and creating the container is done by
 * {@code SteamContainerService} (reached through {@code SteamLinuxPlatform.containers()}); this class keeps its defaults and download plan.
 */
public final class SteamContainer {
    private static final String TAG = "SteamContainer";

    /** What a new Steam container is made of. */
    public static final class Defaults {
        /** The runtime the app prefers (an id of the runtime catalog). */
        public final String runtime;
        public final String emulator;
        public final String emulatorPreset;
        public final String driver;
        /** Exact GPU mapping: an unrelated installed driver must not stand in for it. */
        public final boolean gpuDriverMapped;
        public final String glDriver;
        public final String vulkanPresent;
        /** FEX and the x86-64 root filesystem that run a game's 32-bit code (Box64 cannot): ids of the catalog. */
        public final String fex;
        public final String rootfs;

        Defaults(String runtime, String emulator, String emulatorPreset, String driver, String glDriver, String vulkanPresent,
                 String fex, String rootfs, boolean gpuDriverMapped) {
            this.fex = fex;
            this.rootfs = rootfs;
            this.runtime = runtime;
            this.emulator = emulator;
            this.emulatorPreset = emulatorPreset;
            this.driver = driver;
            this.gpuDriverMapped = gpuDriverMapped;
            this.glDriver = glDriver;
            this.vulkanPresent = vulkanPresent;
        }
    }

    /** What has to be downloaded for Steam to run, and how much it is. */
    public static final class Plan {
        public final List<LinuxRuntimeCatalog.Entry> install;
        /** Download size in bytes. */
        public final long download;
        /** Disk space the installs need while they run (the largest one at a time, with its unpacked copy). */
        public final long space;
        /** Why a plan could not be made (no network, a package missing from the catalog); null when it was. */
        public final String error;

        Plan(List<LinuxRuntimeCatalog.Entry> install, long download, long space, String error) {
            this.install = install;
            this.download = download;
            this.space = space;
            this.error = error;
        }
    }

    private SteamContainer() {}

    /** A GPU without a Turnip driver (not Adreno): its Steam container needs none, and runs the client without the GPU. */
    static boolean noTurnip(Context context) {
        return com.winlator.cmod.core.GpuDriverType.forDevice(context) == com.winlator.cmod.core.GpuDriverType.SYSTEM;
    }

    /** The configuration of a new Steam container: the registry's "steam" block, or the built-in one when it cannot be read. */
    public static Defaults defaults(Context context, boolean allowNetwork) {
        Defaults base = registryDefaults(context, allowNetwork);
        if (!noTurnip(context)) return base;
        // No Turnip build exists for this GPU. Venus, when this build carries it, is the guest Vulkan ICD
        // and OpenGL goes through Zink. Otherwise the Steam client draws on the CPU.
        // Presentation stays a CPU copy: Venus has no DRI3 node, and dma-buf import is not proven on MediaTek.
        boolean venus = com.winlator.cmod.linux.LinuxVenus.packaged(context);
        String present = venus || com.winlator.cmod.core.DeviceInfo.isMediaTek(context) ? "sw" : base.vulkanPresent;
        return new Defaults(base.runtime, base.emulator, base.emulatorPreset, "", venus ? "zink" : "software", present, base.fex, base.rootfs, false);
    }

    private static Defaults registryDefaults(Context context, boolean allowNetwork) {
        Defaults builtIn = new Defaults("bannerlator-r9", "box64-0.4.4-r2", "PERFORMANCE", "turnip-v26.3.0-20261011-a8xx-linux", "zink", "native",
                "fex-2610", "rootfs-ubuntu-24-04-2026-08-11", false);
        String text = RegistryCache.get(context, "linux.json", RegistryCache.TTL_INDEX, allowNetwork);
        if (text == null) return builtIn;
        try {
            JSONObject steam = new JSONObject(text).optJSONObject("steam");
            if (steam == null) return builtIn;
            String globalDriver = id(steam, "driver", builtIn.driver);
            String renderer = com.winlator.cmod.core.GPUInformation.getRenderer(null, context);
            String bundledDriver = driverForGpu(RegistryCache.bundledCopy(context, "linux.json"), renderer, globalDriver);
            String mappedDriver = driverForGpu(text, renderer, bundledDriver);
            return new Defaults(
                    id(steam, "runtime", builtIn.runtime), id(steam, "emulator", builtIn.emulator),
                    steam.optString("emulatorPreset", builtIn.emulatorPreset), mappedDriver,
                    steam.optString("glDriver", builtIn.glDriver).equals("software") ? "software" : "zink",
                    steam.optString("vulkanPresent", builtIn.vulkanPresent).equals("sw") ? "sw" : "native",
                    id(steam, "fex", builtIn.fex), id(steam, "rootfs", builtIn.rootfs), !mappedDriver.equals(globalDriver));
        }
        catch (JSONException e) {
            Log.w(TAG, "Bad steam block in linux.json", e);
            return builtIn;
        }
    }

    /** Exact-model Linux driver defaults from the catalog; never guesses a neighboring Adreno model. */
    public static String driverForGpu(String catalog, String renderer, String fallback) {
        try {
            JSONObject root = new JSONObject(catalog);
            JSONObject steam = root.optJSONObject("steam");
            JSONObject mappings = steam == null ? null : steam.optJSONObject("driverByGpu");
            if (mappings == null) return fallback;
            String model = com.winlator.cmod.contents.RendererDriverCatalog.adrenoModel(renderer);
            String selected = mappings.optString(model, "");
            if (!selected.matches("[A-Za-z0-9][A-Za-z0-9._-]*")) return fallback;
            org.json.JSONArray drivers = root.optJSONArray("drivers");
            for (int i = 0; drivers != null && i < drivers.length(); i++) {
                JSONObject driver = drivers.optJSONObject(i);
                if (driver != null && selected.equals(driver.optString("id"))) return selected;
            }
        } catch (Exception ignored) {}
        return fallback;
    }

    private static String id(JSONObject object, String key, String fallback) {
        String value = object.optString(key, fallback);
        return value.matches("[A-Za-z0-9][A-Za-z0-9._-]*") ? value : fallback;
    }

    private static boolean runtimeReady(Context context) {
        return LinuxRuntime.anyInstalled(context);
    }

    private static boolean emulatorReady(Context context) {
        return !LinuxEmulator.list(context, LinuxEmulator.BOX64).isEmpty();
    }

    private static boolean driverReady(Context context, Defaults defaults) {
        if (noTurnip(context)) return true;
        return LinuxDriverManager.isInstalled(context, defaults.driver) || (!defaults.gpuDriverMapped && !LinuxDriverManager.list(context).isEmpty());
    }

    /** FEX and an x86-64 root filesystem are installed: what a 32-bit game (Tomb Raider, 2013) runs on. */
    public static boolean thirtyTwoBitReady(Context context) {
        return com.winlator.cmod.linux.FexComponents.complete(context);
    }

    /** Everything Steam needs is installed (cheap: looks at the disk only). */
    public static boolean componentsReady(Context context, Defaults defaults) {
        return runtimeReady(context) && emulatorReady(context) && driverReady(context, defaults);
    }

    /**
     * What is still to be downloaded. Blocking: it reads the catalogs, so call it off the main thread. An empty plan means
     * everything is installed.
     */
    public static Plan plan(Context context) {
        return plan(context, true);
    }

    /** As {@link #plan(Context)}; without {@code thirtyTwoBit} only what the container itself is made of. */
    public static Plan plan(Context context, boolean thirtyTwoBit) {
        Defaults defaults = defaults(context, true);
        List<LinuxRuntimeCatalog.Entry> install = new ArrayList<>();
        if (!runtimeReady(context)) {
            List<LinuxRuntimeCatalog.Entry> runtimes = LinuxRuntimeCatalog.fetch();
            LinuxRuntimeCatalog.Entry entry = pick(runtimes, defaults.runtime);
            if (entry == null) return failed("The Linux runtime catalog cannot be read. Check the connection.");
            install.add(entry);
        }
        if (!emulatorReady(context)) {
            List<LinuxRuntimeCatalog.Entry> emulators = boxOnly(LinuxRuntimeCatalog.fetchEmulators());
            LinuxRuntimeCatalog.Entry entry = pick(emulators, defaults.emulator);
            if (entry == null) return failed("Box64 is not in the catalog. Check the connection.");
            install.add(entry);
        }
        if (!driverReady(context, defaults)) {
            LinuxRuntimeCatalog.Entry entry = pick(LinuxRuntimeCatalog.fetchDrivers(), defaults.driver);
            if (entry == null || (defaults.gpuDriverMapped && !defaults.driver.equals(entry.id))) return failed("The GPU-matched Turnip driver is not in the catalog. Check the connection.");
            install.add(entry);
        }
        // 32-bit games need FEX and a root filesystem with the 32-bit libraries. A catalog that cannot be read does not stop Steam,
        // only these two are left out (the 64-bit games do not need them).
        List<LinuxRuntimeCatalog.Entry> fex = !thirtyTwoBit ? null : com.winlator.cmod.linux.FexComponents.missing(context, defaults.fex, defaults.rootfs);
        if (fex != null) install.addAll(fex);
        long download = 0, largest = 0;
        for (LinuxRuntimeCatalog.Entry entry : install) {
            download += entry.size;
            largest = Math.max(largest, LinuxRuntimeInstaller.requiredBytes(entry));
        }
        return new Plan(install, download, largest, null);
    }

    private static Plan failed(String error) {
        return new Plan(new ArrayList<>(), 0, 0, error);
    }

    /** The entry with this id, or the first one when the catalog does not have it (null for no entries at all). */
    private static LinuxRuntimeCatalog.Entry pick(List<LinuxRuntimeCatalog.Entry> entries, String preferred) {
        if (entries == null || entries.isEmpty()) return null;
        for (LinuxRuntimeCatalog.Entry entry : entries) if (entry.id.equals(preferred)) return entry;
        return entries.get(0);
    }

    private static List<LinuxRuntimeCatalog.Entry> boxOnly(List<LinuxRuntimeCatalog.Entry> entries) {
        return onlyEmulator(entries, LinuxEmulator.BOX64);
    }

    private static List<LinuxRuntimeCatalog.Entry> onlyEmulator(List<LinuxRuntimeCatalog.Entry> entries, String emulator) {
        List<LinuxRuntimeCatalog.Entry> result = new ArrayList<>();
        if (entries == null) return result;
        for (LinuxRuntimeCatalog.Entry entry : entries) if (emulator.equals(entry.emulator)) result.add(entry);
        return result;
    }

    /** The games installed in Steam, for the status line ("3 games"). */
    public static int gameCount(Container steam) {
        return steam == null ? 0 : LinuxSteamGames.count(steam);
    }
}
