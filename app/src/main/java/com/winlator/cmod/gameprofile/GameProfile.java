package com.winlator.cmod.gameprofile;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * What the registry knows about one game (games/&lt;id&gt;.json of the components repository): how to start it and the defaults of
 * a shortcut for it, for the game as a whole and for ranges of its versions. The file format is described in the
 * repository's README ("Game profiles").
 *
 * A version entry holds, beside its id, label and detectors, only the settings that differ from the game's {@code defaults}
 * (executable, noSteam, args, env, resolution, extras); {@link #effective} merges the two.
 */
public final class GameProfile {
    private static final String TAG = "GameProfile";
    public static final String STATUS_WORKS = "works";
    public static final String STATUS_UNTESTED = "untested";
    public static final String STATUS_BROKEN = "broken";

    /**
     * The shortcut extras a profile may set. The same list is in the repository's scripts/games/validate.py; a key that is
     * not here is dropped when a profile is read, so a registry file can never reach the shortcut's path or launch options.
     */
    public static final Set<String> ALLOWED_EXTRAS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "graphicsFilterMode", "graphicsSharpness", "graphicsPostFXMode", "graphicsColorMode",
            "fullscreenStretched", "simTouchScreen", "touchInputMode", "linuxTouchMode", "linuxNoProot", "lsfgLayer", "lsfgMultiplier", "lsfgFlowScale", "steamMinimal", "fileCache", "hudMode",
            "perfPriority", "perfPrimeCores", "perfCpuHints")));

    /** What a game runs on: Wine (a Windows exe) or a Linux container (a native program). */
    public enum Platform { WINDOWS, LINUX }

    /** Whether a game is started without Steam by default, and the argument that makes it so ("-nosteam"). */
    public static final class NoSteam {
        public final boolean enabled;
        public final String arg;

        NoSteam(boolean enabled, String arg) {
            this.enabled = enabled;
            this.arg = arg;
        }
    }

    /**
     * Where a game keeps its user data (settings, mods): the launch argument that moves it ({@code -userpath <dir>}) and the folders of
     * that directory that are links to folders in the game's own folder. Both sides are relative: a link name to the directory the argument
     * names, a target to the game's folder. Whatever is not a link stays in the directory, which is on the app's internal storage.
     */
    public static final class UserData {
        public final String arg;
        /** Link name (in the user-data directory) to target (in the game's folder), in the order the profile gives them. */
        public final Map<String, String> links;

        UserData(String arg, Map<String, String> links) {
            this.arg = arg;
            this.links = Collections.unmodifiableMap(links);
        }
    }

    /** The launch settings of a game or of one of its versions; null / empty where nothing is said. */
    public static final class Settings {
        /** Relative to the game's folder. */
        public String executable;
        public NoSteam noSteam;
        public List<String> args;
        /** A null value removes the key of the settings it is merged over. */
        public final Map<String, String> env = new LinkedHashMap<>();
        /** "native" or "WxH". */
        public String resolution;
        public final Map<String, String> extras = new LinkedHashMap<>();
        /** Null where the profile says nothing; one that is set replaces an earlier one. */
        public UserData userData;

        Settings copy() {
            Settings copy = new Settings();
            copy.executable = executable;
            copy.noSteam = noSteam;
            copy.args = args == null ? null : new ArrayList<>(args);
            copy.env.putAll(env);
            copy.resolution = resolution;
            copy.extras.putAll(extras);
            copy.userData = userData;
            return copy;
        }
    }

    public static final class FileCheck {
        public final String path;
        /** -1 when the size is not checked. */
        public final long size;
        /** Lower-case hex, or null. */
        public final String sha256;

        FileCheck(String path, long size, String sha256) {
            this.path = path;
            this.size = size;
            this.sha256 = sha256;
        }
    }

    /** A version number found with a regular expression in the first or the last bytes of a small file. */
    public static final class VersionFile {
        public final String path;
        /** How many bytes to read from the start (head) or the end (tail); one of the two is 0. */
        public final int head;
        public final int tail;
        public final Pattern regex;
        public final String from;
        public final String until;

        VersionFile(String path, int head, int tail, Pattern regex, String from, String until) {
            this.path = path;
            this.head = head;
            this.tail = tail;
            this.regex = regex;
            this.from = from;
            this.until = until;
        }
    }

    /** How a version is recognised; it matches when any of the three detectors does. */
    public static final class Match {
        /** Steam build id range, from inclusive, until exclusive; null for no bound. */
        public final Long buildFrom;
        public final Long buildUntil;
        public final boolean hasBuildRange;
        /** Every listed file must be there with the size and hash given. */
        public final List<FileCheck> files;
        public final VersionFile versionFile;

        Match(Long buildFrom, Long buildUntil, boolean hasBuildRange, List<FileCheck> files, VersionFile versionFile) {
            this.buildFrom = buildFrom;
            this.buildUntil = buildUntil;
            this.hasBuildRange = hasBuildRange;
            this.files = files;
            this.versionFile = versionFile;
        }
    }

    /**
     * Where a version's files come from on Steam: a branch of the app (its manifests are in the client's appinfo) and/or manifest ids
     * for single depots (a build the client no longer offers as a branch). Either may be empty.
     */
    public static final class SteamSource {
        public final String branch;
        /** Depot id to manifest id. */
        public final Map<Long, String> manifests;
        /** What the version is called on the download screen when the profile's label is not specific enough ("0.39.4"); "" for none. */
        public final String label;
        /** The installed size of the manifests in bytes when Steam's own data does not give it (a build that is no branch any more); 0 for unknown. */
        public final long size;

        SteamSource(String branch, Map<Long, String> manifests, String label, long size) {
            this.branch = branch == null ? "" : branch;
            this.manifests = Collections.unmodifiableMap(manifests);
            this.label = label == null ? "" : label;
            this.size = size;
        }

        public boolean isEmpty() {
            return branch.isEmpty() && manifests.isEmpty();
        }
    }

    public static final class Version {
        public final String id;
        public final String label;
        public final String status;
        public final String notes;
        public final String testedOn;
        /** The version used when none is recognised. */
        public final boolean isDefault;
        /** Null when the version is only chosen by hand (or as the default). */
        public final Match match;
        public final Settings settings;
        /** What this version changes on one platform only ("windows" / "linux" object of the version); empty when nothing. */
        public final Settings windowsSettings;
        public final Settings linuxSettings;
        /** The ids of the container configs (containers/index.json) that work for this version. */
        public final List<String> containers;
        /** The config a new shortcut gets when the device has no entry in {@link #preferredBySoc}; null when {@link #containers} is empty. */
        public final String preferredContainer;
        /** Processor family (socs.json) to the config that suits it best. */
        public final Map<String, String> preferredBySoc;
        /** Steam source for both platforms and for each one; see {@link #steamSource}. Null when the version names none. */
        private final SteamSource steamAll, steamWindows, steamLinux;
        /** The platform this version runs best on ("preferredPlatform" of the version), or null when the profile does not say. */
        public final Platform preferredPlatform;

        /** The Steam branch and manifests of this version on a platform (the platform's own entry wins), or null when it has none. */
        public SteamSource steamSource(Platform platform) {
            SteamSource own = platform == Platform.LINUX ? steamLinux : steamWindows;
            if (own != null && !own.isEmpty()) return own;
            return steamAll != null && !steamAll.isEmpty() ? steamAll : null;
        }

        Version(String id, String label, String status, String notes, String testedOn, boolean isDefault, Match match, Settings settings,
                Settings windowsSettings, Settings linuxSettings,
                List<String> containers, String preferredContainer, Map<String, String> preferredBySoc,
                SteamSource steamAll, SteamSource steamWindows, SteamSource steamLinux, Platform preferredPlatform) {
            this.preferredPlatform = preferredPlatform;
            this.steamAll = steamAll;
            this.steamWindows = steamWindows;
            this.steamLinux = steamLinux;
            this.id = id;
            this.label = label;
            this.status = status;
            this.notes = notes;
            this.testedOn = testedOn;
            this.isDefault = isDefault;
            this.match = match;
            this.settings = settings;
            this.windowsSettings = windowsSettings;
            this.linuxSettings = linuxSettings;
            this.containers = Collections.unmodifiableList(containers);
            this.preferredContainer = preferredContainer;
            this.preferredBySoc = Collections.unmodifiableMap(preferredBySoc);
        }
    }

    public final String id;
    public final String name;
    /** The Steam app id, or "" for a game that is not on Steam. */
    public final String steamAppId;
    public final String steamInstallDir;
    /** The game's exes on Windows, relative to the game's folder ("Bin64/BeamNG.drive.x64.exe"); how a picked exe is recognised. */
    public final List<String> windowsExecutables;
    /** The game's programs on Linux, relative to the game's folder ("BinLinux/BeamNG.drive.x64"); how a picked Linux program is recognised. */
    public final List<String> linuxExecutables;
    public final Settings defaults;
    /** What the game changes on one platform only (the "defaults" of its "windows" / "linux" object). */
    public final Settings windowsDefaults;
    public final Settings linuxDefaults;
    public final List<Version> versions;
    /** The on-screen controls the game is played with, installed with its shortcut and selected by default; null when the profile has none. */
    public final Controls controls;

    /** A revisioned group of named layouts and their shared icons. */
    public static final class Controls {
        public final String gameId;
        public final String name;
        public final int revision;
        public final String layout;
        public final Map<String, byte[]> icons;
        public final List<ControlLayout> layouts;

        Controls(String gameId, int revision, Map<String, byte[]> icons, List<ControlLayout> layouts, ControlLayout selected) {
            this.gameId = gameId;
            this.name = selected.name;
            this.revision = revision;
            this.layout = selected.layout;
            this.icons = Collections.unmodifiableMap(icons);
            this.layouts = Collections.unmodifiableList(layouts);
        }
    }

    public static final class ControlLayout {
        public final String name;
        public final String layout;

        ControlLayout(String name, String layout) {
            this.name = name;
            this.layout = layout;
        }
    }

    private static final Set<String> CONTROL_TYPES = new HashSet<>(Arrays.asList("BUTTON", "D_PAD", "STICK", "RANGE_BUTTON", "TRACKPAD"));

    /** Null (and logged) unless the whole layout is well formed: known element types, known bindings, sane sizes and positions. */
    static Controls controls(String gameId, JSONObject object) {
        if (object == null) return null;
        try {
            int revision = object.optInt("revision", 0);
            if (revision < 1) return null;
            Map<String, byte[]> icons = new LinkedHashMap<>();
            JSONObject images = object.optJSONObject("icons");
            if (object.has("icons") && images == null) return null;
            if (images != null) {
                if (images.length() > 40) return null;
                Iterator<String> keys = images.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    String encoded = images.getString(key);
                    if (!key.matches("[a-z0-9_-]{1,32}") || encoded.length() > 87384) return null;
                    byte[] data = Base64.getDecoder().decode(encoded);
                    if (!validControlPng(data)) return null;
                    icons.put(key, data);
                }
            }
            JSONArray entries = object.optJSONArray("layouts");
            if (object.has("layouts") && entries == null) return null;
            if (entries == null && object.has("layout")) {
                entries = new JSONArray();
                entries.put(object);
            }
            if (entries == null || entries.length() == 0 || entries.length() > 40) return null;
            List<ControlLayout> layouts = new ArrayList<>();
            Set<String> names = new HashSet<>();
            ControlLayout selected = null;
            for (int n = 0; n < entries.length(); n++) {
                JSONObject entry = entries.getJSONObject(n);
                String name = entry.optString("name", "");
                JSONObject layout = entry.optJSONObject("layout");
                if (!name.matches("[A-Za-z0-9][A-Za-z0-9 ._+()-]{0,39}") || !names.add(name) || layout == null) return null;
                JSONArray elements = layout.optJSONArray("elements");
                if (elements == null || elements.length() == 0 || elements.length() > 64) return null;
                for (int i = 0; i < elements.length(); i++) {
                    JSONObject element = elements.getJSONObject(i);
                    String type = element.getString("type");
                    if (!CONTROL_TYPES.contains(type)) return null;
                    com.winlator.cmod.inputcontrols.ControlElement.Shape.valueOf(element.getString("shape"));
                    element.getBoolean("toggleSwitch");
                    int iconId = element.getInt("iconId");
                    if (iconId < 0 || iconId > 39 || element.getString("text").length() > 24) return null;
                    JSONArray bindings = element.getJSONArray("bindings");
                    if (bindings.length() != 4) return null;
                    for (int b = 0; b < 4; b++) com.winlator.cmod.inputcontrols.Binding.valueOf(bindings.getString(b));
                    if (element.has("icon") && !icons.containsKey(element.getString("icon"))) return null;
                    if (element.has("iconRotates")) {
                        if (!"STICK".equals(type)) return null;
                        element.getBoolean("iconRotates");
                    }
                    if (element.has("holdButton")) {
                        if (!"TRACKPAD".equals(type)) return null;
                        com.winlator.cmod.inputcontrols.Binding.valueOf(element.getString("holdButton"));
                    }
                    double scale = element.getDouble("scale");
                    double x = element.getDouble("x"), y = element.getDouble("y");
                    if (!(scale > 0 && scale <= 3) || !(x >= 0 && x <= 1) || !(y >= 0 && y <= 1)) return null;
                }
                ControlLayout item = new ControlLayout(name, layout.toString());
                layouts.add(item);
                if (entry.optBoolean("default", false)) {
                    if (selected != null) return null;
                    selected = item;
                }
            }
            if (selected == null) selected = layouts.get(0);
            return new Controls(gameId, revision, icons, layouts, selected);
        }
        catch (JSONException | IllegalArgumentException e) {
            Log.w(TAG, "Bad controls layout in a game profile", e);
            return null;
        }
    }

    private static boolean validControlPng(byte[] data) {
        byte[] signature = {(byte)137, 80, 78, 71, 13, 10, 26, 10};
        if (data.length < 33 || data.length > 65536) return false;
        for (int i = 0; i < signature.length; i++) if (data[i] != signature[i]) return false;
        if (data[8] != 0 || data[9] != 0 || data[10] != 0 || data[11] != 13 ||
                data[12] != 'I' || data[13] != 'H' || data[14] != 'D' || data[15] != 'R') return false;
        int width = java.nio.ByteBuffer.wrap(data, 16, 4).getInt();
        int height = java.nio.ByteBuffer.wrap(data, 20, 4).getInt();
        return width >= 16 && width <= 512 && height >= 16 && height <= 512;
    }

    private GameProfile(String id, String name, String steamAppId, String steamInstallDir, List<String> windowsExecutables,
                        List<String> linuxExecutables, Settings defaults, Settings windowsDefaults, Settings linuxDefaults,
                        List<Version> versions, Controls controls) {
        this.id = id;
        this.name = name;
        this.steamAppId = steamAppId;
        this.steamInstallDir = steamInstallDir;
        this.windowsExecutables = Collections.unmodifiableList(windowsExecutables);
        this.linuxExecutables = Collections.unmodifiableList(linuxExecutables);
        this.defaults = defaults;
        this.windowsDefaults = windowsDefaults;
        this.linuxDefaults = linuxDefaults;
        this.versions = Collections.unmodifiableList(versions);
        this.controls = controls;
    }

    public Version version(String versionId) {
        if (versionId == null) return null;
        for (Version version : versions) if (version.id.equals(versionId)) return version;
        return null;
    }

    public Version defaultVersion() {
        for (Version version : versions) if (version.isDefault) return version;
        return null;
    }

    /** The programs that identify the game on a platform. */
    public List<String> executables(Platform platform) {
        return platform == Platform.LINUX ? linuxExecutables : windowsExecutables;
    }

    /** Whether the game has anything for the platform (programs to recognise it by, or a container config of that kind is up to the catalog). */
    public boolean supports(Platform platform) {
        return !executables(platform).isEmpty();
    }

    /** The game's defaults with the version's settings laid over them, for Wine (the version may be null). */
    public Settings effective(Version version) {
        return effective(version, Platform.WINDOWS);
    }

    /** The shared defaults, then the platform's, then the version's, then the version's own for the platform. */
    public Settings effective(Version version, Platform platform) {
        Settings merged = defaults.copy();
        overlay(merged, platform == Platform.LINUX ? linuxDefaults : windowsDefaults);
        if (version == null) return merged;
        overlay(merged, version.settings);
        overlay(merged, platform == Platform.LINUX ? version.linuxSettings : version.windowsSettings);
        return merged;
    }

    private static void overlay(Settings merged, Settings over) {
        if (over.executable != null) merged.executable = over.executable;
        if (over.noSteam != null) merged.noSteam = over.noSteam;
        if (over.args != null) merged.args = new ArrayList<>(over.args);
        if (over.resolution != null) merged.resolution = over.resolution;
        if (over.userData != null) merged.userData = over.userData;
        for (Map.Entry<String, String> entry : over.env.entrySet()) {
            if (entry.getValue() == null) merged.env.remove(entry.getKey());
            else merged.env.put(entry.getKey(), entry.getValue());
        }
        for (Map.Entry<String, String> entry : over.extras.entrySet()) {
            if (entry.getValue() == null) merged.extras.remove(entry.getKey());
            else merged.extras.put(entry.getKey(), entry.getValue());
        }
    }

    /** Reads a game file; null when it is not one (the reason is logged). Entries that cannot be read are dropped, not fatal. */
    public static GameProfile parse(String text) {
        try {
            JSONObject root = new JSONObject(text);
            String id = root.getString("id");
            if (!id.matches("[A-Za-z0-9][A-Za-z0-9._-]*")) return null;
            JSONObject steam = root.optJSONObject("steam");
            long steamId = steam == null ? 0 : steam.optLong("appId", 0);
            String appId = steamId == 0 ? "" : String.valueOf(steamId);
            String installDir = steam == null ? "" : steam.optString("installDir", "");
            List<String> executables = new ArrayList<>();
            JSONObject windows = root.optJSONObject("windows");
            JSONArray exes = windows == null ? null : windows.optJSONArray("executables");
            for (int i = 0; exes != null && i < exes.length(); i++) if (relative(exes.optString(i))) executables.add(exes.optString(i));
            List<String> linuxExecutables = new ArrayList<>();
            JSONObject linux = root.optJSONObject("linux");
            JSONArray linuxExes = linux == null ? null : linux.optJSONArray("executables");
            for (int i = 0; linuxExes != null && i < linuxExes.length(); i++) if (relative(linuxExes.optString(i))) linuxExecutables.add(linuxExes.optString(i));
            Settings defaults = settings(root.optJSONObject("defaults"));
            Settings windowsDefaults = settings(windows == null ? null : windows.optJSONObject("defaults"));
            Settings linuxDefaults = settings(linux == null ? null : linux.optJSONObject("defaults"));
            // A game that lists no Wine programs but names one executable in its defaults is a Linux game (older files).
            if (linuxExecutables.isEmpty() && executables.isEmpty() && linux == null && defaults.executable != null) linuxExecutables.add(defaults.executable);
            List<Version> versions = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            JSONArray array = root.optJSONArray("versions");
            for (int i = 0; array != null && i < array.length(); i++) {
                Version version = version(array.optJSONObject(i));
                if (version == null || !seen.add(version.id)) continue;
                versions.add(version);
            }
            Controls parsedControls = controls(id, root.optJSONObject("controls"));
            if (root.has("controls") && parsedControls == null) Log.w(TAG, "Invalid controls group for " + id);
            return new GameProfile(id, root.optString("name", id), appId, installDir, executables, linuxExecutables, defaults, windowsDefaults, linuxDefaults, versions, parsedControls);
        }
        catch (JSONException e) {
            Log.w(TAG, "Not a game profile", e);
            return null;
        }
    }

    private static Version version(JSONObject object) {
        if (object == null) return null;
        String id = object.optString("id", "");
        if (!id.matches("[A-Za-z0-9][A-Za-z0-9._-]*")) return null;
        String status = object.optString("status", STATUS_UNTESTED);
        if (!status.equals(STATUS_WORKS) && !status.equals(STATUS_BROKEN)) status = STATUS_UNTESTED;
        return new Version(id, object.optString("label", id), status, object.optString("notes", ""), object.optString("testedOn", ""),
                object.optBoolean("default", false), match(object.optJSONObject("match")), settings(object),
                settings(object.optJSONObject("windows")), settings(object.optJSONObject("linux")),
                ids(object.optJSONArray("containers")), configId(object.optString("preferredContainer", "")), preferred(object.optJSONObject("preferredBySoc")),
                steamSource(object.optJSONObject("steam")), steamSource(steamNode(object, "windows")), steamSource(steamNode(object, "linux")),
                "linux".equals(object.optString("preferredPlatform")) ? Platform.LINUX : "windows".equals(object.optString("preferredPlatform")) ? Platform.WINDOWS : null);
    }

    private static JSONObject steamNode(JSONObject version, String platform) {
        JSONObject platformNode = version.optJSONObject(platform);
        return platformNode == null ? null : platformNode.optJSONObject("steam");
    }

    /** {"branch": "public", "manifests": {"284161": "7188555249273500625"}}; unusable entries are dropped. */
    private static SteamSource steamSource(JSONObject object) {
        if (object == null) return null;
        String branch = object.optString("branch", "");
        if (!branch.matches("[A-Za-z0-9][A-Za-z0-9._ -]{0,63}")) branch = "";
        Map<Long, String> manifests = new LinkedHashMap<>();
        JSONObject node = object.optJSONObject("manifests");
        if (node != null) {
            Iterator<String> keys = node.keys();
            while (keys.hasNext()) {
                String depot = keys.next();
                String manifest = node.optString(depot, "");
                if (depot.matches("[0-9]{1,10}") && manifest.matches("[0-9]{1,20}")) manifests.put(Long.parseLong(depot), manifest);
            }
        }
        String label = object.optString("label", "").trim();
        if (label.length() > 40 || label.matches(".*[\\p{Cntrl}].*")) label = "";
        return new SteamSource(branch, manifests, label, Math.max(0, object.optLong("size", 0)));
    }

    private static String configId(String id) {
        return id.matches("[A-Za-z0-9][A-Za-z0-9._-]*") ? id : null;
    }

    private static List<String> ids(JSONArray array) {
        List<String> ids = new ArrayList<>();
        for (int i = 0; array != null && i < array.length(); i++) if (configId(array.optString(i)) != null) ids.add(array.optString(i));
        return ids;
    }

    private static Map<String, String> preferred(JSONObject object) {
        Map<String, String> map = new LinkedHashMap<>();
        if (object == null) return map;
        Iterator<String> keys = object.keys();
        while (keys.hasNext()) {
            String soc = keys.next();
            if (configId(soc) != null && configId(object.optString(soc)) != null) map.put(soc, object.optString(soc));
        }
        return map;
    }

    private static Match match(JSONObject object) {
        if (object == null) return null;
        Long from = null, until = null;
        boolean hasBuild = false;
        JSONObject build = object.optJSONObject("steamBuildId");
        if (build != null) {
            hasBuild = true;
            if (build.has("from")) from = build.optLong("from");
            if (build.has("until")) until = build.optLong("until");
        }
        List<FileCheck> files = new ArrayList<>();
        JSONArray array = object.optJSONArray("files");
        for (int i = 0; array != null && i < array.length(); i++) {
            JSONObject file = array.optJSONObject(i);
            if (file == null || !relative(file.optString("path", ""))) continue;
            long size = file.has("size") ? file.optLong("size", -1) : -1;
            String sha = file.optString("sha256", "").toLowerCase();
            if (!sha.matches("[0-9a-f]{64}")) sha = null;
            if (size < 0 && sha == null) continue;
            files.add(new FileCheck(file.optString("path"), size, sha));
        }
        VersionFile versionFile = null;
        JSONObject vf = object.optJSONObject("versionFile");
        if (vf != null && relative(vf.optString("path", ""))) {
            int head = Math.max(0, Math.min(65536, vf.optInt("head", 0)));
            int tail = Math.max(0, Math.min(65536, vf.optInt("tail", 0)));
            if ((head > 0) != (tail > 0)) {
                try {
                    versionFile = new VersionFile(vf.optString("path"), head, tail, Pattern.compile(vf.optString("regex", "")),
                            vf.optString("from", ""), vf.optString("until", ""));
                }
                catch (PatternSyntaxException e) {
                    Log.w(TAG, "Bad version regex in " + vf.optString("path"), e);
                }
            }
        }
        if (!hasBuild && files.isEmpty() && versionFile == null) return null;
        return new Match(from, until, hasBuild, files, versionFile);
    }

    private static Settings settings(JSONObject object) {
        Settings settings = new Settings();
        if (object == null) return settings;
        String executable = object.optString("executable", "");
        if (relative(executable)) settings.executable = executable;
        JSONObject noSteam = object.optJSONObject("noSteam");
        if (noSteam != null) {
            String arg = noSteam.optString("arg", "");
            if (!arg.isEmpty()) settings.noSteam = new NoSteam(noSteam.optBoolean("default", false), arg);
        }
        JSONArray args = object.optJSONArray("args");
        if (args != null) {
            settings.args = new ArrayList<>();
            for (int i = 0; i < args.length(); i++) settings.args.add(args.optString(i));
        }
        String resolution = object.optString("resolution", "");
        if (resolution.equals("native") || resolution.matches("\\d{3,5}x\\d{3,5}")) settings.resolution = resolution;
        readMap(object.optJSONObject("env"), settings.env, null);
        readMap(object.optJSONObject("extras"), settings.extras, ALLOWED_EXTRAS);
        settings.userData = userData(object.optJSONObject("userData"));
        return settings;
    }

    /** "arg" is the launch argument (a word that starts with a dash); "links" maps a name in the user-data directory to a folder of the game's. Null when it is not usable. */
    private static UserData userData(JSONObject object) {
        if (object == null) return null;
        String arg = object.optString("arg", "");
        if (!arg.matches("-[A-Za-z][A-Za-z0-9_-]*")) {
            Log.w(TAG, "Not a usable user-data argument: " + arg);
            return null;
        }
        Map<String, String> links = new LinkedHashMap<>();
        JSONObject given = object.optJSONObject("links");
        if (given != null) {
            Iterator<String> names = given.keys();
            while (names.hasNext()) {
                String name = names.next();
                String target = given.optString(name, "");
                if (relative(name) && relative(target)) links.put(name, target);
                else Log.w(TAG, "Not a usable user-data link: " + name + " -> " + target);
            }
        }
        return new UserData(arg, links);
    }

    private static void readMap(JSONObject object, Map<String, String> into, Set<String> allowed) {
        if (object == null) return;
        Iterator<String> keys = object.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (allowed != null && !allowed.contains(key)) {
                Log.w(TAG, "Not an allowed setting of a game profile: " + key);
                continue;
            }
            if (allowed == null && !key.matches("[A-Za-z_][A-Za-z0-9_]*")) continue;
            if (!object.isNull(key) && (key.equals("touchInputMode") || key.equals("linuxTouchMode"))) {
                String value = object.optString(key);
                boolean valid = Arrays.asList(key.equals("linuxTouchMode") ? "native" : "touchscreen",
                        "touchpad", "mouse").contains(value);
                if (!valid) {
                    Log.w(TAG, "Invalid game profile setting: " + key + "=" + value);
                    continue;
                }
            }
            into.put(key, object.isNull(key) ? null : object.optString(key));
        }
    }

    /** A path in the game's folder: relative, going nowhere else. */
    static boolean relative(String path) {
        return path != null && !path.isEmpty() && !path.startsWith("/") && !path.contains("..") && !path.contains("\\");
    }
}
