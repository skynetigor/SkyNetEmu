package com.winlator.cmod.contents;

import android.content.Context;
import android.os.Build;
import android.util.Log;
import com.winlator.cmod.core.DeviceInfo;
import com.winlator.cmod.core.GPUInformation;
import com.winlator.cmod.core.GpuDriverType;
import com.winlator.cmod.core.GpuIdentity;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Android/bionic Vulkan drivers by GPU: Turnip builds for Adreno, RADV for Samsung Xclipse, PanVK for Mali. Linux/glibc game drivers are a separate
 * catalog. A GPU is named by its key: an Adreno by its model ("840"), the others with their family, "xclipse-940" and "mali-g68" (some model
 * numbers exist in two families, and an app older than these entries skips an entry with such a key). An entry can be limited to processors:
 * the same Mali is in Exynos, MediaTek and other chips, whose kernel drivers differ.
 */
public final class RendererDriverCatalog {
    public static final String AUTO = "auto";
    public static final String FILE = "renderer-drivers.json";
    private static final Pattern ADRENO = Pattern.compile("\\badreno\\s*(?:\\(tm\\)\\s*)?([0-9]{3,4}(?:v[0-9]+)?)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern XCLIPSE = Pattern.compile("\\bxclipse\\s*(?:\\(tm\\)\\s*)?([0-9]{3,4})\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern MALI = Pattern.compile("\\b(?:mali|immortalis)-(g[0-9]{1,3})\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern DRIVER_VARIABLE = Pattern.compile("(?:PANVK|PAN|MESA|TU|RADV)_[A-Z0-9_]+");
    private static final String GPU_KEY = "(?:xclipse-)?[0-9]{3,4}(?:v[0-9]+)?|mali-g[0-9]{1,3}";

    /** What the driver is for: the game, the app's screen renderer, or a renderer that has to import the game's dma-bufs. */
    public enum Use { GAME, RENDERER, NATIVE_RENDERER }

    public static final class Entry {
        public final String id, url, sha256;
        public final List<String> gpus, testedGpus;
        public final int minApi, maxApi, priority;
        public final boolean dmaBufImport;
        /** Whether "auto" picks it for the screen renderer too; false for a driver only known to work for games. */
        public final boolean rendererAuto;
        /** The driver decodes BCn textures itself: the wrapper's own BCn emulation on top of it breaks the picture. */
        public final boolean nativeBcn;
        /** Vulkan extensions to hide from games: the driver offers them on these GPUs, but using them fails. */
        public final List<String> disabledExtensions;
        /** False for a driver that is only listed, for people who want to try it: "auto" is the phone's own driver then. */
        public final boolean auto;
        /** Variables this driver needs in the game's environment on these GPUs; the user's own win. */
        public final Map<String, String> env;
        /** Processor families of socs.json ("exynos-1380") the entry is for; empty for every processor with the GPU. */
        public final List<String> socs;
        Entry(JSONObject object) {
            id = object.optString("id"); url = object.optString("url"); sha256 = object.optString("sha256").toLowerCase(Locale.ROOT);
            minApi = object.optInt("minApi", 29); maxApi = object.optInt("maxApi", Integer.MAX_VALUE);
            priority = object.optInt("priority", 0);
            dmaBufImport = object.optBoolean("dmaBufImport", false);
            rendererAuto = object.optBoolean("rendererAuto", true);
            nativeBcn = object.optBoolean("nativeBcn", false);
            disabledExtensions = new ArrayList<>();
            JSONArray extensions = object.optJSONArray("disabledExtensions");
            for (int i = 0; extensions != null && i < extensions.length(); i++) disabledExtensions.add(extensions.optString(i));
            auto = object.optBoolean("auto", true);
            env = new LinkedHashMap<>();
            JSONObject variables = object.optJSONObject("env");
            if (variables != null) for (Iterator<String> names = variables.keys(); names.hasNext(); ) {
                String name = names.next();
                if (DRIVER_VARIABLE.matcher(name).matches()) env.put(name, variables.optString(name));
            }
            socs = new ArrayList<>();
            JSONArray families = object.optJSONArray("socs");
            for (int i = 0; families != null && i < families.length(); i++) socs.add(families.optString(i));
            gpus = new ArrayList<>();
            JSONArray models = object.optJSONArray("gpus");
            for (int i = 0; models != null && i < models.length(); i++) gpus.add(models.optString(i).toLowerCase(Locale.ROOT));
            testedGpus = new ArrayList<>();
            JSONArray tested = object.optJSONArray("testedGpus");
            for (int i = 0; tested != null && i < tested.length(); i++) testedGpus.add(tested.optString(i).toLowerCase(Locale.ROOT));
        }
        /** @param soc the processor family (DeviceInfo.Soc.family), null when it is not known */
        public boolean matches(String renderer, String soc, int api, Use use) {
            return gpus.contains(gpuKey(renderer)) && (socs.isEmpty() || socs.contains(soc)) && api >= minApi && api <= maxApi
                    && (use == Use.GAME || rendererAuto) && (use != Use.NATIVE_RENDERER || dmaBufImport);
        }

        /** Whether "auto" may take it, besides matching. */
        boolean picks(String renderer, String soc, int api, Use use) {
            return auto && matches(renderer, soc, api, use);
        }
    }

    private RendererDriverCatalog() {}

    public static String adrenoModel(String renderer) {
        Matcher matcher = ADRENO.matcher(renderer == null ? "" : renderer);
        return matcher.find() ? matcher.group(1).toLowerCase(Locale.ROOT) : "";
    }

    /** The name of the GPU in the catalog: "840" for an Adreno, "xclipse-940", "mali-g68"; "" for any other. */
    public static String gpuKey(String renderer) {
        String adreno = adrenoModel(renderer);
        if (!adreno.isEmpty()) return adreno;
        Matcher matcher = XCLIPSE.matcher(renderer == null ? "" : renderer);
        if (matcher.find()) return "xclipse-" + matcher.group(1);
        matcher = MALI.matcher(renderer == null ? "" : renderer);
        return matcher.find() ? "mali-" + matcher.group(1).toLowerCase(Locale.ROOT) : "";
    }

    /** Malformed entries are ignored, never interpreted as an all-GPU wildcard. */
    public static List<Entry> parse(String text) {
        List<Entry> result = new ArrayList<>();
        try {
            JSONObject root = new JSONObject(text);
            if (root.optInt("schema") != 1) return result;
            JSONArray entries = root.optJSONArray("drivers");
            for (int i = 0; entries != null && i < entries.length(); i++) {
                try {
                    JSONObject object = entries.optJSONObject(i);
                    if (object == null || !"android".equals(object.optString("platform"))) continue;
                    Entry entry = new Entry(object);
                    URI uri = URI.create(entry.url);
                    if (entry.id.isEmpty() || entry.id.equals(".") || entry.id.equals("..") || entry.id.matches(".*[/\\\\\\p{Cntrl}].*")
                            || AUTO.equalsIgnoreCase(entry.id) || "system".equalsIgnoreCase(entry.id)
                            || !"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null
                            || !entry.sha256.matches("[a-f0-9]{64}") || entry.gpus.isEmpty()
                            || entry.gpus.stream().anyMatch(gpu -> !gpu.matches(GPU_KEY))
                            || entry.minApi < 29 || entry.maxApi < entry.minApi) continue;
                    result.add(entry);
                } catch (Exception ignored) { /* One malformed entry must not suppress later valid entries. */ }
            }
        } catch (Exception ignored) { /* A broken catalog cannot select a different hardware family. */ }
        result.sort(Comparator.comparingInt((Entry entry) -> entry.priority).reversed());
        return result;
    }

    private static int revision(String text) {
        try { return new JSONObject(text).optInt("revision", 0); } catch (Exception ignored) { return -1; }
    }

    private static boolean valid(String text) {
        try {
            JSONObject object = new JSONObject(text);
            return object.optInt("schema") == 1 && object.optJSONArray("drivers") != null;
        } catch (Exception ignored) { return false; }
    }

    public static List<Entry> load(Context context) {
        String text = RegistryCache.get(context, FILE, RegistryCache.TTL_INDEX, false);
        String bundled = RegistryCache.bundledCopy(context, FILE);
        if (bundled != null && (revision(bundled) > revision(text) || !valid(text))) text = bundled;
        return parse(text);
    }

    /** The first entry for games on a GPU that has no Turnip build (Xclipse, Mali); null on an Adreno and where the phone's own driver is the only one. */
    public static Entry otherGpuEntry(Context context) {
        List<Entry> entries = otherGpuEntries(context);
        return entries.isEmpty() ? null : entries.get(0);
    }

    /** All drivers for games on a GPU that has no Turnip build, those that "auto" does not take included. */
    public static List<Entry> otherGpuEntries(Context context) {
        List<Entry> result = new ArrayList<>();
        if (GpuDriverType.forDevice(context) == GpuDriverType.TURNIP) return result;
        String renderer = GpuIdentity.identified();
        if (gpuKey(renderer).isEmpty()) return result;
        String soc = DeviceInfo.soc(context).family;
        for (Entry entry : load(context)) if (entry.matches(renderer, soc, Build.VERSION.SDK_INT, Use.GAME)) result.add(entry);
        return result;
    }

    /** What the catalog says about the game driver {@code id} on this GPU without a Turnip build; null for "System" and a driver it does not have. */
    public static Entry otherGpuEntry(Context context, String id) {
        if (id == null || id.isEmpty() || "system".equalsIgnoreCase(id)) return null;
        String source = new AdrenotoolsManager(context).getDriverSourceUrl(id);
        for (Entry entry : otherGpuEntries(context)) if (entry.id.equals(id) || entry.url.equals(source)) return entry;
        return null;
    }

    /** The phone's own Vulkan driver is the only one for this GPU: it is no Adreno and the catalog has no driver for it. */
    public static boolean systemOnly(Context context) {
        return GpuDriverType.forDevice(context) == GpuDriverType.SYSTEM && otherGpuEntry(context) == null;
    }

    /** Whether a GPU without a Turnip build can load this driver. A Turnip build named by an imported or older config cannot run there. */
    public static boolean fitsOtherGpu(Context context, String id) {
        if (id == null || id.isEmpty() || otherGpuEntry(context) == null) return false;
        AdrenotoolsManager manager = new AdrenotoolsManager(context);
        GpuFamily family = DriverCompatibility.gpuClass(GpuIdentity.identified()).getFamily();
        return otherGpuEntry(context, id) != null
                || DriverCompatibility.namesDriverFor(family, id + " " + manager.getLibraryName(id));
    }

    /**
     * Blocking: called only by the launch worker, never the UI thread. A known non-Adreno GPU never gets a Turnip build, even when a shortcut
     * names one: it uses the catalog's driver for that GPU, and the system driver where there is none or it cannot be installed.
     */
    public static synchronized String resolve(Context context, String requested, Use use, Consumer<String> progress) {
        // Read the renderer before trusting a Turnip decision. The first probe can fail and look like Turnip; the
        // read that produced this name is what the catalog has to match.
        String probed = "";
        try {
            probed = GPUInformation.getRenderer(null, context);
        }
        catch (Throwable ignored) {
        }
        final String renderer = GpuIdentity.note(probed);
        GpuIdentity.Kind kind = GpuIdentity.classify(renderer);
        // Named non-Adreno wins over kgsl, a cached Turnip decision and a turnip override. An unreadable renderer
        // uses the system driver unless a kernel interface or override actually identifies Turnip.
        boolean turnipEvidence = kind != GpuIdentity.Kind.SYSTEM && GpuDriverType.forDevice(context) == GpuDriverType.TURNIP;
        if (GpuIdentity.useSystemDriver(kind, turnipEvidence)) {
            if ("system".equalsIgnoreCase(requested) || systemOnly(context)) {
                if (kind == GpuIdentity.Kind.SYSTEM) Log.i("RendererDriver", "Using the system Vulkan driver for " + renderer);
                return "system";
            }
            if (!AUTO.equalsIgnoreCase(requested) && fitsOtherGpu(context, requested)) return requested;
            try {
                return automatic(context, renderer, use, false, progress);
            }
            catch (RuntimeException error) {
                Log.w("RendererDriver", "Using the system Vulkan driver for " + renderer + ": " + error.getMessage());
                return "system";
            }
        }
        if (!AUTO.equalsIgnoreCase(requested)) return requested;
        return automatic(context, renderer, use, true, progress);
    }

    private static String automatic(Context context, String renderer, Use use, boolean refresh, Consumer<String> progress) {
        AdrenotoolsManager manager = new AdrenotoolsManager(context);
        String soc = DeviceInfo.soc(context).family;
        List<Entry> entries = load(context);
        if (refresh && entries.stream().noneMatch(entry -> entry.picks(renderer, soc, Build.VERSION.SDK_INT, use))) {
            if (progress != null) progress.accept("Refreshing Android renderer driver mappings…");
            RegistryCache.get(context, FILE, RegistryCache.TTL_NONE, true);
            entries = load(context);
        }
        boolean matched = false;
        for (Entry entry : entries) {
            if (!entry.picks(renderer, soc, Build.VERSION.SDK_INT, use)) continue;
            matched = true;
            String present = installedAs(manager, entry, id -> usable(manager, id));
            if (!present.isEmpty()) return present;
            if (progress != null) progress.accept("Downloading Android renderer driver: " + entry.id + "…");
            String installed = RemoteDriverCatalog.install(context, entry.url, entry.sha256);
            if (installed != null && !installed.isEmpty() && usable(manager, installed)) return installed;
        }
        if (use != Use.NATIVE_RENDERER && !matched) return "system";
        throw new IllegalArgumentException(matched
                ? "The compatible Android renderer driver could not be installed. Check the connection, or install it in Components and select it manually."
                : "No Android renderer driver is registered for " + renderer + " on Android API " + Build.VERSION.SDK_INT
                + ". Select a compatible Renderer driver manually. Native Vulkan output requires DMA-BUF import support.");
    }

    /** The installed driver that is this entry: the one with its id, else one downloaded from its address. "" when there is none. */
    private static String installedAs(AdrenotoolsManager manager, Entry entry, Function<String, Boolean> usable) {
        if (usable.apply(entry.id)) return entry.id;
        for (String installed : manager.enumarateInstalledDrivers())
            if (entry.url.equals(manager.getDriverSourceUrl(installed)) && usable.apply(installed)) return installed;
        return "";
    }

    /**
     * The driver {@link #resolve} would select for "auto", for a settings label: nothing is downloaded or extracted. A driver that is not
     * installed yet is named by its catalog id. "" when it cannot be told. Reads files: not for the UI thread.
     */
    public static String autoPick(Context context, Use use) {
        boolean turnipEvidence = GpuDriverType.forDevice(context) == GpuDriverType.TURNIP;
        String renderer = GpuIdentity.identified();
        GpuIdentity.Kind kind = GpuIdentity.classify(renderer);
        if (GpuIdentity.useSystemDriver(kind, turnipEvidence) && systemOnly(context)) return "system";
        if (kind == GpuIdentity.Kind.UNKNOWN) return "";
        AdrenotoolsManager manager = new AdrenotoolsManager(context);
        return pick(load(context), renderer, DeviceInfo.soc(context).family, Build.VERSION.SDK_INT, use,
                entry -> installedAs(manager, entry, id -> manager.isFromResources(id) || hasLibrary(manager, id)));
    }

    static String pick(List<Entry> entries, String renderer, String soc, int api, Use use, Function<Entry, String> installed) {
        for (Entry entry : entries) {
            if (!entry.picks(renderer, soc, api, use)) continue;
            String id = installed.apply(entry);
            return id.isEmpty() ? entry.id : id;
        }
        return use == Use.NATIVE_RENDERER ? "" : "system";
    }

    /**
     * The label of an "Auto" row: "Auto (driver)", or "Auto" when the driver is not known. {@code driver} is what Auto stands for in that
     * row: "auto" for the catalog's choice, a driver id, "system", or "" for unknown. Reads files: not for the UI thread.
     */
    public static String autoLabel(Context context, String driver, Use use) {
        String id = AUTO.equalsIgnoreCase(driver) ? autoPick(context, use) : driver;
        if (id.isEmpty()) return "Auto";
        if ("system".equalsIgnoreCase(id)) return "Auto (System)";
        String name = new AdrenotoolsManager(context).getDriverName(id);
        return "Auto (" + (name.trim().isEmpty() ? id : name.trim()) + ")";
    }

    private static boolean usable(AdrenotoolsManager manager, String id) {
        if (manager.isFromResources(id) && !new File(manager.getDriverPath(id), "meta.json").isFile())
            manager.extractDriverFromResources(id);
        return hasLibrary(manager, id);
    }

    private static boolean hasLibrary(AdrenotoolsManager manager, String id) {
        String library = manager.getLibraryName(id);
        return !library.isEmpty() && !library.contains("/") && !library.contains("\\")
                && new File(manager.getDriverPath(id), library).isFile();
    }
}
