package com.winlator.cmod.linux;

import android.content.Context;
import com.winlator.cmod.container.Container;
import com.winlator.cmod.core.EnvVars;
import com.winlator.cmod.xenvironment.ImageFs;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Android-hosted FEX with real x86 glibc and a matching bionic Vulkan thunk. */
public final class LinuxFexBionicSession {
    /** Environment key (in the guest environment map) whose value, a colon list of host libraries, becomes the FEX process's LD_PRELOAD. */
    // Also written as SteamBridgePlanner.HOST_PRELOAD_VARIABLE in :steam: change both together.
    public static final String HOST_PRELOAD = "SKY_HOST_PRELOAD";

    private LinuxFexBionicSession() {}

    // The direct launch and the Steam game form are planned by com.skynetemu.app.launch.linux.LinuxFexBionicPlanner and applied by
    // LinuxFexBionicDirect (build, buildSteam); what is below are the edge's helpers.

    /**
     * The imagefs ships OpenSSL 3 as libcrypto.so/libssl.so ahead of /system/lib64, so Android's own libsqlite (loaded while the
     * host Vulkan thunk starts) binds to it and fails on OpenSSL_add_all_algorithms: the game then sees no Vulkan driver.
     * Only these two names are pointed back at the platform's libraries; the imagefs's other libraries keep priority.
     */
    static File platformTlsDirectory(File directory) throws IOException {
        File links = new File(directory, "platform-tls");
        Files.createDirectories(links.toPath());
        for (String name : new String[]{"libcrypto.so", "libssl.so"}) {
            java.nio.file.Path link = new File(links, name).toPath();
            java.nio.file.Path target = java.nio.file.Paths.get("/system/lib64", name);
            if (Files.isSymbolicLink(link) && Files.readSymbolicLink(link).equals(target)) continue;
            Files.deleteIfExists(link);
            Files.createSymbolicLink(link, target);
        }
        return links;
    }

    static int validateDirectCommand(String[] command) throws IOException {
        int at = Arrays.asList(command).indexOf("bannerlator-run");
        if (at < 0 || at + 4 >= command.length)
            throw new IOException("Android FEX requires a direct executable shortcut");
        try {
            int variables = Integer.parseInt(command[at + 3]);
            int wrappers = Integer.parseInt(command[at + 4]);
            if (variables < 0 || wrappers != 0 || variables > command.length - (at + 5))
                throw new IOException("Invalid Android FEX direct command or unsupported command wrapper");
        } catch (NumberFormatException e) {
            throw new IOException("Invalid Android FEX direct command counts", e);
        }
        return at;
    }

    /** The FEXServer of a launch's FEX. */
    static File server(Context context, LinuxSession.Launch launch) throws IOException {
        File matching = serverMatching(launch);
        return matching != null ? matching : stage(context, "FEXServer");
    }

    public static com.winlator.cmod.core.ContainerProcess startServer(
            com.winlator.cmod.xenvironment.XEnvironment environment, LinuxSession.Launch launch,
            com.winlator.cmod.core.Callback<String> output) throws IOException, InterruptedException {
        File executable = server(environment.getContext(), launch);
        java.util.concurrent.atomic.AtomicInteger exit = new java.util.concurrent.atomic.AtomicInteger(-1);
        com.winlator.cmod.core.ContainerProcess server = environment.startProcess(
                new String[]{executable.getPath(), "--foreground", "--persistent", "15"},
                launch.hostEnv, launch.workingDir, exit::set, output);
        File endpoint = new File(executable.getParentFile(), "server");
        long deadline = android.os.SystemClock.elapsedRealtime() + 5000;
        IOException last = null;
        boolean ready = false;
        try {
            while (exit.get() == -1 && android.os.SystemClock.elapsedRealtime() < deadline) {
                try (android.net.LocalSocket probe = new android.net.LocalSocket()) {
                    probe.connect(new android.net.LocalSocketAddress(endpoint.getPath(),
                            android.net.LocalSocketAddress.Namespace.FILESYSTEM));
                    ready = true;
                    return server;
                } catch (IOException error) {
                    last = error;
                    Thread.sleep(100);
                }
            }
            throw new IOException("Android FEXServer did not become ready (exit=" + exit.get() + ")", last);
        } finally {
            if (!ready) server.requestStop();
        }
    }

    static void prepareGuestAudio(File directory, File rootfs, Map<String, String> guest) throws IOException {
        File audioConfig = new File(directory, "alsa-pulse.conf");
        File audioPlugins = new File(rootfs, "usr/lib/x86_64-linux-gnu/alsa-lib");
        for (String name : new String[]{"libasound_module_pcm_pulse.so", "libasound_module_ctl_pulse.so"}) {
            if (!new File(audioPlugins, name).isFile())
                throw new IOException("Android FEX guest PulseAudio plugin is unavailable: " + name);
        }
        Files.write(audioConfig.toPath(),
                ("pcm.!default { type pulse }\nctl.!default { type pulse }\n").getBytes(StandardCharsets.UTF_8));
        // Guest ALSA cannot load Android plugins or use its conditional Pulse daemon probe.
        guest.putIfAbsent("ALSA_CONFIG_PATH", audioConfig.getPath());
        guest.putIfAbsent("ALSA_PLUGIN_DIR", "/usr/lib/x86_64-linux-gnu/alsa-lib");
    }

    static boolean supportedBionicBuild(String id) {
        return "fex-2610".equals(id) || "fex-2611".equals(id);
    }

    /** Guest thunks from the selected package, or FEX 2610 when 2611 shares that thunk. */
    static File guestThunks(Context context, LinuxEmulator.Installed emulator) {
        if (emulator == null) return null;
        File own = new File(emulator.dir, "share/fex-emu/GuestThunks");
        if (new File(own, "libvulkan-guest.so").isFile()) return own;
        LinuxEmulator.Installed shared = LinuxEmulator.find(context, "fex-2610");
        if (shared == null || shared == emulator) return null;
        File fallback = new File(shared.dir, "share/fex-emu/GuestThunks");
        return new File(fallback, "libvulkan-guest.so").isFile() ? fallback : null;
    }

    /** FEXServer that belongs to the FEX binary in the launch command, including a debug override name. */
    static File serverMatching(LinuxSession.Launch launch) {
        if (launch == null || launch.argv == null) return null;
        for (String arg : launch.argv) {
            if (arg == null || !(arg.endsWith("/FEX") || arg.endsWith("/FEX-override"))) continue;
            File fex = new File(arg);
            File server = new File(fex.getParentFile(), fex.getName().replace("FEX", "FEXServer"));
            if (server.isFile()) return server;
        }
        return null;
    }

    /**
     * What a 32-bit program needs besides the 64-bit files: FEX looks for its thunks of a 32-bit guest in the same folders with "_32"
     * appended ({@code <ThunkHostLibs>_32/libvulkan-host.so}, {@code <ThunkGuestLibs>_32/libvulkan-guest.so}). The guest thunk comes with the
     * app's 32-bit thunks (added to FEX 2610, which FEX 2611 shares), the host one is staged beside the staged FEX binary.
     */
    static void stageThunks32(Context context, File fexBinary) throws IOException {
        FexComponents.ensureThunks32(context, LinuxEmulator.find(context, "fex-2610"));
        File source = LinuxSession.stageAsset(context, "linux-fex-bionic", "libvulkan-host32.so", "linux-fex-bionic/libvulkan-host32.so");
        if (source == null || !source.isFile()) throw new IOException("Android FEX 32-bit Vulkan thunk is unavailable");
        File dir = new File(fexBinary.getParentFile().getPath() + "_32");
        Files.createDirectories(dir.toPath());
        File dest = new File(dir, "libvulkan-host.so");
        File stamp = new File(dest.getPath() + ".stamp");
        String id = source.length() + ":" + source.lastModified();
        if (!dest.isFile() || !stamp.isFile() || !id.equals(com.winlator.cmod.core.FileUtils.readString(stamp))) {
            if (!com.winlator.cmod.core.FileUtils.copy(source, dest)) throw new IOException("Cannot stage the 32-bit Vulkan thunk");
            com.winlator.cmod.core.FileUtils.chmod(dest, 0755);
            com.winlator.cmod.core.FileUtils.writeString(stamp, id);
        }
    }

    static File stageHost(Context context, LinuxEmulator.Installed emulator, String name) throws IOException {
        if (emulator != null && "fex-2611".equals(emulator.id)) return stage2611(context, emulator, name);
        return stage(context, name);
    }

    /** FEX 2611 host binaries come from the installed package, not the single shipped FEX 2610 asset. */
    private static File stage2611(Context context, LinuxEmulator.Installed emulator, String name) throws IOException {
        File dir = new File(context.getFilesDir(), "linux-fex-bionic/fex-2611");
        Files.createDirectories(dir.toPath());
        File dest = new File(dir, name);
        File source = "libvulkan-host.so".equals(name)
                ? LinuxSession.stageAsset(context, "linux-fex-bionic", name, "linux-fex-bionic/" + name)
                : new File(emulator.dir, "bin/" + name);
        if (source == null || !source.isFile())
            throw new IOException("Android FEX 2611 is missing " + name);
        File stamp = new File(dest.getPath() + ".stamp");
        String id = source.length() + ":" + source.lastModified();
        if (!dest.isFile() || !stamp.isFile() || !id.equals(com.winlator.cmod.core.FileUtils.readString(stamp))) {
            if (!com.winlator.cmod.core.FileUtils.copy(source, dest))
                throw new IOException("Cannot stage Android FEX 2611 " + name);
            com.winlator.cmod.core.FileUtils.chmod(dest, 0755);
            com.winlator.cmod.core.FileUtils.writeString(stamp, id);
        }
        return dest;
    }

    private static File stage(Context context, String name) throws IOException {
        File file = LinuxSession.stageAsset(context, "linux-fex-bionic", name, "linux-fex-bionic/" + name);
        if (file == null) throw new IOException("Cannot stage Android FEX asset " + name);
        // Debug builds only: Winlator/fex-bionic-override/<name> on shared storage (which cannot run programs, hence the copy) replaces the shipped file.
        File override = new File(android.os.Environment.getExternalStorageDirectory(), "Winlator/fex-bionic-override/" + name);
        if (override.isFile() && com.winlator.cmod.core.AppUtils.isDebugBuild(context)) {
            File copy = new File(file.getParentFile(), name + "-override");
            File stamp = new File(copy.getPath() + ".stamp");
            String id = override.length() + ":" + override.lastModified();
            if (!copy.isFile() || !stamp.isFile() || !id.equals(com.winlator.cmod.core.FileUtils.readString(stamp))) {
                if (com.winlator.cmod.core.FileUtils.copy(override, copy)) {
                    com.winlator.cmod.core.FileUtils.chmod(copy, 0755);
                    com.winlator.cmod.core.FileUtils.writeString(stamp, id);
                }
            }
            if (copy.isFile()) return copy;
        }
        return file;
    }
}
