package com.winlator.cmod.linux;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The program of a Steam game that has no game profile, found in the game's folder, for a start without the Steam client. Steam gets it from the game's
 * launch entries in the app info it caches (a binary file); a game's folder usually shows it too: a native Linux game comes with one start script
 * ({@code TombRaider.sh}) or one executable at the top. Anything less clear is not guessed.
 */
public final class SteamGameProgram {
    private SteamGameProgram() {}

    /**
     * The path of the program relative to the game's folder, or null when it is not clear which file starts the game.
     *
     * @param installDir the game's folder name, for the choice among several scripts
     */
    public static String find(File root, String installDir) {
        File[] files = root == null ? null : root.listFiles();
        if (files == null) return null;
        List<File> scripts = new ArrayList<>();
        List<File> elfs = new ArrayList<>();
        for (File f : files) {
            if (!f.isFile() || f.getName().startsWith(".")) continue;
            if (f.getName().toLowerCase(Locale.ROOT).endsWith(".sh")) scripts.add(f);
            else if (isElf(f) && !f.getName().contains(".so")) elfs.add(f);
        }
        File one = pick(scripts, installDir);
        if (one == null && scripts.isEmpty()) one = pick(elfs, installDir);
        if (one != null) return one.getName();
        // Nothing clear at the top: a native game often keeps its one program in a platform folder (Euro Truck Simulator 2: bin/linux_x64/eurotrucks2).
        if (scripts.isEmpty() && elfs.isEmpty()) {
            for (String folder : PLATFORM_FOLDERS) {
                File dir = new File(root, folder);
                File[] inside = dir.listFiles();
                if (inside == null) continue;
                List<File> programs = new ArrayList<>();
                for (File f : inside) {
                    if (f.isFile() && !f.getName().startsWith(".") && isElf(f) && !f.getName().contains(".so")) programs.add(f);
                }
                if (programs.size() == 1) return folder + "/" + programs.get(0).getName();
            }
        }
        return null;
    }

    /** Where a native game keeps its program when the top of its folder has none, nearest guess first. */
    private static final String[] PLATFORM_FOLDERS = {
        "bin/linux_x64", "bin/linux64", "bin/x86_64", "bin/x64", "bin64", "linux_x64", "linux64", "x86_64", "x64", "bin",
    };

    /** The only candidate, or the one named like the game's folder; null when there is none or the choice is open. */
    private static File pick(List<File> candidates, String installDir) {
        if (candidates.size() == 1) return candidates.get(0);
        String want = normal(installDir);
        File match = null;
        for (File f : candidates) {
            String name = f.getName();
            int dot = name.lastIndexOf('.');
            if (normal(dot > 0 ? name.substring(0, dot) : name).equals(want)) {
                if (match != null) return null;
                match = f;
            }
        }
        return match;
    }

    private static String normal(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static boolean isElf(File f) {
        try (InputStream in = new java.io.FileInputStream(f)) {
            byte[] h = new byte[4];
            return in.read(h) == 4 && h[0] == 0x7f && h[1] == 'E' && h[2] == 'L' && h[3] == 'F';
        } catch (IOException e) {
            return false;
        }
    }
}
