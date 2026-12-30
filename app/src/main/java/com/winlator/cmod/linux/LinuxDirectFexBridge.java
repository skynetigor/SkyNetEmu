package com.winlator.cmod.linux;

import android.content.Context;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.util.Log;
import com.skynetemu.app.launch.PlanExecutor;
import com.skynetemu.app.launch.linux.SniperLibraryFact;
import com.skynetemu.app.launch.linux.SteamBridgeFinishPlanner;
import com.skynetemu.app.launch.linux.SteamBridgeGame;
import com.skynetemu.app.platform.SteamGameLauncher;
import com.skynetemu.app.launch.linux.SteamBridgeInputs;
import com.skynetemu.app.launch.linux.SteamBridgeLaunchFacts;
import com.skynetemu.app.launch.linux.SteamBridgePlanner;
import com.skynetemu.app.launch.linux.SteamBridgeVariant;
import com.skynetemu.core.api.LaunchPlan;
import com.skynetemu.core.api.PlannedHook;
import com.winlator.cmod.container.Container;
import com.winlator.cmod.core.Callback;
import com.winlator.cmod.core.ContainerProcess;
import com.winlator.cmod.xenvironment.XEnvironment;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONException;

/**
 * One fixed Steam game, launched by the Android owner rather than a traced guest parent (inventory variant L7).
 *
 * <p>This class is the bridge's edge and its supervisor. The launch itself is planned as data: {@link SteamBridgePlanner} (the
 * game's files and environment), the variant's own planner (Box64, FEX or Cross86 on Android's libraries) and {@link SteamBridgeFinishPlanner}. What stays here is reading the device (the checks of the request, the
 * staged libraries, the facts about links and the sniper runtime), carrying out the plans' file effects, and the supervisor: the local socket
 * the Steam client's launcher asks over, the game's process, the Android FEX server and their stop.
 *
 * <p>A game is described by its adapter ({@link SteamGameLauncher#bridgeGame}), or by its files when it has none ({@code SteamBridgeGames.installed}).
 */
public final class LinuxDirectFexBridge implements AutoCloseable {
    public static final String EXTRA = "linuxDirectFex";
    private static final String TAG = "LinuxDirectFex";

    /** A launch and what the supervisor must do around it. */
    private static final class Prepared {
        final LinuxSession.Launch launch;
        /** The plan asks for the Android FEX server before the game (hook {@code fex-server}). */
        final boolean fexServer;
        /** The environment of the Venus server the game needs next to it (Cross86 only), or null. */
        final String[] venusHostEnv;

        Prepared(LinuxSession.Launch launch, boolean fexServer, String[] venusHostEnv) {
            this.launch = launch;
            this.fexServer = fexServer;
            this.venusHostEnv = venusHostEnv;
        }
    }

    private final XEnvironment environment;
    private final Container container;
    private final LinuxRuntime.Installed runtime;
    private final Callback<String> output;
    private final LocalServerSocket server;
    private final String socketName = "skynet-fex-" + UUID.randomUUID();
    private final Map<String, String> sessionEnv = new LinkedHashMap<>();
    private final File directory;
    private volatile boolean stopped;
    private volatile boolean suspended;
    private volatile boolean venus;
    private volatile ContainerProcess game;
    private volatile ContainerProcess bionicServer;
    private volatile LocalSocket connection;

    /** Every Steam session has the bridge: it is what starts the games. */
    public static boolean enabled(String[] command) {
        return Arrays.asList(command).contains(LinuxSession.STEAM_MARKER);
    }

    public LinuxDirectFexBridge(XEnvironment environment, Container container,
            LinuxRuntime.Installed runtime, Callback<String> output) throws IOException {
        this.environment = environment;
        this.container = container;
        this.runtime = runtime;
        this.output = output;
        directory = new File(environment.getContext().getFilesDir(), "linux-session/direct-fex");
        Files.createDirectories(directory.toPath());
        server = new LocalServerSocket(socketName);
    }

    /**
     * The Steam host's session ({@code /system/bin/env -i KEY=value... <loader> ...}) with the bridge's socket and its client program as two more
     * entries. Its environment is kept for the games.
     */
    public LinuxSession.Launch attach(LinuxSession.Launch launch) {
        List<String> argv = new ArrayList<>(Arrays.asList(launch.argv));
        int dash = argv.indexOf("-i");
        if (dash < 0) throw new IllegalArgumentException("Missing isolated Steam environment");
        int end = dash + 1;
        while (end < argv.size() && argv.get(end).indexOf('=') > 0 && !argv.get(end).startsWith("/")) {
            String entry = argv.get(end);
            int separator = entry.indexOf('=');
            // What the games get is the guest's environment: not what makes this glibc session work (the path table, the loader, the preload).
            String name = entry.substring(0, separator);
            if (!name.equals("LD_PRELOAD") && !name.equals("SKY_PATHMAP") && !name.equals("SKY_ROOT") && !name.equals("SKY_LIBPATH")
                    && !name.equals("SKY_LOADER") && !name.equals("SKY_SELF")) sessionEnv.put(name, entry.substring(separator + 1));
            end++;
        }
        argv.add(end, "SKY_DIRECT_FEX_SOCKET=" + socketName);
        argv.add(end + 1, "SKY_DIRECT_FEX_CLIENT=" + new File(environment.getContext().getApplicationInfo().nativeLibraryDir, "libdirect_fex_client.so").getPath());
        Thread listener = new Thread(this::serve, "linux-direct-fex");
        listener.setDaemon(true);
        listener.start();
        return new LinuxSession.Launch(argv.toArray(new String[0]), launch.hostEnv, launch.workingDir, launch.executionMode);
    }

    private static String readText(DataInputStream input) throws IOException {
        int length = input.readInt();
        if (length < 0 || length > 4096) throw new IOException("Direct FEX string exceeds limit");
        byte[] bytes = new byte[length];
        input.readFully(bytes);
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (text.indexOf('\0') >= 0 || !Arrays.equals(bytes, text.getBytes(StandardCharsets.UTF_8)))
            throw new IOException("Invalid direct FEX UTF-8 string");
        return text;
    }

    private void serve() {
        while (!stopped) {
            try (LocalSocket socket = server.accept()) {
                connection = socket;
                socket.setSoTimeout(10000);
                if (socket.getPeerCredentials().getUid() != android.os.Process.myUid())
                    throw new IOException("Direct FEX peer belongs to another UID");
                DataInputStream input = new DataInputStream(socket.getInputStream());
                DataOutputStream result = new DataOutputStream(socket.getOutputStream());
                try {
                    if (input.readInt() != 1) throw new IOException("Unsupported direct FEX request");
                    String requested = readText(input);
                    if (!requested.matches("[0-9]{1,10}")) throw new IOException("Unsupported direct FEX game");
                    int count = input.readInt();
                    if (count < 1 || count > 64) throw new IOException("Direct FEX argument count exceeds limit");
                    List<String> command = new ArrayList<>();
                    int bytes = 0;
                    for (int index = 0; index < count; ++index) {
                        String word = readText(input);
                        bytes += word.getBytes(StandardCharsets.UTF_8).length;
                        if (bytes > 32768) throw new IOException("Direct FEX arguments exceed limit");
                        command.add(word);
                    }
                    int variables = input.readInt();
                    if (variables < 0 || variables > SteamGameLauncher.BRIDGE_VARIABLES.size())
                        throw new IOException("Direct FEX environment count exceeds limit");
                    Map<String, String> overrides = new LinkedHashMap<>();
                    for (int index = 0; index < variables; ++index) {
                        String key = readText(input), value = readText(input);
                        if (!SteamGameLauncher.BRIDGE_VARIABLES.contains(key) || overrides.put(key, value) != null)
                            throw new IOException("Unsupported or repeated direct FEX variable");
                    }
                    Prepared prepared = prepare(requested, command, overrides);
                    LinuxSession.Launch launch = prepared.launch;
                    socket.setSoTimeout(0);
                    CountDownLatch exited = new CountDownLatch(1);
                    AtomicInteger status = new AtomicInteger(126);
                    synchronized (this) {
                        if (stopped) throw new IOException("Direct FEX session is stopping");
                        if (prepared.fexServer) startBionicServer(launch);
                        if (prepared.venusHostEnv != null && !venus) {
                            // Cross86: Mesa's Venus driver in the game sends its Vulkan calls to a server the app runs on the phone's driver
                            LinuxVenus.startFor(environment.getContext(), prepared.venusHostEnv);
                            venus = true;
                        }
                        game = environment.startProcess(launch.argv, launch.hostEnv, launch.workingDir,
                                code -> { status.set(code); exited.countDown(); }, output);
                        game.setSuspended(suspended);
                        Log.i(TAG, "Steam requester=" + socket.getPeerCredentials().getPid()
                                + " direct_supervisor=" + game.getPid());
                    }
                    ContainerProcess owned = game;
                    Thread disconnect = new Thread(() -> {
                        try {
                            input.read();
                        } catch (IOException error) {
                            if (!stopped) Log.i(TAG, "Steam launch connection closed");
                        } finally {
                            owned.requestStop();
                            exited.countDown();
                        }
                    }, "direct-fex-steam-stop");
                    disconnect.setDaemon(true);
                    disconnect.start();
                    if (!exited.await(24, TimeUnit.HOURS)) throw new IOException("Direct FEX launch deadline exceeded");
                    owned.requestStop();
                    if (!owned.awaitStop(7000)) throw new IOException("Direct FEX descendants remain alive");
                    if (bionicServer != null) {
                        bionicServer.requestStop();
                        if (!bionicServer.awaitStop(7000)) throw new IOException("Android FEX server descendants remain alive");
                    }
                    result.writeInt(status.get());
                    result.flush();
                } catch (IOException | JSONException | IllegalArgumentException | IllegalStateException error) {
                    if (!stopped) {
                        Log.e(TAG, "Direct FEX launch refused", error);
                        if (output != null) output.call("SkyNetEmu: direct FEX launch failed: " + error.getMessage());
                        result.writeInt(126);
                        result.flush();
                    }
                } finally {
                    if (game != null) game.requestStop();
                    game = null;
                    releaseVenus();
                    if (bionicServer != null) bionicServer.requestStop();
                    bionicServer = null;
                }
            } catch (IOException error) {
                if (!stopped) Log.e(TAG, "Direct FEX connection failed", error);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                Log.e(TAG, "Direct FEX launch interrupted", error);
                close();
            } finally {
                connection = null;
            }
        }
    }

    private void startBionicServer(LinuxSession.Launch launch) throws IOException, InterruptedException {
        bionicServer = LinuxFexBionicSession.startServer(environment, launch, output);
        bionicServer.setSuspended(suspended);
    }

    /** Which emulator runs the game (the container's settings). */
    private static SteamBridgeVariant variant(Container container) {
        if (LinuxEmulator.CROSS86.equals(LinuxEmulator.choice(container))) return SteamBridgeVariant.CROSS86_BIONIC;
        return LinuxEmulator.FEX.equals(LinuxEmulator.choice(container))
                ? SteamBridgeVariant.FEX_BIONIC : SteamBridgeVariant.BOX64_BIONIC;
    }

    /**
     * The edge of one launch: reads the device in the order the old code read it, plans (see the class comment), carries out the effects and
     * lets the variant's own edge build its launch. The checks of the request come first and fail with the same messages as before.
     */
    private Prepared prepare(String appId, List<String> command, Map<String, String> overrides)
            throws IOException, JSONException {
        Context context = environment.getContext();
        File home = this.container.getLinuxHomeDir();
        // The game's folder in whichever Steam library holds it (the container's own, or one on shared storage).
        File requested = LinuxSession.hostFile(context, this.container, command.get(0));
        LinuxSteamGames.Game installed = LinuxSteamGames.gameOfProgram(this.container, appId, requested);
        File gameRoot = installed != null ? LinuxSteamGames.installFolder(this.container, installed) : null;
        LinuxRootfs.Installed rootfs = LinuxRootfs.resolve(context, this.container);
        SteamBridgeGame game = SteamGameLauncher.bridgeGame(appId);
        File scoutRuntime = new File(home, ".local/share/Steam/steamapps/common/SteamLinuxRuntime/steam-runtime");
        if (game == null && gameRoot != null && requested != null && rootfs != null) {
            game = com.skynetemu.app.launch.linux.SteamBridgeGames.installed(appId, gameRoot, requested, rootfs.dir, scoutRuntime);
            if (game != null) Log.i(TAG, "No adapter for " + appId + ": " + game);
        }
        if (game == null) throw new IOException("The app cannot tell which x86 program starts this game (" + command.get(0) + ")");
        if (gameRoot == null || !gameRoot.isDirectory()) gameRoot = new File(home, ".local/share/Steam/steamapps/common/" + game.getFolder());
        File executable = new File(gameRoot, game.getExecutable()).getCanonicalFile();
        if (requested == null || (!requested.getCanonicalFile().equals(executable)
                && (game.getScript() == null || !requested.getCanonicalFile().equals(new File(gameRoot, game.getScript()).getCanonicalFile()))))
            throw new IOException("The direct FEX bridge accepts only the installed Steam entry point of " + game.getFolder() + " (" + executable + "); Steam asked for " + command);
        int machine = game.is32() ? 3 : 62;
        if (!executable.isFile() || LinuxSession.elfMachine(executable) != machine)
            throw new IOException(game.getFolder() + "'s installed " + (game.is32() ? "x86" : "x86-64") + " executable is unavailable");
        Container container = LinuxEmulatorSetup.forProgram(context, this.container, machine);
        LinuxEmulator.Installed emulator = LinuxEmulator.resolve(context, container);
        if (rootfs == null) throw new IOException("The game needs an x86-64 root filesystem (Components, Linux Root filesystem)");
        if (game.is32() && (emulator == null || !LinuxEmulator.FEX.equals(emulator.emulator)))
            throw new IOException("A 32-bit game needs FEX (Components, Linux Emulator)");
        game = com.skynetemu.app.launch.linux.SteamBridgeGames.complete(game, gameRoot, rootfs.dir, scoutRuntime);
        SteamBridgeVariant variant = variant(container);

        // Read: the developer's extra variables and the libraries the variant preloads, staged out of the APK.
        String extraEnvText = null;
        File extraEnv = new File(android.os.Environment.getExternalStorageDirectory(), "Winlator/game-" + game.getAppId() + ".env");
        if (extraEnv.isFile()) extraEnvText = new String(Files.readAllBytes(extraEnv.toPath()), StandardCharsets.UTF_8);
        Map<String, String> assets = new LinkedHashMap<>();
        for (String name : game.getHostPreloads()) assets.put(name, asset(name).getPath());
        for (String name : SteamBridgePlanner.requiredAssets(variant, game)) assets.put(name, asset(name).getPath());

        File rt = LinuxRuntime.rootDir(context, runtime.id);
        File directHome = new File(directory, "home");
        File steam = new File(home, ".local/share/Steam");
        Set<String> scout = new HashSet<>();
        for (String relative : game.getLegacyLibraries()) {
            File source = new File(steam, "steamapps/common/SteamLinuxRuntime/steam-runtime/" + relative);
            if (source.isFile()) scout.add(source.getPath());
        }
        Set<String> inTheWay = new HashSet<>();
        for (String place : SteamBridgePlanner.linkPlaces(directory.getPath(), game)) {
            java.nio.file.Path path = new File(place).toPath();
            if (!Files.isSymbolicLink(path) && Files.exists(path)) inTheWay.add(place);
        }
        String fexConfig = null;
        if (variant == SteamBridgeVariant.FEX_BIONIC)
            fexConfig = new String(Files.readAllBytes(new File(home,
                    ".skynet/steam-emulator/" + game.getAppId() + ".fex.json").toPath()), StandardCharsets.UTF_8);
        String shm = variant == SteamBridgeVariant.FEX_BIONIC && game.getSteamIpc()
                ? LinuxSession.sessionDirectory(context, "shm").getPath() : null;

        // Plan 1: the game's files and environment; then carry out its file effects.
        SteamBridgeInputs inputs = new SteamBridgeInputs(variant, game, command, overrides, new LinkedHashMap<>(sessionEnv), extraEnvText,
                assets, home.getPath(), gameRoot.getPath(), executable.getPath(), steam.getPath(), directory.getPath(), rt.getPath(),
                context.getFilesDir().getPath(), environment.getImageFs().getRootDir().getPath(), shm, rootfs.dir.getPath(), scout, inTheWay,
                sniperFacts(game, steam, new File(directory, "sniper-" + game.getAppId())),
                new File(home, ".skynet/steamhost/" + (game.is32() ? "x86" : "x64")).getPath(),
                LinuxSession.inputDir(context).getPath(), com.winlator.cmod.inputcontrols.NativeInputTransport.isEnabled());
        LaunchPlan prepared = SteamBridgePlanner.plan(inputs);
        PlanExecutor.apply(prepared);
        // The bundled copies of the sniper libraries the runtime does not have: staged after the plan's links are in place.
        for (String name : SteamBridgePlanner.sniperFontsToStage(prepared)) {
            if (LinuxSession.stageAsset(context, "linux-session/direct-fex/sniper-" + game.getAppId(), name,
                    "linux/sniper-fontlibs/" + name) == null)
                throw new IOException("Cannot prepare the font library " + name);
        }

        // Plan 2: the variant's own launch, through its own edge.
        LinuxSession.Launch launch;
        List<String> pairs = SteamBridgePlanner.environmentPairs(prepared);
        switch (variant) {
            case BOX64_BIONIC:
                launch = LinuxBox64BionicDirect.build(context, environment.getImageFs(), container,
                        prepared.getArguments().toArray(new String[0]), pairs, directHome, game.getBox64Binary());
                if (launch == null) throw new IOException(game.getFolder() + " requires the installed Android Box64 bionic runtime");
                break;
            case CROSS86_BIONIC:
                List<String> gameShims = new ArrayList<>();
                for (String name : game.getPreloads()) gameShims.add(asset(name).getPath());
                launch = LinuxCross86BionicDirect.build(context, environment.getImageFs(), container,
                        prepared.getArguments().toArray(new String[0]), pairs, directHome, gameShims);
                break;
            default:
                launch = LinuxFexBionicDirect.buildSteam(context, environment.getImageFs(), container, emulator, rootfs, home, directHome,
                        executable, prepared.getArguments(), prepared.getChildEnvironment(), SteamBridgePlanner.libraryPath(prepared),
                        prepared.getChildPreload(), fexConfig, game.getAppId());
                break;
        }

        // Plan 3: what the bridge adds to that launch.
        LaunchPlan finished = SteamBridgeFinishPlanner.plan(new SteamBridgeLaunchFacts(variant, game, gameRoot.getPath(),
                Arrays.asList(launch.argv), Arrays.asList(launch.hostEnv), launch.workingDir == null ? null : launch.workingDir.getPath(),
                launch.executionMode, container.getCPUList()));
        List<String> hostEnv = new ArrayList<>();
        for (Map.Entry<String, String> entry : finished.getEnvironment().entrySet()) hostEnv.add(entry.getKey() + "=" + entry.getValue());
        boolean fexServer = false;
        for (PlannedHook hook : finished.getHooks()) if (SteamBridgeFinishPlanner.FEX_SERVER_HOOK.equals(hook.getName())) fexServer = true;
        return new Prepared(new LinuxSession.Launch(finished.getArguments().toArray(new String[0]), hostEnv.toArray(new String[0]),
                finished.getWorkingDirectory() == null ? null : new File(finished.getWorkingDirectory()), finished.getMode()), fexServer,
                withHostPreloads(launch.venusHostEnv, game, assets));
    }

    /**
     * The game's host-process preloads (the pool allocator that keeps Turnip's retained blocks under vm.max_map_count) for the Venus server of a
     * Cross86 launch: Turnip runs in that process there, not in a FEX host. Null stays null (no Venus server).
     */
    private static String[] withHostPreloads(String[] venusEnv, SteamBridgeGame game, Map<String, String> assets) {
        if (venusEnv == null || game.getHostPreloads().isEmpty()) return venusEnv;
        List<String> env = new ArrayList<>();
        for (String entry : venusEnv) if (!entry.startsWith("LD_PRELOAD=")) env.add(entry);
        List<String> libraries = new ArrayList<>();
        for (String name : game.getHostPreloads()) libraries.add(assets.get(name));
        env.add("LD_PRELOAD=" + String.join(":", libraries));
        return env.toArray(new String[0]);
    }

    /**
     * The sniper-runtime libraries of the game as the old code looked them up: in every installed {@code sniper_platform_*} runtime (the last
     * one holding the library wins), and whether the library's place in the game's font folder is a link left by an earlier run.
     */
    private static Map<String, SniperLibraryFact> sniperFacts(SteamBridgeGame game, File steam, File fonts) {
        Map<String, SniperLibraryFact> facts = new LinkedHashMap<>();
        if (game.getSniperLibraries().isEmpty()) return facts;
        File[] runtimes = new File(steam, "steamapps/common/SteamLinuxRuntime_sniper").listFiles((dir, name) -> name.startsWith("sniper_platform_"));
        for (String name : game.getSniperLibraries()) {
            File target = null;
            if (runtimes != null) for (File runtime : runtimes) {
                File[] versions = new File(runtime, "files/lib/x86_64-linux-gnu").listFiles((dir, file) -> file.startsWith(name + "."));
                if (versions != null && versions.length > 0) target = versions[0];
            }
            facts.put(name, new SniperLibraryFact(target == null ? null : target.getPath(), Files.isSymbolicLink(new File(fonts, name).toPath())));
        }
        return facts;
    }

    private File asset(String name) throws IOException {
        File file = LinuxSession.stageAsset(environment.getContext(), "linux-shim", name);
        if (file == null) throw new IOException("Cannot stage direct FEX platform library " + name);
        return file;
    }

    public synchronized void setSuspended(boolean value) {
        suspended = value;
        if (game != null) game.setSuspended(value);
        if (bionicServer != null) bionicServer.setSuspended(value);
    }

    public int getPid() {
        ContainerProcess current = game;
        return current == null ? -1 : current.getPid();
    }

    private synchronized void releaseVenus() {
        if (!venus) return;
        venus = false;
        LinuxVenus.release();
    }

    @Override public synchronized void close() {
        stopped = true;
        releaseVenus();
        if (game != null) game.requestStop();
        if (bionicServer != null) bionicServer.requestStop();
        try {
            server.close();
        } catch (IOException error) {
            Log.w(TAG, "Cannot close direct FEX launch socket", error);
        }
        try {
            if (connection != null) connection.close();
        } catch (IOException error) {
            Log.w(TAG, "Cannot close Steam direct FEX connection", error);
        }
    }
}
