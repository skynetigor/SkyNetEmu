package com.winlator.cmod.linux;

import android.os.Environment;

import com.winlator.cmod.lsfg.LsfgManager;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/**
 * Test support for the phase 2d oracle tests (temporary, with them): file helpers, a snapshot of the files the launch builders may touch
 * (the app's files folder and the shared storage's Winlator folder), a text description of a launch or of what a builder threw, and the
 * process-wide frame generation state the builders change.
 */
final class OracleSupport {
    private OracleSupport() {}

    static void touch(File file, String text) throws Exception {
        file.getParentFile().mkdirs();
        Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    static File elf(File file, int machine) throws Exception {
        ByteBuffer b = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN);
        b.put(0, (byte) 0x7f).put(1, (byte) 'E').put(2, (byte) 'L').put(3, (byte) 'F').put(4, (byte) 2);
        b.putShort(18, (short) machine);
        file.getParentFile().mkdirs();
        Files.write(file.toPath(), b.array());
        return file;
    }

    /** An AArch64 ELF with a PT_INTERP naming Android's linker: what LinuxLiftedBionicSession.isBionicProgram accepts. */
    static File bionicElf(File file, String interpreter) throws Exception {
        byte[] interp = (interpreter + "\0").getBytes(StandardCharsets.UTF_8);
        ByteBuffer b = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN);
        b.put(0, (byte) 0x7f).put(1, (byte) 'E').put(2, (byte) 'L').put(3, (byte) 'F').put(4, (byte) 2).put(5, (byte) 1);
        b.putShort(18, (short) 183);
        b.putLong(32, 64);          // e_phoff
        b.putShort(54, (short) 56); // e_phentsize
        b.putShort(56, (short) 1);  // e_phnum
        b.putInt(64, 3);            // PT_INTERP
        b.putLong(72, 256);         // p_offset
        b.putLong(96, interp.length); // p_filesz
        b.position(256);
        b.put(interp);
        file.getParentFile().mkdirs();
        Files.write(file.toPath(), b.array());
        return file;
    }

    static List<String> list(String... values) { return new ArrayList<>(Arrays.asList(values)); }

    /** The command LinuxSession.programCommand gives for a direct program: bannerlator-run, path, "", variables, wrappers, entries, arguments. */
    static String[] command(String guestPath, List<String> variables, List<String> arguments) {
        List<String> c = list("/bin/bash", "-c", "x", "bannerlator-run", guestPath, "", String.valueOf(variables.size()), "0");
        c.addAll(variables);
        c.addAll(arguments);
        return c.toArray(new String[0]);
    }

    static void delete(File f) throws Exception {
        if (!Files.exists(f.toPath(), LinkOption.NOFOLLOW_LINKS)) return;
        if (Files.isDirectory(f.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) delete(k);
        }
        Files.delete(f.toPath());
    }

    /** Every folder, file (content digest; size only above 1 MB: the app's own staged binaries) and link under the roots, keyed by root name and path. */
    static Map<String, String> tree(File... roots) throws Exception {
        Map<String, String> out = new TreeMap<>();
        for (File root : roots) {
            if (!root.exists()) continue;
            try (Stream<Path> walk = Files.walk(root.toPath())) {
                for (Path p : (Iterable<Path>) walk::iterator) {
                    String rel = root.getName() + "/" + root.toPath().relativize(p);
                    if (Files.isSymbolicLink(p)) out.put(rel, "L " + Files.readSymbolicLink(p));
                    else if (Files.isDirectory(p)) out.put(rel, "D");
                    else {
                        byte[] data = Files.readAllBytes(p);
                        String digest = data.length > (1 << 20) ? "size " + data.length : hex(MessageDigest.getInstance("SHA-1").digest(data));
                        out.put(rel, "F " + digest);
                    }
                }
            }
        }
        return out;
    }

    /** Fails with the entries that differ (not the whole trees). */
    static void assertSameTree(String name, Map<String, String> expected, Map<String, String> actual) {
        StringBuilder diff = new StringBuilder();
        for (Map.Entry<String, String> e : expected.entrySet()) {
            String other = actual.get(e.getKey());
            if (!e.getValue().equals(other)) diff.append("\n  old ").append(e.getKey()).append(" = ").append(e.getValue()).append("  | new = ").append(other);
        }
        for (String key : actual.keySet()) if (!expected.containsKey(key)) diff.append("\n  only new: ").append(key).append(" = ").append(actual.get(key));
        if (diff.length() > 0) org.junit.Assert.fail(name + ": files differ:" + diff);
    }

    private static String hex(byte[] bytes) {
        StringBuilder s = new StringBuilder();
        for (byte b : bytes) s.append(String.format("%02x", b));
        return s.toString();
    }

    /** The Launch as text (argv, the environment array in order, the working directory, the mode), null as "NULL", or what was thrown. */
    static String describe(Callable<LinuxSession.Launch> run) {
        try {
            LinuxSession.Launch l = run.call();
            if (l == null) return "NULL";
            StringBuilder s = new StringBuilder("OK\nmode=" + l.executionMode + " box64=" + l.box64Build + "\nwd=" + l.workingDir + "\n");
            for (String a : l.argv) s.append("argv ").append(a).append('\n');
            for (String e : l.hostEnv) s.append("env ").append(e).append('\n');
            return s.toString();
        } catch (Throwable t) {
            return "THROWS " + t.getClass().getName() + ": " + t.getMessage();
        }
    }

    // ---- the process-wide frame generation state the builders change ----------------------------------------------------

    static final AtomicInteger LISTENER_CALLS = new AtomicInteger();

    private static void set(String name, Object value) {
        try {
            Field f = LsfgManager.class.getDeclaredField(name);
            f.setAccessible(true);
            f.set(null, value);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    /** Puts the frame generation statics into a known state (a sentinel multiplier and flow scale, no host renderer, a counting listener). */
    static void resetLsfgState() {
        set("activeMultiplier", 7);
        set("activeFlow", 0.5f);
        LsfgManager.useHostRenderer(false);
        LsfgManager.setPresentCadenceListener(LISTENER_CALLS::incrementAndGet);
        LISTENER_CALLS.set(0);
    }

    /**
     * The diagnostics a launch builder is expected to write, in order, with their level: every LinuxGpuMemory line and every "Cannot link ..."
     * warning (the Android-libc builders' only diagnostics about the shared helpers and tolerated links). Clear with {@code ShadowLog.clear()}.
     */
    static String diagnostics() {
        StringBuilder out = new StringBuilder();
        for (org.robolectric.shadows.ShadowLog.LogItem item : org.robolectric.shadows.ShadowLog.getLogs()) {
            if ("LinuxGpuMemory".equals(item.tag) || (item.msg != null && item.msg.startsWith("Cannot link ")))
                out.append(item.type).append(' ').append(item.tag).append(": ").append(item.msg.replace("(null)", "(File exists)")).append('\n');   // Robolectric's strerror gives null for EEXIST; the device says "File exists"
        }
        return out.toString();
    }

    static String lsfgState() {
        return "multiplier=" + LsfgManager.activeFrameMultiplier() + " flow=" + LsfgManager.activeFlowScale() + " hostRenderer=" + LsfgManager.isHostRenderer()
                + " listenerCalls=" + LISTENER_CALLS.get();
    }

    static File externalWinlator() {
        return new File(Environment.getExternalStorageDirectory(), "Winlator");
    }
}
