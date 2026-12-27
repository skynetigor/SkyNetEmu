package com.winlator.cmod.linux;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Which operating system an installed Steam game is for, from what Steam installed: the depots in the game's {@code appmanifest_*.acf}
 * ({@code InstalledDepots}) against the platform each depot has in {@code appinfo.vdf} ({@link SteamAppInfo.Depot#osList}).
 *
 * The Linux Steam client downloads the Windows depots of a game that has no Linux build (it expects Proton to run it), so a game
 * installed there can be a Windows game. A game is {@link Platform#WINDOWS} when every depot it has installed of its own is for Windows
 * only. One depot for every platform (a game that ships its Linux and its Windows files together) or one for Linux makes it
 * {@link Platform#LINUX}; so does a game that has both on disk. Shared redistributable depots (another app's content) and the depots of
 * DLC say nothing about the game. When nothing can be said (no app info, no installed depot) the answer is {@link Platform#UNKNOWN}
 * and the caller keeps treating the game as it did before.
 */
public final class SteamGamePlatform {
    public enum Platform { LINUX, WINDOWS, UNKNOWN }

    private SteamGamePlatform() {}

    /** The depot ids of the manifest's {@code InstalledDepots} section (empty when it has none). */
    public static Set<Long> installedDepots(String manifestText) {
        Set<Long> ids = new LinkedHashSet<>();
        if (manifestText == null) return ids;
        int key = indexOfKey(manifestText, "InstalledDepots");
        if (key < 0) return ids;
        int open = manifestText.indexOf('{', key);
        if (open < 0) return ids;
        int depth = 0;
        int length = manifestText.length();
        for (int i = open; i < length; i++) {
            char c = manifestText.charAt(i);
            if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) break;
            } else if (c == '"') {
                int end = manifestText.indexOf('"', i + 1);
                if (end < 0) break;
                // A depot id is a quoted number that opens a section of its own, at the first level of InstalledDepots.
                if (depth == 1) {
                    String token = manifestText.substring(i + 1, end);
                    int next = end + 1;
                    while (next < length && Character.isWhitespace(manifestText.charAt(next))) next++;
                    if (next < length && manifestText.charAt(next) == '{' && token.matches("\\d+")) {
                        try { ids.add(Long.parseLong(token)); } catch (NumberFormatException ignored) {}
                    }
                }
                i = end;
            }
        }
        return ids;
    }

    private static int indexOfKey(String text, String key) {
        String quoted = "\"" + key + "\"";
        int at = text.toLowerCase().indexOf(quoted.toLowerCase());
        return at;
    }

    /** The platform of a game that has [installed] depots on disk, judged by the game's depots in app info. */
    public static Platform classify(Collection<Long> installed, List<SteamAppInfo.Depot> depots) {
        if (installed == null || installed.isEmpty() || depots == null || depots.isEmpty()) return Platform.UNKNOWN;
        List<SteamAppInfo.Depot> own = new ArrayList<>();
        for (SteamAppInfo.Depot depot : depots) {
            if (!installed.contains(depot.id)) continue;
            if (depot.fromApp != 0 || depot.dlcAppId != 0) continue;
            own.add(depot);
        }
        if (own.isEmpty()) return Platform.UNKNOWN;
        boolean windows = false;
        for (SteamAppInfo.Depot depot : own) {
            if (depot.osList.trim().isEmpty() || depot.forPlatform("linux")) return Platform.LINUX;
            if (depot.forPlatform("windows")) windows = true;
        }
        return windows ? Platform.WINDOWS : Platform.UNKNOWN;
    }

    private static final java.util.regex.Pattern RECORDED = java.util.regex.Pattern.compile("\"SkyNetPlatform\"\\s+\"(\\w+)\"");

    /** The platform the app itself recorded in the manifest when it installed the game (the key {@code SkyNetPlatform}), or UNKNOWN. */
    public static Platform recorded(String manifestText) {
        if (manifestText == null) return Platform.UNKNOWN;
        java.util.regex.Matcher m = RECORDED.matcher(manifestText);
        if (!m.find()) return Platform.UNKNOWN;
        return m.group(1).equals("windows") ? Platform.WINDOWS : m.group(1).equals("linux") ? Platform.LINUX : Platform.UNKNOWN;
    }

    /** The platform of the game of [manifestText] in [store] (the Steam client's app info); {@link Platform#UNKNOWN} when it cannot be told. */
    public static Platform detect(String manifestText, SteamAppInfo.Store store, long appId) {
        Platform recorded = recorded(manifestText);
        if (recorded != Platform.UNKNOWN) return recorded;
        if (store == null) return Platform.UNKNOWN;
        try {
            SteamAppInfo info = store.app(appId);
            return info == null ? Platform.UNKNOWN : classify(installedDepots(manifestText), info.depots);
        } catch (java.io.IOException | RuntimeException e) {
            return Platform.UNKNOWN;
        }
    }
}
