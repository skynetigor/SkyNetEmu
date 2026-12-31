package com.winlator.cmod.perf;

import android.content.Context;
import androidx.preference.PreferenceManager;
import com.winlator.cmod.container.Shortcut;
import java.util.LinkedHashMap;
import java.util.Map;

/** Missing shortcut values inherit the global default; explicit zero always overrides it. */
public final class PerformanceTuning {
    public static final String[] KEYS = {"perfSustained", "perfPriority", "perfBigCores", "perfGpuTurbo", "perfPrimeCores", "perfCpuHints"};
    /** Indexes in KEYS. */
    public static final int SUSTAINED = 0, PRIORITY = 1, BIG_CORES = 2, PRIME_CORES = 4;
    /** Index in KEYS of the CPU speed request. Unlike the others it holds a level: "0" off, "1" the screen's rate, "max", or a frame rate. */
    public static final int CPU_HINTS = 5;
    public static final String CPU_LEVEL_SCREEN = "1", CPU_LEVEL_MAX = "max";
    private PerformanceTuning() {}
    /** The levels a user can choose, with their names, lowest first. */
    public static Map<String, String> cpuLevels() {
        Map<String, String> levels = new LinkedHashMap<>();
        levels.put("0", "Off");
        levels.put("60", "60 FPS");
        levels.put("90", "90 FPS");
        levels.put("120", "120 FPS");
        levels.put(CPU_LEVEL_SCREEN, "Screen refresh rate");
        levels.put(CPU_LEVEL_MAX, "Maximum (hot)");
        return levels;
    }
    /** The default for every game. */
    public static String globalCpuLevel(Context context) {
        Object value = PreferenceManager.getDefaultSharedPreferences(context).getAll().get(KEYS[CPU_HINTS]);
        return value instanceof String ? (String) value : "0";
    }
    public static String cpuLevel(Context context, Shortcut shortcut) {
        String value = shortcut == null ? null : shortcut.getExtra(KEYS[CPU_HINTS], null);
        return value == null ? globalCpuLevel(context) : value;
    }
    /**
     * The frame rate a level aims for, 0 for off. {@code reachable} is the most the game can show (screen rate or FPS limit):
     * a higher target would never be met, and would keep the clocks up for nothing.
     */
    public static int cpuTargetFps(String level, int reachable) {
        if (level.equals(CPU_LEVEL_SCREEN) || level.equals(CPU_LEVEL_MAX)) return reachable;
        try {
            int fps = Integer.parseInt(level);
            return fps <= 0 ? 0 : Math.min(fps, reachable);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
    public static boolean resolve(Context context, Shortcut shortcut, int option) {
        String value = shortcut == null ? null : shortcut.getExtra(KEYS[option], null);
        return value == null ? PreferenceManager.getDefaultSharedPreferences(context).getBoolean(KEYS[option], false)
                : "1".equals(value);
    }
    /** The game's main and render threads on the prime cores, its other threads on the rest (Linux games; KEYS[4]). */
    public static boolean resolvePrime(Context context, Shortcut shortcut) {
        return resolve(context, shortcut, 4);
    }
    /** The cores of the highest capacity (the prime cores of an 8 Elite); 0 when all cores are alike or the capacities are unknown. */
    public static int selectPrimeCores(long[] speeds) {
        long max = 0, min = Long.MAX_VALUE;
        for (long speed : speeds) if (speed > 0) { max = Math.max(max, speed); min = Math.min(min, speed); }
        if (max <= 0 || min == max) return 0;
        int mask = 0;
        for (int i = 0; i < Math.min(32, speeds.length); i++) if (speeds[i] >= max * .95) mask |= 1 << i;
        return mask;
    }
    /** The "cpuList" of a game profile that stands for every core but the prime ones: which those are depends on the phone. */
    public static final String NO_PRIME_CORES = "noPrime";
    /** The core numbers of a shortcut that leaves out the prime cores, "" when this phone has none (all cores are alike) or does not say. */
    public static String withoutPrimeCores() {
        return withoutPrimeCores(coreCapacities());
    }
    static String withoutPrimeCores(long[] capacities) {
        int prime = selectPrimeCores(capacities);
        if (prime == 0) return "";
        StringBuilder list = new StringBuilder();
        for (int i = 0; i < Math.min(32, capacities.length); i++)
            if (capacities[i] > 0 && (prime & 1 << i) == 0) list.append(list.length() == 0 ? "" : ",").append(i);
        return list.toString();
    }
    /** What the kernel says each core can do; 0 for a core it does not have or says nothing about. */
    static long[] coreCapacities() {
        long[] capacities = new long[32];
        for (int i = 0; i < capacities.length; i++) {
            try {
                capacities[i] = Long.parseLong(new String(java.nio.file.Files.readAllBytes(
                        java.nio.file.Paths.get("/sys/devices/system/cpu/cpu" + i + "/cpu_capacity"))).trim());
            } catch (java.io.IOException | NumberFormatException e) {
                capacities[i] = 0;
            }
        }
        return capacities;
    }
    /** Retain unknown cores. All fast cores remain eligible on homogeneous designs such as 8 Elite. */
    public static int selectCores(long[] speeds) {
        long max = 0;
        for (long speed : speeds) max = Math.max(max, speed);
        if (max <= 0) return 0;
        int mask = 0;
        for (int i = 0; i < Math.min(32, speeds.length); i++)
            if (speeds[i] <= 0 || speeds[i] >= max * .70) mask |= 1 << i;
        return mask;
    }
}
