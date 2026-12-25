package com.winlator.cmod.linux;

import com.winlator.cmod.container.Container;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Steam client's offline mode, as the client keeps it: {@code WantsOfflineMode} and {@code SkipOfflineModeWarning} in each account's entry of
 * {@code config/loginusers.vdf}, written before the client starts (the client rewrites the file while it runs, so nothing is changed in a running
 * session).
 *
 * <p>The file is the client's one global setting, but a shortcut's "Offline mode" is the setting of that game's session only. So a shortcut's value
 * is an override: {@link #apply} remembers the flags as they were (the base, the user's own setting), writes the shortcut's value, and the next
 * launch of anything restores the base before it starts. A launch with no setting of its own therefore always starts with the base, and the Steam
 * client started on its own never inherits a game's choice. If the user changes the client's mode during an override session (the file then no
 * longer says what the override wrote), that change is the new base and is kept.
 */
public final class LinuxSteamOffline {
    private LinuxSteamOffline() {}

    private static final Pattern LINE = Pattern.compile("^(\\s*)\"(WantsOfflineMode|SkipOfflineModeWarning)\"(\\s+)\"[01]\"\\s*$");
    private static final Pattern ACCOUNT = Pattern.compile("^\\s*\"(\\d+)\"\\s*$");
    private static final String MARKER = ".skynet/steam-offline-override.tsv";

    /** One account's two flags: "0", "1", or null when the entry has no such line. */
    public static final class Flags {
        public final String wants, skip;
        public Flags(String wants, String skip) { this.wants = wants; this.skip = skip; }
        @Override public boolean equals(Object o) { return o instanceof Flags && eq(wants, ((Flags) o).wants) && eq(skip, ((Flags) o).skip); }
        @Override public int hashCode() { return (wants == null ? 0 : wants.hashCode()) * 31 + (skip == null ? 0 : skip.hashCode()); }
        @Override public String toString() { return wants + "/" + skip; }
        private static boolean eq(String a, String b) { return a == null ? b == null : a.equals(b); }
    }

    /** The flags of every account (by Steam id) in the text of loginusers.vdf. */
    public static Map<String, Flags> read(String vdf) {
        Map<String, Flags> out = new LinkedHashMap<>();
        String account = null, wants = null, skip = null;
        int depth = 0;
        String pendingKey = null;
        for (String raw : vdf.split("\n", -1)) {
            String line = raw.endsWith("\r") ? raw.substring(0, raw.length() - 1) : raw;
            String trimmed = line.trim();
            if (trimmed.equals("{")) {
                depth++;
                if (depth == 2) { account = pendingKey; wants = null; skip = null; }
                continue;
            }
            if (trimmed.equals("}")) {
                if (depth == 2 && account != null) out.put(account, new Flags(wants, skip));
                depth--;
                continue;
            }
            if (depth == 1) {
                Matcher a = ACCOUNT.matcher(line);
                pendingKey = a.matches() ? a.group(1) : null;
            } else if (depth == 2) {
                Matcher m = LINE.matcher(line);
                if (m.matches()) {
                    String value = line.contains("\"1\"") ? "1" : "0";
                    if (m.group(2).equals("WantsOfflineMode")) wants = value; else skip = value;
                }
            }
        }
        return out;
    }

    /**
     * The text of loginusers.vdf with each account's flags set to [flags] (by Steam id; an account that is not in the map is left as it is). A null
     * flag removes that line; a missing line is added at the end of the entry.
     */
    public static String withFlags(String vdf, Map<String, Flags> flags) {
        List<String> out = new ArrayList<>();
        int depth = 0;
        String account = null, pendingKey = null;
        boolean wantsSeen = false, skipSeen = false;
        for (String raw : vdf.split("\n", -1)) {
            boolean cr = raw.endsWith("\r");
            String line = cr ? raw.substring(0, raw.length() - 1) : raw;
            String trimmed = line.trim();
            if (trimmed.equals("{")) {
                depth++;
                if (depth == 2) { account = pendingKey; wantsSeen = false; skipSeen = false; }
                out.add(raw);
                continue;
            }
            if (trimmed.equals("}")) {
                if (depth == 2 && account != null && flags.containsKey(account)) {
                    Flags f = flags.get(account);
                    if (!wantsSeen && f.wants != null) out.add("\t\t\"WantsOfflineMode\"\t\t\"" + f.wants + "\"");
                    if (!skipSeen && f.skip != null) out.add("\t\t\"SkipOfflineModeWarning\"\t\t\"" + f.skip + "\"");
                }
                depth--;
                out.add(raw);
                continue;
            }
            if (depth == 1) {
                Matcher a = ACCOUNT.matcher(line);
                pendingKey = a.matches() ? a.group(1) : null;
            } else if (depth == 2 && account != null && flags.containsKey(account)) {
                Matcher m = LINE.matcher(line);
                if (m.matches()) {
                    Flags f = flags.get(account);
                    boolean wantsLine = m.group(2).equals("WantsOfflineMode");
                    if (wantsLine) wantsSeen = true; else skipSeen = true;
                    String value = wantsLine ? f.wants : f.skip;
                    if (value == null) continue;   // this line is removed
                    out.add(m.group(1) + "\"" + m.group(2) + "\"" + m.group(3) + "\"" + value + "\"" + (cr ? "\r" : ""));
                    continue;
                }
            }
            out.add(raw);
        }
        return String.join("\n", out);
    }

    /** The text of loginusers.vdf with both flags of every account set to [offline] (added when an entry lacks them). */
    public static String withOffline(String vdf, boolean offline) {
        Map<String, Flags> all = new LinkedHashMap<>();
        for (String account : read(vdf).keySet()) all.put(account, new Flags(offline ? "1" : "0", offline ? "1" : "0"));
        return withFlags(vdf, all);
    }

    // ---- the override of a session ---------------------------------------------------------------------------------------------

    private static File loginFile(File linuxHome) { return new File(linuxHome, ".local/share/Steam/config/loginusers.vdf"); }

    private static File markerFile(File linuxHome) { return new File(linuxHome, MARKER); }

    /**
     * Starts a launch's Steam state: puts back what an earlier override changed, then (for a launch that asks for it) writes its own value. "1" is
     * offline and "0" online for this launch only; anything else asks for nothing, and the client starts as the user has it.
     *
     * @return true when the file now says what was asked (or nothing was asked), false when there is no login file yet (a client that was never
     *         signed in has no flags, and starts as the first start does) or the files could not be written
     */
    public static boolean apply(Container container, String mode) {
        return apply(container.getLinuxHomeDir(), mode);
    }

    public static boolean apply(File linuxHome, String mode) {
        File file = loginFile(linuxHome);
        if (!file.isFile()) return false;
        try {
            String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            String restored = restore(linuxHome, text);
            boolean override = "1".equals(mode) || "0".equals(mode);
            String result = restored;
            if (override) {
                Map<String, Flags> base = read(restored);
                Map<String, Flags> applied = new LinkedHashMap<>();
                for (String account : base.keySet()) applied.put(account, new Flags(mode, mode));
                if (!applied.equals(base)) {
                    writeMarker(linuxHome, base, applied);   // first: a crash after the next line still leaves the way back
                    result = withFlags(restored, applied);
                }
            }
            if (!result.equals(text)) writeAtomically(file, result);
            return true;
        } catch (IOException e) {
            LinuxFail.w("LinuxSteamOffline", "Cannot set the offline mode of the Steam client", e);
            return false;
        }
    }

    /** The text with an earlier override undone (and its marker removed); the text itself when there was none. */
    private static String restore(File linuxHome, String text) throws IOException {
        File marker = markerFile(linuxHome);
        if (!marker.isFile()) return text;
        Map<String, Flags> base = new LinkedHashMap<>(), applied = new LinkedHashMap<>();
        for (String line : new String(Files.readAllBytes(marker.toPath()), StandardCharsets.UTF_8).split("\n")) {
            String[] f = line.split("\t", -1);
            if (f.length != 5) continue;
            base.put(f[0], new Flags(none(f[1]), none(f[2])));
            applied.put(f[0], new Flags(none(f[3]), none(f[4])));
        }
        Map<String, Flags> current = read(text);
        Map<String, Flags> back = new LinkedHashMap<>();
        for (String account : base.keySet()) {
            Flags now = current.get(account);
            // Still what the override wrote (the client may drop the warning flag when it exits, so only the mode is compared): put the base back.
            // Anything else was changed by the user in the client during the session: that is their setting now.
            if (now != null && applied.get(account).wants != null && applied.get(account).wants.equals(now.wants)) back.put(account, base.get(account));
        }
        if (!marker.delete()) throw new IOException("cannot remove " + marker.getPath());
        return back.isEmpty() ? text : withFlags(text, back);
    }

    private static String none(String s) { return s.isEmpty() ? null : s; }

    private static void writeMarker(File linuxHome, Map<String, Flags> base, Map<String, Flags> applied) throws IOException {
        File marker = markerFile(linuxHome);
        marker.getParentFile().mkdirs();
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Flags> e : base.entrySet()) {
            Flags a = applied.get(e.getKey());
            sb.append(e.getKey()).append('\t').append(e.getValue().wants == null ? "" : e.getValue().wants)
                    .append('\t').append(e.getValue().skip == null ? "" : e.getValue().skip)
                    .append('\t').append(a.wants).append('\t').append(a.skip).append('\n');
        }
        Files.write(marker.toPath(), sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static void writeAtomically(File file, String text) throws IOException {
        File temp = new File(file.getParentFile(), file.getName() + ".skynet-tmp");
        Files.write(temp.toPath(), text.getBytes(StandardCharsets.UTF_8));
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }
}
