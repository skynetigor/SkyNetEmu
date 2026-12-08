package com.skynetemu.games.beamng;

import android.content.Context;
import com.winlator.cmod.container.Container;
import com.winlator.cmod.core.FileUtils;
import com.winlator.cmod.linux.LinuxBionicSession;
import com.winlator.cmod.linux.LinuxFail;
import com.winlator.cmod.linux.LinuxLaunchOptions;
import com.winlator.cmod.linux.LinuxLiftedBionicSession;
import com.winlator.cmod.linux.LinuxSession;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;

/** Optional glibc companion to the Android ARM64 BeamNG 0.40 bundle. */
public final class BeamNgInternalUi {
    private static final String ENABLE = "SKY_BNG_INTERNAL_UI";
    private static final String GUEST = "/root/cef040/";

    private BeamNgInternalUi() {}

    public static String select(Context context, Container container, String path, LinuxLaunchOptions options) {
        if ("0".equals(options.env.get(ENABLE))) return path;
        File original = LinuxSession.hostFile(context, container, path);
        if (original == null || !original.getName().equals("BeamNG.drive.x64")
                || original.getParentFile() == null || !original.getParentFile().getName().equals("BinLinuxArm64")
                || !LinuxLiftedBionicSession.isBionicProgram(original)) return path;

        File payload = new File(container.getLinuxHomeDir(), "cef040");
        File gameRoot = original.getParentFile().getParentFile();
        File bundled = new File(original.getParentFile(), "InternalUI");
        if (!payload.exists() && new File(bundled, "BeamNG-touch.x64").isFile()) {
            try {
                install(context, container, gameRoot, bundled, payload);
            } catch (IOException e) {
                LinuxFail.w("BeamNgInternalUi", "Cannot stage the original BeamNG UI", e);
            }
        }
        File program = new File(payload, "BeamNG-touch.x64");
        File cef = new File(payload, "cef/libcef.so");
        File fontConfig = new File(payload, "fonts.conf");
        if (!program.canExecute() || !cef.isFile() || !fontConfig.isFile()) return path;
        try {
            if (!new File(payload, "game").getCanonicalFile().equals(gameRoot.getCanonicalFile())) return path;
        } catch (IOException e) {
            return path;
        }

        File cache = new File(context.getCacheDir(), "bi040");
        if (!cache.isDirectory() && !cache.mkdirs()) return path;
        options.env.put("SKY_CEF_NATIVE_TOUCH", "1");
        options.env.put("SDL_TOUCH_MOUSE_EVENTS", "0");
        options.env.put("SDL_VIDEO_X11_XINPUT2", "1");
        options.env.put("FONTCONFIG_FILE", GUEST + "fonts.conf");
        options.env.put("SKY_CEF_LIB", GUEST + "cef/libcef.so");
        options.env.put("SKY_CEF_DIR", GUEST + "cef");
        options.env.put("SKY_EXE_PATH", GUEST + "game/BinLinux/BeamNG.drive.x64");
        options.env.put("TMPDIR", context.getCacheDir().getPath());
        options.env.put("SKY_CEF_CACHE", cache.getPath());
        options.env.putIfAbsent("SKY_CEF_ARGS", "--disable-gpu,--disable-in-process-stack-traces");
        return GUEST + program.getName();
    }

    private static synchronized void install(Context context, Container container, File gameRoot, File bundled,
                                             File payload) throws IOException {
        if (payload.exists()) return;
        Path resources = new File(bundled, "cef").toPath();
        for (String required : new String[]{"libcef.so", "resources.pak", "icudtl.dat", "v8_context_snapshot.bin", "locales/en-US.pak"}) {
            if (!Files.isRegularFile(resources.resolve(required), LinkOption.NOFOLLOW_LINKS)) return;
        }
        File stage = Files.createTempDirectory(container.getLinuxHomeDir().toPath(), "beamng-cef-").toFile();
        try {
            File program = new File(stage, "BeamNG-touch.x64");
            Files.copy(new File(bundled, program.getName()).toPath(), program.toPath());
            if (!program.setExecutable(true, true)) throw new IOException("Cannot make the native CEF executable runnable");
            Path stagedResources = new File(stage, "cef").toPath();
            try (Stream<Path> files = Files.walk(resources)) {
                for (Iterator<Path> i = files.iterator(); i.hasNext();) {
                    Path source = i.next();
                    Path destination = stagedResources.resolve(resources.relativize(source));
                    if (Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(destination);
                    else if (Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) Files.copy(source, destination);
                }
            }
            Files.createSymbolicLink(new File(stage, "game").toPath(), gameRoot.getCanonicalFile().toPath());
            String fonts = new File(context.getFilesDir(), "imagefs/usr/share/fonts/truetype/dejavu").getPath();
            String cache = new File(context.getCacheDir(), "bi040/fontconfig").getPath();
            String config = "<?xml version=\"1.0\"?>\n<fontconfig>\n"
                    + "  <dir>" + android.text.TextUtils.htmlEncode(fonts) + "</dir>\n"
                    + "  <cachedir>" + android.text.TextUtils.htmlEncode(cache) + "</cachedir>\n"
                    + "  <alias><family>sans-serif</family><prefer><family>DejaVu Sans</family></prefer></alias>\n"
                    + "  <alias><family>serif</family><prefer><family>DejaVu Serif</family></prefer></alias>\n"
                    + "  <alias><family>monospace</family><prefer><family>DejaVu Sans Mono</family></prefer></alias>\n"
                    + "</fontconfig>\n";
            Files.write(new File(stage, "fonts.conf").toPath(), config.getBytes(StandardCharsets.UTF_8));
            Files.move(stage.toPath(), payload.toPath(), StandardCopyOption.ATOMIC_MOVE);
        } finally {
            if (stage.exists()) FileUtils.delete(stage);
        }
    }

    public static boolean selected(String[] command) {
        for (int i = 0; i + 1 < command.length; i++) {
            if ("bannerlator-run".equals(command[i])) return (GUEST + "BeamNG-touch.x64").equals(command[i + 1]);
        }
        return false;
    }

    public static Container runtimeFor(Container container) {
        Map<String, String> overrides = new LinkedHashMap<>();
        overrides.put(LinuxLiftedBionicSession.EXTRA, "0");
        overrides.put(LinuxBionicSession.EXTRA, "0");
        overrides.put(LinuxSession.EXTRA_NO_PROOT, "1");
        return container.copyWithExtras(overrides);
    }
}
