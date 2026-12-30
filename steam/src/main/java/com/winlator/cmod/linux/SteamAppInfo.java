package com.winlator.cmod.linux;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What Steam's {@code appcache/appinfo.vdf} says about one app: its depots (with platform, language, DLC) and, per branch, the manifest
 * of every depot. This is the source of the versions a user can download.
 */
public final class SteamAppInfo {
    /** The manifest a depot has on one branch. Sizes are 0 when Steam does not give them. */
    public static final class Manifest {
        public final String gid;
        public final long size;
        public final long download;

        Manifest(String gid, long size, long download) {
            this.gid = gid;
            this.size = size;
            this.download = download;
        }
    }

    public static final class Depot {
        public final long id;
        /** Comma separated, empty for every platform. */
        public final String osList;
        /** Empty for every language. */
        public final String language;
        public final long dlcAppId;
        /** Non-zero: the content belongs to another app (shared redistributables) and is not downloaded here. */
        public final long fromApp;
        /** Branch name to manifest. */
        public final Map<String, Manifest> manifests;

        Depot(long id, String osList, String language, long dlcAppId, long fromApp, Map<String, Manifest> manifests) {
            this.id = id;
            this.osList = osList;
            this.language = language;
            this.dlcAppId = dlcAppId;
            this.fromApp = fromApp;
            this.manifests = manifests;
        }

        public boolean forPlatform(String platform) {
            if (osList.isEmpty()) return true;
            for (String os : osList.split(",")) {
                if (os.trim().equalsIgnoreCase(platform)) return true;
            }
            return false;
        }
    }

    /** One way Steam starts the app (`config.launch.N`): the program, its arguments, and the platforms and bitness it is for. */
    public static final class Launch {
        public final String executable;
        public final String arguments;
        /** Comma separated and lower case, empty for every platform. */
        public final String osList;
        /** "32" or "64", empty when the entry does not say. */
        public final String osArch;
        /** The branch the entry is for ("betakey"), empty for every branch. */
        public final String branch;
        /** What the entry starts ("default", "none", "config", "editor", ...), empty when it does not say. */
        public final String type;

        Launch(String executable, String arguments, String osList, String osArch, String branch, String type) {
            this.branch = branch;
            this.type = type;
            this.executable = executable;
            this.arguments = arguments;
            this.osList = osList;
            this.osArch = osArch;
        }

        public boolean forPlatform(String platform) {
            if (osList.isEmpty()) return true;
            for (String os : osList.split(",")) {
                if (os.trim().equalsIgnoreCase(platform)) return true;
            }
            return false;
        }
    }

    public static final class Branch {
        public final String name;
        public final long buildId;
        /** Seconds since the epoch, 0 when unknown. */
        public final long updated;
        public final boolean passwordRequired;
        /** What Steam shows next to the branch name, empty when none. */
        public final String description;

        Branch(String name, long buildId, long updated, boolean passwordRequired, String description) {
            this.description = description;
            this.name = name;
            this.buildId = buildId;
            this.updated = updated;
            this.passwordRequired = passwordRequired;
        }
    }

    public final long appId;
    public final String name;
    public final String installDir;
    /** The store type ("Game", "DLC", "Tool", "Application", ...), empty when unknown. */
    public final String type;
    /** The platforms the store page lists for the app (`common.oslist`, lower case, comma separated), empty when it lists none. */
    public final String appOsList;
    public final List<Depot> depots;
    public final Map<String, Branch> branches;
    /** How Steam starts the app (`config.launch`), empty when the data has none (tools, DLC). */
    public final List<Launch> launch;

    private SteamAppInfo(long appId, String name, String installDir, String type, String appOsList, List<Depot> depots, Map<String, Branch> branches, List<Launch> launch) {
        this.appId = appId;
        this.type = type;
        this.appOsList = appOsList;
        this.name = name;
        this.installDir = installDir;
        this.depots = Collections.unmodifiableList(depots);
        this.branches = Collections.unmodifiableMap(branches);
        this.launch = Collections.unmodifiableList(launch);
    }

    /**
     * Whether Steam can start the app on [platform]: true when some launch entry is for it (an entry that names no platform is for all of them), and also when the data has
     * no launch entries at all (then nothing is known and the other rules decide).
     */
    public boolean hasLaunchFor(String platform) {
        if (launch.isEmpty()) return true;
        for (Launch entry : launch) {
            if (entry.forPlatform(platform)) return true;
        }
        return false;
    }

    /**
     * The app data, kept in memory so several apps can be read from it. Two layouts: the single file {@code appcache/appinfo.vdf} (one string
     * table for all apps, 60 bytes before each app's data), and the folder {@code appcache/appinfo/appinfo_XX.vdf} that newer Steam clients
     * write instead (every file has its own apps and string table, 20 bytes, the data's SHA-1, before each app's data).
     */
    public static final class Store {
        /** Where one app's key-value data is: its file's bytes and string table, the offset and the length. */
        private static final class Entry {
            final byte[] data;
            final String[] strings;
            final int offset;
            final int length;

            Entry(byte[] data, String[] strings, int offset, int length) {
                this.data = data;
                this.strings = strings;
                this.offset = offset;
                this.length = length;
            }
        }

        private final Map<Long, Entry> entries = new LinkedHashMap<>();

        private Store() {
        }

        private static Store single(byte[] data) throws IOException {
            Store store = new Store();
            store.addSingle(data);
            return store;
        }

        private void addSingle(byte[] data) throws IOException {
            if (data.length < 16) throw new IOException("appinfo.vdf is too short");
            ByteBuffer head = SteamVdf.little(data, 0, 16);
            long magic = head.getInt() & 0xffffffffL;
            // 0x07564429 is the format with a string table (version 41); older versions inline the keys.
            if ((magic & 0xffffff00L) != 0x07564400L || (magic & 0xff) < 41) throw new IOException("Unsupported appinfo.vdf version " + Long.toHexString(magic));
            if ((magic & 0xff) >= 42) {
                addShard(data);
                return;
            }
            head.getInt();
            long tableOffset = head.getLong();
            if (tableOffset < 16 || tableOffset + 4 > data.length) throw new IOException("Bad string table offset");
            ByteBuffer table = SteamVdf.little(data, (int) tableOffset, data.length - (int) tableOffset);
            int count = table.getInt();
            if (count < 0 || count > data.length) throw new IOException("Bad string table size");
            String[] strings = new String[count];
            for (int i = 0; i < count; i++) strings[i] = SteamVdf.cString(table);
            int offset = 16;
            while (offset + 8 <= tableOffset) {
                ByteBuffer entry = SteamVdf.little(data, offset, 8);
                long id = entry.getInt() & 0xffffffffL;
                int size = entry.getInt();
                if (id == 0) break;
                if (size < 0 || offset + 8L + size > tableOffset) throw new IOException("Bad app entry for " + id);
                // 60 bytes precede the data: state, update time, token, sha1, change number, data sha1.
                if (size < 60) throw new IOException("Short entry for " + id);
                entries.put(id, new Entry(data, strings, offset + 8 + 60, size - 60));
                offset += 8 + size;
            }
        }

        /**
         * One file of the folder layout: a 36-byte header (magic, universe, file number, file count, app count, size of the app table, string count,
         * size of the strings, size of all app data), one 80-byte record per app (the app id at 8, the size of its data at 16), then the strings
         * (preceded by 8 bytes), then each app's data in the records' order, each with a SHA-1 of 20 bytes in front.
         */
        private void addShard(byte[] data) throws IOException {
            if (data.length < 0x24) throw new IOException("appinfo file is too short");
            ByteBuffer head = SteamVdf.little(data, 0, 0x24);
            head.position(0x10);
            int apps = head.getInt();
            int tableSize = head.getInt();
            int stringCount = head.getInt();
            int stringBytes = head.getInt();
            int bodyBytes = head.getInt();
            if (apps < 0 || tableSize != apps * 80 || stringCount < 0 || stringBytes < 0 || bodyBytes < 0
                || 0x24L + tableSize + stringBytes + bodyBytes > data.length) throw new IOException("Bad appinfo file header");
            int stringStart = data.length - bodyBytes - stringBytes;
            if (stringStart < 0x24 + tableSize) throw new IOException("Bad appinfo file layout");
            ByteBuffer table = SteamVdf.little(data, stringStart, stringBytes);
            String[] strings = new String[stringCount];
            for (int i = 0; i < stringCount; i++) strings[i] = SteamVdf.cString(table);
            int body = data.length - bodyBytes;
            for (int i = 0; i < apps; i++) {
                ByteBuffer record = SteamVdf.little(data, 0x24 + i * 80, 80);
                int at = record.position();
                long id = record.getInt(at + 8) & 0xffffffffL;
                int size = record.getInt(at + 16);
                if (size < 20 || (long) body + size > data.length) throw new IOException("Bad app entry for " + id);
                entries.put(id, new Entry(data, strings, body + 20, size - 20));
                body += size;
            }
        }

        public static Store open(File file) throws IOException {
            return single(Files.readAllBytes(file.toPath()));
        }

        public static Store open(byte[] data) throws IOException {
            return single(data);
        }

        /** The folder layout: every {@code appinfo_*.vdf} in it. */
        public static Store openDirectory(File directory) throws IOException {
            File[] files = directory.listFiles((dir, name) -> name.startsWith("appinfo_") && name.endsWith(".vdf"));
            if (files == null || files.length == 0) throw new IOException("No appinfo files in " + directory);
            Store store = new Store();
            for (File file : files) store.addShard(Files.readAllBytes(file.toPath()));
            return store;
        }

        public boolean has(long appId) {
            return entries.containsKey(appId);
        }

        /** Null when the file has no entry for the app (the client never fetched it). */
        public SteamAppInfo app(long appId) throws IOException {
            Entry entry = entries.get(appId);
            if (entry == null) return null;
            ByteBuffer body = SteamVdf.little(entry.data, entry.offset, entry.length);
            Map<String, Object> root = SteamVdf.readMap(body, entry.strings);
            Map<String, Object> app = SteamVdf.map(root, "appinfo");
            if (app == null) return null;
            return parse(appId, app);
        }
    }

    public static Store open(File file) throws IOException {
        return Store.open(file);
    }

    /** The app data of the Steam client's {@code appcache} folder, in whichever layout the client wrote (null when it wrote neither). */
    public static Store openCache(File appcache) throws IOException {
        File single = new File(appcache, "appinfo.vdf");
        File folder = new File(appcache, "appinfo");
        if (folder.isDirectory() && (!single.isFile() || newer(folder, single))) return Store.openDirectory(folder);
        return single.isFile() ? Store.open(single) : null;
    }

    private static boolean newer(File folder, File file) {
        File[] files = folder.listFiles();
        long newest = 0;
        if (files != null) for (File f : files) newest = Math.max(newest, f.lastModified());
        return newest > file.lastModified();
    }

    /** The app data from a tree of maps and strings (what Steam's product info service sends, as a tree instead of appinfo.vdf's bytes). */
    public static SteamAppInfo fromTree(long appId, Map<String, Object> app) {
        return parse(appId, app);
    }

    public List<String> osList() {
        List<String> result = new ArrayList<>();
        for (String name : new String[]{"windows", "linux"}) {
            for (Depot depot : depots) {
                if (depot.fromApp == 0 && depot.dlcAppId == 0 && !depot.osList.isEmpty() && depot.forPlatform(name)) {
                    result.add(name);
                    break;
                }
            }
        }
        return result;
    }

    private static SteamAppInfo parse(long appId, Map<String, Object> app) {
        Map<String, Object> depotNode = SteamVdf.map(app, "depots");
        List<Depot> depots = new ArrayList<>();
        Map<String, Branch> branches = new LinkedHashMap<>();
        if (depotNode != null) {
            for (Map.Entry<String, Object> entry : depotNode.entrySet()) {
                if (!(entry.getValue() instanceof Map) || !isNumber(entry.getKey())) continue;
                depots.add(depot(Long.parseLong(entry.getKey()), SteamVdf.map(depotNode, entry.getKey())));
            }
            Map<String, Object> branchNode = SteamVdf.map(depotNode, "branches");
            if (branchNode != null) {
                for (Map.Entry<String, Object> entry : branchNode.entrySet()) {
                    Map<String, Object> node = SteamVdf.map(branchNode, entry.getKey());
                    if (node == null) continue;
                    branches.put(entry.getKey(), new Branch(entry.getKey(), SteamVdf.number(node, "buildid", 0),
                        SteamVdf.number(node, "timeupdated", 0), SteamVdf.number(node, "pwdrequired", 0) != 0, SteamVdf.string(node, "description", "")));
                }
            }
        }
        Map<String, Object> common = SteamVdf.map(app, "common");
        Map<String, Object> config = SteamVdf.map(app, "config");
        List<Launch> launch = new ArrayList<>();
        Map<String, Object> launchNode = SteamVdf.map(config, "launch");
        if (launchNode != null) {
            for (Map.Entry<String, Object> entry : launchNode.entrySet()) {
                Map<String, Object> node = SteamVdf.map(launchNode, entry.getKey());
                if (node == null) continue;
                Map<String, Object> launchConfig = SteamVdf.map(node, "config");
                String executable = SteamVdf.string(node, "executable", "");
                if (executable.isEmpty()) continue;
                launch.add(new Launch(executable, SteamVdf.string(node, "arguments", ""),
                    SteamVdf.string(launchConfig, "oslist", "").toLowerCase(Locale.ROOT), SteamVdf.string(launchConfig, "osarch", ""),
                    SteamVdf.string(launchConfig, "betakey", ""), SteamVdf.string(node, "type", "")));
            }
        }
        return new SteamAppInfo(appId, SteamVdf.string(common, "name", ""), SteamVdf.string(config, "installdir", ""), SteamVdf.string(common, "type", ""), SteamVdf.string(common, "oslist", "").toLowerCase(Locale.ROOT), depots, branches, launch);
    }

    private static Depot depot(long id, Map<String, Object> node) {
        Map<String, Object> config = SteamVdf.map(node, "config");
        Map<String, Manifest> manifests = new LinkedHashMap<>();
        Map<String, Object> manifestNode = SteamVdf.map(node, "manifests");
        if (manifestNode != null) {
            for (String branch : manifestNode.keySet()) {
                Map<String, Object> entry = SteamVdf.map(manifestNode, branch);
                // Newer files give a plain gid string for the branch, older ones a node with the gid and sizes.
                if (entry != null) {
                    String gid = SteamVdf.string(entry, "gid", "");
                    if (!gid.isEmpty()) manifests.put(branch, new Manifest(gid, SteamVdf.number(entry, "size", 0), SteamVdf.number(entry, "download", 0)));
                }
                else {
                    String gid = SteamVdf.string(manifestNode, branch, "");
                    if (isNumber(gid)) manifests.put(branch, new Manifest(gid, 0, 0));
                }
            }
        }
        return new Depot(id, SteamVdf.string(config, "oslist", "").toLowerCase(Locale.ROOT), SteamVdf.string(config, "language", "").toLowerCase(Locale.ROOT),
            SteamVdf.number(node, "dlcappid", 0), SteamVdf.number(node, "depotfromapp", 0), manifests);
    }

    private static boolean isNumber(String text) {
        if (text == null || text.isEmpty() || text.length() > 19) return false;
        for (int i = 0; i < text.length(); i++) if (text.charAt(i) < '0' || text.charAt(i) > '9') return false;
        return true;
    }
}
