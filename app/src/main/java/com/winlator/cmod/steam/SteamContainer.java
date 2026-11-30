package com.winlator.cmod.steam;

import android.content.Context;
import android.util.Log;

import com.winlator.cmod.container.Container;
import com.winlator.cmod.container.ContainerManager;
import com.winlator.cmod.contents.RegistryCache;
import com.winlator.cmod.linux.LinuxDriverManager;
import com.winlator.cmod.linux.LinuxEmulator;
import com.winlator.cmod.linux.LinuxRuntime;
import com.winlator.cmod.linux.LinuxRuntimeCatalog;
import com.winlator.cmod.linux.LinuxRuntimeInstaller;
import com.winlator.cmod.linux.LinuxSession;
import com.winlator.cmod.linux.LinuxSteamGames;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Steam and all Linux games use the app's one protected Linux container. Existing Steam homes are preferred during
 * migration to preserve login and installed games. Its defaults come from the "steam" block of linux.json;
 * each shortcut owns its launch settings. The class name and managed marker are retained for compatibility.
 */
public final class SteamContainer {
    private static final String TAG = "SteamContainer";
    /** Container extra: {@link #MANAGED_STEAM} for the app's Steam container. */
    public static final String EXTRA_MANAGED = "linuxManaged";
    public static final String MANAGED_STEAM = "steam";
    public static final String NAME = "Linux";
    private static final Object LOCK = ContainerManager.LINUX_LOCK;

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

    public static boolean isManaged(Container container) {
        return container != null && container.isLinux();
    }

    public static Container find(ContainerManager manager) {
        return com.winlator.cmod.linux.SharedLinuxContainers.find(manager);
    }

    /** A GPU without a Turnip driver (not Adreno): its Steam container needs none, and runs the client without the GPU. */
    private static boolean noTurnip(Context context) {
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
        List<LinuxRuntimeCatalog.Entry> fex = com.winlator.cmod.linux.FexComponents.missing(context, defaults.fex, defaults.rootfs);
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

    /**
     * Brings the Steam container and its shortcut in line with what is installed. Idempotent and cheap (it only looks at
     * the disk), so it is called whenever the library is loaded and when the components finish installing:
     * every component installed and no Steam container yet creates it; the Steam shortcut exists only while the container's
     * runtime does. The container itself is never removed here. Do not call while iterating the manager's containers.
     */
    public static Container ensure(Context context, ContainerManager manager) {
        synchronized (LOCK) {
            Container steam = find(manager);
            if (steam == null) {
                Defaults defaults = defaults(context, false);
                if (!componentsReady(context, defaults)) return null;
                steam = create(context, manager, defaults);
                if (steam == null) return null;
            }
            ContainerManager.syncSteamShortcut(context, steam, LinuxRuntime.resolve(context, steam) != null);
            return steam;
        }
    }

    private static Container create(Context context, ContainerManager manager, Defaults defaults) {
        // The configuration names builds by id; an installed build of the same kind stands in for one that is not there.
        List<LinuxRuntime.Installed> runtimes = LinuxRuntime.listInstalled(context);
        String runtime = LinuxRuntime.isInstalled(context, defaults.runtime) ? defaults.runtime : runtimes.isEmpty() ? "" : runtimes.get(0).id;
        List<LinuxEmulator.Installed> boxes = LinuxEmulator.list(context, LinuxEmulator.BOX64);
        String box64 = LinuxEmulator.isInstalled(context, defaults.emulator) ? defaults.emulator : boxes.isEmpty() ? "" : boxes.get(0).id;
        List<LinuxDriverManager.Installed> drivers = LinuxDriverManager.list(context);
        String driver = LinuxDriverManager.isInstalled(context, defaults.driver) || defaults.gpuDriverMapped ? defaults.driver : drivers.isEmpty() ? "" : drivers.get(0).id;
        if (runtime.isEmpty() || box64.isEmpty()) return null;
        try {
            JSONObject data = new JSONObject();
            data.put("name", NAME);
            // Steam always runs at the device's own size.
            data.put("screenSize", "native");
            data.put("linuxRuntime", runtime);
            data.put("envVars", "");
            Container container = manager.createLinuxContainerFromData(data);
            if (container == null) return null;
            container.putExtra(EXTRA_MANAGED, MANAGED_STEAM);
            container.putExtra(LinuxEmulator.EXTRA_EMULATOR, LinuxEmulator.BOX64);
            container.putExtra(LinuxEmulator.EXTRA_ID, box64);
            container.putExtra(LinuxEmulator.EXTRA_PRESET, defaults.emulatorPreset);
            container.putExtra(LinuxDriverManager.EXTRA_DRIVER, driver);
            container.putExtra(LinuxSession.EXTRA_GL_DRIVER, defaults.glDriver);
            container.putExtra(LinuxSession.EXTRA_VULKAN_PRESENT, defaults.vulkanPresent);
            container.putExtra(LinuxSession.EXTRA_TOUCHSCREEN, "1");
            container.putExtra(LinuxSession.EXTRA_KEYBOARD_BUTTON, "1");
            container.putExtra(LinuxSession.EXTRA_AUTO_KEYBOARD, "1");
            // Native size: a game's own window (Tomb Raider's 1280x720) is smaller than the screen, so it is fitted and scaled to it.
            container.setFullscreenStretched(true);
            container.putExtra("scaleGameWindow", "1");
            if (noTurnip(context)) {
                // The client stays on the glibc runtime under PRoot (its launch is never bionic); the games it starts run on Android's
                // own libraries with the phone's Vulkan driver, and the client does not use the GPU.
                container.putExtra(LinuxSession.EXTRA_STEAM_GPU, "0");
                container.putExtra(LinuxSession.EXTRA_NO_PROOT, "1");
                container.putExtra(com.winlator.cmod.linux.LinuxBionicSession.EXTRA, "1");
                container.setRendererDriverId("system");
            }
            container.saveData();
            Log.i(TAG, "Created the Steam container " + container.id);
            return container;
        }
        catch (JSONException e) {
            Log.e(TAG, "Cannot create the Steam container", e);
            return null;
        }
    }

    /** Compatibility entry point: the shared Linux container cannot be reset or deleted. */
    public static Container reset(Context context, ContainerManager manager) {
        synchronized (LOCK) {
            // The shared Linux container owns every Linux game and cannot be deleted or reset.
            return ensure(context, manager);
        }
    }

    /** The games installed in Steam, for the status line ("3 games"). */
    public static int gameCount(Container steam) {
        return steam == null ? 0 : LinuxSteamGames.count(steam);
    }
}
