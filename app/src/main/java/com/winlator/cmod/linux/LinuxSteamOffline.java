package com.winlator.cmod.linux;

import com.winlator.cmod.container.Container;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Steam client's offline mode, as the client keeps it: {@code WantsOfflineMode} and {@code SkipOfflineModeWarning} in the account's entry of
 * {@code config/loginusers.vdf}. A game's "Offline mode" setting writes them before the client starts (the client rewrites the file while it runs, so
 * nothing is changed in a running session).
 */
public final class LinuxSteamOffline {
    private LinuxSteamOffline() {}

    private static final Pattern LINE = Pattern.compile("^(\\s*)\"(WantsOfflineMode|SkipOfflineModeWarning)\"(\\s+)\"[01]\"\\s*$");

    /**
     * The text of loginusers.vdf with both flags of every account set to [offline] (added when an entry lacks them).
     *
     * @return the new text, which is the same text when nothing needed to change
     */
    public static String withOffline(String vdf, boolean offline) {
        String value = offline ? "1" : "0";
        String[] lines = vdf.split("\n", -1);
        List<String> out = new ArrayList<>();
        int depth = 0;
        boolean wants = false, skip = false;
        for (String raw : lines) {
            String line = raw.endsWith("\r") ? raw.substring(0, raw.length() - 1) : raw;
            String trimmed = line.trim();
            if (trimmed.equals("{")) {
                depth++;
                if (depth == 2) { wants = false; skip = false; }
                out.add(raw);
                continue;
            }
            if (trimmed.equals("}")) {
                if (depth == 2) {
                    // the closing brace of an account's entry: the flags it did not have
                    String indent = "\t\t";
                    if (!wants) out.add(indent + "\"WantsOfflineMode\"\t\t\"" + value + "\"");
                    if (!skip) out.add(indent + "\"SkipOfflineModeWarning\"\t\t\"" + value + "\"");
                }
                depth--;
                out.add(raw);
                continue;
            }
            if (depth == 2) {
                Matcher m = LINE.matcher(line);
                if (m.matches()) {
                    if (m.group(2).equals("WantsOfflineMode")) wants = true; else skip = true;
                    out.add(m.group(1) + "\"" + m.group(2) + "\"" + m.group(3) + "\"" + value + "\"" + (raw.endsWith("\r") ? "\r" : ""));
                    continue;
                }
            }
            out.add(raw);
        }
        return String.join("\n", out);
    }

    /**
     * Sets the offline flags for a game that asks for it: "1" offline, "0" online, anything else leaves the client as it is.
     *
     * @return true when the file now says what was asked (or nothing was asked), false when there is no login file yet (a client that was never
     *         signed in has no flags, and starts as the first start does)
     */
    public static boolean apply(Container container, String mode) {
        if (!"1".equals(mode) && !"0".equals(mode)) return true;
        File file = new File(container.getLinuxHomeDir(), ".local/share/Steam/config/loginusers.vdf");
        if (!file.isFile()) return false;
        try {
            String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            String changed = withOffline(text, "1".equals(mode));
            if (!changed.equals(text)) Files.write(file.toPath(), changed.getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (IOException e) {
            LinuxFail.w("LinuxSteamOffline", "Cannot set the offline mode of the Steam client", e);
            return false;
        }
    }
}
