package com.winlator.cmod.testing;

import com.winlator.cmod.container.Container;
import com.winlator.cmod.container.Shortcut;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;

/** Builds real Container and Shortcut objects on a temporary directory (no Android runtime). */
public final class Fixtures {
    private Fixtures() {}

    public static Container container(File root, int id, boolean linux) {
        Container container = new Container(id);
        container.setRootDir(root);
        // What Container.defaultDrives() returns on the device (no Android Environment on the JVM).
        container.setDrives("F:/storage/emulated/0D:/storage/emulated/0/Download");
        container.setType(linux ? Container.TYPE_LINUX : Container.TYPE_WINE);
        return container;
    }

    /** A shortcut read from a real .desktop file, as the app does. */
    public static Shortcut shortcut(Container container, File dir, String name, String exec, Map<String, String> extras) throws IOException {
        StringBuilder text = new StringBuilder("[Desktop Entry]\nName=" + name + "\nExec=" + exec + "\nType=Application\n\n[Extra Data]\n");
        for (Map.Entry<String, String> e : extras.entrySet()) text.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        dir.mkdirs();
        File file = new File(dir, name + ".desktop");
        Files.write(file.toPath(), text.toString().getBytes(StandardCharsets.UTF_8));
        return new Shortcut(container, file);
    }

    /** A minimal valid PE header of the given machine (0x8664 x86-64, 0xaa64 ARM64). */
    public static File pe(File file, int machine) throws IOException {
        byte[] b = new byte[512];
        b[0] = 'M'; b[1] = 'Z'; b[60] = (byte) 128;
        b[128] = 'P'; b[129] = 'E';
        b[132] = (byte) machine; b[133] = (byte) (machine >>> 8);
        b[148] = (byte) (machine == 0x014c ? 224 : 240);
        b[152] = 0x0b; b[153] = (byte) (machine == 0x014c ? 1 : 2);
        file.getParentFile().mkdirs();
        Files.write(file.toPath(), b);
        return file;
    }

    /** Replaces the temporary directory by a stable token so goldens do not depend on the machine. */
    public static String scrub(String text, File tmp) {
        String path = tmp.getAbsolutePath();
        String canonical;
        try { canonical = tmp.getCanonicalPath(); } catch (IOException e) { canonical = path; }
        return text.replace(canonical, "<TMP>").replace(path, "<TMP>");
    }
}
