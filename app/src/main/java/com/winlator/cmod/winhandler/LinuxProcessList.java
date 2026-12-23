package com.winlator.cmod.winhandler;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The processes of a Linux session for the in-game Task Manager: every process of this app's user that descends from the app's own process (the
 * emulator and its server, the game and its helpers, a companion such as BeamMP's launcher or BeamNG.Earth's server), read from /proc. A Wine
 * session asks winhandler.exe instead. Each process is named after the program it runs: an emulator or launcher wrapper (FEX, taskset, ...) is
 * skipped to its first program argument, so the game and not "FEX" is listed.
 */
final class LinuxProcessList {
    private static final int MAX_PROCESSES = 200;
    /** Words that only start another program: the name shown is the first program argument after them. */
    private static final Set<String> WRAPPERS = new HashSet<>(java.util.Arrays.asList(
            "FEX", "FEXInterpreter", "bionic-launch-parent", "taskset", "env", "proot", "box64", "box64-bionic", "nice", "setsid",
            "libcontainer_supervisor.so"));
    /** The program loader's options that take the next word as their value. */
    private static final Set<String> LOADER_OPTIONS = new HashSet<>(java.util.Arrays.asList(
            "--library-path", "--preload", "--argv0", "--audit", "--glibc-hwcaps-prepend", "--glibc-hwcaps-mask"));

    private LinuxProcessList() {}

    static List<ProcessInfo> list(File proc, int rootPid, int uid) {
        File[] dirs = proc.listFiles(f -> isNumber(f.getName()));
        if (dirs == null) return new ArrayList<>();
        Map<Integer, Integer> parentOf = new HashMap<>();
        Map<Integer, List<Integer>> children = new HashMap<>();
        for (File dir : dirs) {
            int pid = Integer.parseInt(dir.getName());
            int parent = parentPid(dir);
            if (parent < 0) continue;
            parentOf.put(pid, parent);
            children.computeIfAbsent(parent, k -> new ArrayList<>()).add(pid);
        }
        List<ProcessInfo> result = new ArrayList<>();
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        queue.add(rootPid);
        Set<Integer> seen = new HashSet<>();
        while (!queue.isEmpty() && result.size() < MAX_PROCESSES) {
            int pid = queue.poll();
            List<Integer> kids = children.get(pid);
            if (kids == null) continue;
            for (int child : kids) {
                if (!seen.add(child)) continue;
                queue.add(child);
                ProcessInfo info = describe(new File(proc, Integer.toString(child)), child, uid);
                if (info != null) result.add(info);
            }
        }
        result.sort((a, b) -> Integer.compare(a.pid, b.pid));
        return result;
    }

    private static boolean isNumber(String name) {
        if (name.isEmpty()) return false;
        for (int i = 0; i < name.length(); i++) if (name.charAt(i) < '0' || name.charAt(i) > '9') return false;
        return true;
    }

    /** The parent of the process in [dir]'s stat file, or -1 when it cannot be read. */
    private static int parentPid(File dir) {
        String stat = read(new File(dir, "stat"), 1024);
        int close = stat.lastIndexOf(')');
        if (close < 0) return -1;
        String[] fields = stat.substring(close + 1).trim().split("\\s+");
        if (fields.length < 2) return -1;
        try {
            return Integer.parseInt(fields[1]);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static ProcessInfo describe(File dir, int pid, int uid) {
        String status = read(new File(dir, "status"), 4096);
        if (!Integer.toString(uid).equals(field(status, "Uid"))) return null;
        String stat = read(new File(dir, "stat"), 1024);
        int close = stat.lastIndexOf(')');
        if (close < 0) return null;
        String state = stat.substring(close + 1).trim();
        if (state.startsWith("Z") || state.startsWith("X")) return null;
        long rssKb = 0;
        try {
            rssKb = Long.parseLong(field(status, "VmRSS"));
        } catch (NumberFormatException ignored) {
            // A process without memory of its own (a kernel thread or one that is exiting) is listed with 0.
        }
        String name = nameOf(read(new File(dir, "cmdline"), 4096));
        if (name.isEmpty()) name = read(new File(dir, "comm"), 64).trim();
        if (name.isEmpty()) name = "pid " + pid;
        return new ProcessInfo(pid, name, rssKb * 1024L, 0, false);
    }

    private static boolean isWrapper(String name) {
        return WRAPPERS.contains(name) || name.startsWith("ld-linux") || name.startsWith("ld.so");
    }

    /** The program a command line runs: its first word, or for a wrapper (or the program loader) the first program argument after it. */
    static String nameOf(String cmdline) {
        if (cmdline.isEmpty()) return "";
        String[] words = cmdline.split("\u0000");
        String first = base(words[0]);
        if (!isWrapper(first)) return first;
        for (int i = 1; i < words.length; i++) {
            String word = words[i];
            String name = base(word);
            if (LOADER_OPTIONS.contains(word)) { i++; continue; }
            if (word.isEmpty() || word.startsWith("-") || isWrapper(name) || word.startsWith("SKYNET_")) continue;
            if (word.matches("[A-Za-z_][A-Za-z0-9_]*=.*")) continue;               // an environment assignment
            if (word.matches("[0-9a-fA-F]{1,4}")) continue;                      // taskset's mask
            return name;
        }
        return first;
    }

    private static String base(String path) {
        int slash = path.lastIndexOf('/');
        return slash >= 0 ? path.substring(slash + 1) : path;
    }

    private static String field(String status, String key) {
        for (String line : status.split("\n")) {
            if (line.startsWith(key + ":")) {
                String[] parts = line.substring(key.length() + 1).trim().split("\\s+");
                return parts.length == 0 ? "" : parts[0];
            }
        }
        return "";
    }

    private static String read(File file, int limit) {
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            while (out.size() < limit) {
                int n = in.read(buffer, 0, Math.min(buffer.length, limit - out.size()));
                if (n <= 0) break;
                out.write(buffer, 0, n);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        } catch (IOException | SecurityException e) {
            return "";
        }
    }
}
