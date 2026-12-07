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

/**
 * TEMPORARY ORACLE, delete at the end of phase 2 (docs/phase2c-launch-plan-slice-2026-12-07.md in the companion repository).
 * This is LinuxFexBionicSession exactly as it was at 0.3 ce69dd0 (only the class name changed): the old L5 builder, kept so the
 * tests can prove that LinuxFexBionicPlanner plus PlanExecutor produce the identical Launch and the identical files.
 */
public final class OldFexBionicSessionOracle {
    /** Environment key (in the guest environment map) whose value, a colon list of host libraries, becomes the FEX process's LD_PRELOAD. */
    public static final String HOST_PRELOAD = "SKY_HOST_PRELOAD";

    private OldFexBionicSessionOracle() {}

    static LinuxSession.Launch build(Context context, ImageFs imageFs, Container container,
            LinuxEmulator.Installed emulator, LinuxRootfs.Installed rootfs, File home,
            File directHome, File executable, List<String> arguments, Map<String, String> guestEnv,
            String libraries, List<String> preloads, JSONObject config, String appId) throws IOException, JSONException {
        // FEX 2611 uses the same guest Vulkan thunk as FEX 2610. The host binaries are selected separately.
        File guestThunks = guestThunks(context, emulator);
        if (emulator == null || !supportedBionicBuild(emulator.id) || guestThunks == null)
            throw new IOException("Android FEX requires installed FEX 2610 or FEX 2611 with the guest Vulkan thunk");
        File fex = stageHost(context, emulator, "FEX");
        stageHost(context, emulator, "FEXServer");
        stageHost(context, emulator, "libvulkan-host.so");
        File parent = LinuxSession.stageAsset(context, "linux-bionic", "bionic-launch-parent");
        if (parent == null) throw new IOException("Android FEX launch parent is unavailable");
        File directory = fex.getParentFile();
        Files.createDirectories(new File(rootfs.dir, "dev/shm").toPath());
        for (String name : new String[]{"tmp", "shm", "data", "config", "cache"})
            Files.createDirectories(new File(directory, name).toPath());
        // FEXServer makes its socket folder with a plain mkdir: on a fresh install data/fex-emu was not there yet and the first
        // launch died with "Couldn't create server pipe folder".
        Files.createDirectories(new File(directory, "data/fex-emu/Server").toPath());
        File configDirectory = new File(directory, "config/fex-emu");
        Files.createDirectories(configDirectory.toPath());
        File thunksDb = new File(guestThunks.getParentFile(), "ThunksDB.json");
        if (!thunksDb.isFile()) throw new IOException("Android FEX ThunksDB is unavailable");
        Files.copy(thunksDb.toPath(),
                new File(configDirectory, "ThunksDB.json").toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        JSONObject settings = config.getJSONObject("Config");
        settings.put("RootFS", rootfs.dir.getPath());
        settings.put("ThunkHostLibs", directory.getPath());
        settings.put("ThunkGuestLibs", guestThunks.getPath());
        EnvVars nativeEnv = LinuxBionicSession.nativeEnvironment(context, imageFs, container, directHome);
        // Frame generation (lsfg-vk): the game's Vulkan calls go through FEX's thunk to the host's loader, so the layer is
        // an Android layer in the host process's environment, not the glibc one the guest session gets.
        com.winlator.cmod.lsfg.LsfgManager.useHostRenderer(true);
        com.winlator.cmod.lsfg.LsfgManager.prepareLaunch(context, imageFs, container, nativeEnv);
        Map<String, String> guest = new LinkedHashMap<>(guestEnv);
        guest.put("HOME", directHome.getPath());
        guest.put("XDG_DATA_HOME", new File(home, ".local/share").getPath());
        guest.put("XDG_CONFIG_HOME", new File(home, ".config").getPath());
        guest.put("XDG_CACHE_HOME", new File(home, ".cache").getPath());
        guest.put("LD_LIBRARY_PATH", libraries);
        guest.put("LD_PRELOAD", String.join(":", preloads));
        if (appId != null) {
            guest.put("SteamAppId", appId);
            guest.put("SteamGameId", appId);
            guest.put("STEAM_COMPAT_APP_ID", appId);
        }
        guest.put("BL_SYSV_DIR", new File(context.getFilesDir(), "linux-session/shm/wnsysv").getPath());
        // A Steam game talks to the client through files and sockets in the client's /tmp and /dev/shm (SKY_PATHMAP_*).
        guest.put("SKY_DIRECT_TMP", appId != null && guestEnv.containsKey("SKY_PATHMAP_TMP")
                ? guestEnv.get("SKY_PATHMAP_TMP") : new File(directory, "tmp").getPath());
        guest.put("SKY_DIRECT_X11", new File(imageFs.getRootDir(), "usr/tmp/.X11-unix").getPath());
        guest.put("SKY_DIRECT_HOME", home.getPath());
        guest.put("SKY_DIRECT_SHM", new File(rootfs.dir, "dev/shm").getPath());
        guest.put("PULSE_SERVER", nativeEnv.get("PULSE_SERVER"));
        prepareGuestAudio(directory, rootfs.dir, guest);
        JSONArray entries = new JSONArray();
        guest.forEach((key, value) -> entries.put(key + "=" + value));
        settings.put("Env", entries);
        File configFile = new File(directory, appId != null ? appId + ".json" : "Direct.json");
        Files.write(configFile.toPath(), config.toString().getBytes(StandardCharsets.UTF_8));
        nativeEnv.remove("LD_PRELOAD");
        // Libraries for the FEX process itself (the guest gets its own LD_PRELOAD through FEX's config).
        List<String> hostPreloads = new ArrayList<>();
        if (guestEnv.containsKey(HOST_PRELOAD)) hostPreloads.add(guestEnv.get(HOST_PRELOAD));
        // A system call Android's seccomp filter refuses answers ENOSYS instead of killing the process, and its number is logged to
        // Winlator/logs/sigsys.log (the filter differs between Android versions; see tools/linux-shim/sigsys.c).
        File sigsys = LinuxSession.stageAsset(context, "linux-shim", "libskysigsys.so");
        if (sigsys != null) {
            hostPreloads.add(sigsys.getPath());
            nativeEnv.put("SKY_SIGSYS_LOG", new File(android.os.Environment.getExternalStorageDirectory(), "Winlator/logs/sigsys.log").getPath());
        }
        if (!hostPreloads.isEmpty()) nativeEnv.put("LD_PRELOAD", String.join(":", hostPreloads));
        nativeEnv.put("LD_LIBRARY_PATH", platformTlsDirectory(directory).getPath() + ":" + nativeEnv.get("LD_LIBRARY_PATH"));
        // Lower-case names are Mesa driconf options (tu_allow_concurrent_binning, disable_conservative_lrz, ...), which Mesa
        // also reads from the environment.
        guestEnv.forEach((key, value) -> {
            if (key.startsWith("FEX_") || key.startsWith("TU_") || key.startsWith("MESA_") || key.equals(key.toLowerCase(java.util.Locale.ROOT)))
                nativeEnv.put(key, value);
        });
        // Debugging: KEY=value lines of Winlator/fex-host.env go to the FEX host process only (the one that loads Turnip), not
        // to the guest, so Mesa's GPU tracing (MESA_GPU_TRACES) does not reach the game's CEF helpers. Local development builds
        // only: any app that can write shared storage could otherwise put an LD_PRELOAD into the game's host process.
        File hostExtra = new File(android.os.Environment.getExternalStorageDirectory(), "Winlator/fex-host.env");
        if (com.winlator.cmod.BuildConfig.LINUX_TEST_PROGRAMS && hostExtra.isFile()) {
            for (String line : new String(Files.readAllBytes(hostExtra.toPath()), StandardCharsets.UTF_8).split("\n")) {
                int eq = line.indexOf('=');
                if (eq <= 0 || line.startsWith("#")) continue;
                String key = line.substring(0, eq).trim(), value = line.substring(eq + 1).trim();
                // LD_PRELOAD is added to the preloads above, not put in their place
                if ("LD_PRELOAD".equals(key) && nativeEnv.has(key)) value = nativeEnv.get(key) + ":" + value;
                nativeEnv.put(key, value);
            }
        }
        nativeEnv.put("FEX_APP_CONFIG", configFile.getPath());
        nativeEnv.put("FEX_ROOTFS", rootfs.dir.getPath());
        // The thunk selection: a Steam game's from its launch files, a direct launch's from its FEX configuration. Both lack it when
        // the container turned FEX's thunks off, but this route draws only through the Vulkan thunk (the GPU driver is Android's), so
        // that one stays on.
        JSONObject thunks = config.optJSONObject("ThunksDB");
        if (appId != null) {
            File steamThunks = new File(home, ".skynet/steam-emulator/" + appId + ".thunks64.json");
            if (steamThunks.isFile())
                thunks = new JSONObject(new String(Files.readAllBytes(steamThunks.toPath()), StandardCharsets.UTF_8)).optJSONObject("ThunksDB");
        }
        if (thunks == null)
            thunks = new JSONObject("{\"Vulkan\": 1, \"GL\": 0, \"drm\": 0, \"asound\": 0, \"WaylandClient\": 0, \"cuda\": 0}");
        File thunkConfig = new File(directory, appId != null ? "ThunkConfig64-" + appId + ".json" : "ThunkConfig64.json");
        Files.write(thunkConfig.toPath(), new JSONObject().put("ThunksDB", thunks).toString().getBytes(StandardCharsets.UTF_8));
        nativeEnv.put("FEX_THUNKCONFIG", thunkConfig.getPath());
        nativeEnv.put("FEX_SERVERSOCKETPATH", new File(directory, "server").getPath());
        nativeEnv.put("FEX_SHM_DIR", new File(directory, "shm").getPath());
        nativeEnv.put("FEX_NEEDSSECCOMP", "1");
        nativeEnv.put("XDG_DATA_HOME", new File(directory, "data").getPath());
        nativeEnv.put("XDG_CONFIG_HOME", new File(directory, "config").getPath());
        nativeEnv.put("XDG_CACHE_HOME", new File(directory, "cache").getPath());
        Map<String, String> memoryEnv = new LinkedHashMap<>();
        for (String entry : nativeEnv.toStringArray()) {
            int separator = entry.indexOf('=');
            memoryEnv.put(entry.substring(0, separator), entry.substring(separator + 1));
        }
        LinuxGpuMemory.prepare(context, container, memoryEnv, true, true);
        List<String> env = new ArrayList<>();
        memoryEnv.forEach((key, value) -> env.add(key + "=" + value));
        List<String> argv = new ArrayList<>(Arrays.asList(parent.getPath(), fex.getPath(), executable.getPath()));
        argv.addAll(arguments);
        String cores = container.getCPUList();
        if (cores != null && !cores.isEmpty()) {
            int mask = com.winlator.cmod.core.ProcessHelper.getAffinityMask(cores);
            if (mask == 0) throw new IOException("Android FEX CPU affinity selects no cores");
            argv.addAll(0, Arrays.asList("/system/bin/taskset", Integer.toHexString(mask)));
        }
        return new LinuxSession.Launch(argv.toArray(new String[0]), env.toArray(new String[0]),
                executable.getParentFile(), "fex_bionic");
    }

    static LinuxSession.Launch buildDirect(Context context, ImageFs imageFs, Container container,
            String[] command, List<String> environment, File home) throws IOException, JSONException {
        int at = validateDirectCommand(command);
        int variables = Integer.parseInt(command[at + 3]);
        int first = at + 5;
        File executable = LinuxSession.hostFile(context, container, command[at + 1]);
        if (executable == null || LinuxSession.elfMachine(executable) != 62)
            throw new IOException("Android FEX requires an installed x86-64 executable");
        LinuxEmulator.Installed emulator = LinuxEmulator.resolve(context, container);
        LinuxRootfs.Installed rootfs = LinuxRootfs.resolve(context, container);
        if (rootfs == null) throw new IOException(LinuxFex.NEEDS_ROOTFS);
        Map<String, String> guest = new LinkedHashMap<>();
        for (String entry : environment) {
            int separator = entry.indexOf('=');
            if (separator > 0) guest.put(entry.substring(0, separator), entry.substring(separator + 1));
        }
        for (int index = first; index < first + variables; ++index) {
            String entry = command[index];
            int separator = entry.indexOf('=');
            if (separator <= 0) throw new IOException("Invalid Android FEX guest environment entry");
            guest.put(entry.substring(0, separator), entry.substring(separator + 1));
        }
        List<String> preloads = new ArrayList<>();
        for (String name : new String[]{"libskyplatform_x64.so", "libskysysv_x64.so",
                "libskysockets_x64.so", "libskyshim_x64.so", "libcefnosb_x64.so", "libskyshm_x64.so"}) {
            File asset = LinuxSession.stageAsset(context, "linux-shim", name);
            if (asset == null) throw new IOException("Android FEX guest shim unavailable: " + name);
            preloads.add(asset.getPath());
        }
        // The in-game temporal upscaler (SGSR 2, see LinuxUpscale): an x86-64 shim in front of the others; it does nothing without SKY_UP.
        String upscale = guest.get("SKY_UP");
        if (upscale != null && !upscale.isEmpty()) {
            File up = LinuxSession.stageAsset(context, "linux-shim", "libskyup_x64.so");
            if (up != null) preloads.add(0, up.getPath());
        }
        JSONObject config = new JSONObject(new String(Files.readAllBytes(
                new File(home, ".config/fex-emu/Config.json").toPath()), StandardCharsets.UTF_8));
        String libraries = executable.getParent() + ":" + guest.getOrDefault("LD_LIBRARY_PATH", "")
                .replace("/root", home.getPath());
        LinuxSession.Launch launch = build(context, imageFs, container, emulator, rootfs, home, home, executable,
                Arrays.asList(command).subList(first + variables, command.length),
                guest, libraries, preloads, config, null);
        File workingDirectory = executable.getParentFile();
        if ("BeamNG.drive.x64".equals(executable.getName()) && "BinLinux".equals(workingDirectory.getName())) {
            String gameRoot = container.getExtra("gameRoot");
            workingDirectory = gameRoot.isEmpty() ? workingDirectory.getParentFile()
                    : LinuxSession.hostFile(context, container, gameRoot);
            if (workingDirectory == null || !workingDirectory.isDirectory())
                throw new IOException("BeamNG game data root is unavailable: " + gameRoot);
        }
        return new LinuxSession.Launch(launch.argv, launch.hostEnv, workingDirectory, launch.executionMode);
    }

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

    public static com.winlator.cmod.core.ContainerProcess startServer(
            com.winlator.cmod.xenvironment.XEnvironment environment, LinuxSession.Launch launch,
            com.winlator.cmod.core.Callback<String> output) throws IOException, InterruptedException {
        File executable = serverMatching(launch);
        if (executable == null) executable = stage(environment.getContext(), "FEXServer");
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

    private static File stageHost(Context context, LinuxEmulator.Installed emulator, String name) throws IOException {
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
