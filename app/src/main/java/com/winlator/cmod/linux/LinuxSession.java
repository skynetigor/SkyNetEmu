package com.winlator.cmod.linux;

import android.content.Context;
import android.os.Environment;
import android.os.Process;
import android.util.Log;

import com.winlator.cmod.container.Container;
import com.winlator.cmod.core.FileUtils;
import com.winlator.cmod.gameprofile.GameProfiles;
import com.winlator.cmod.xenvironment.ImageFs;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Builds the proot command line and environment that run a program inside a Linux runtime:
 * a glibc aarch64 rootfs, entered with the runtime's own proot, whose windows are drawn by the
 * app's X server.
 */
public final class LinuxSession {
    public static final class Launch {
        public final String[] argv;
        public final String[] hostEnv;
        public final File workingDir;
        public final String executionMode;
        public final String box64Build;
        /** The environment of the Venus server this session needs next to it (Cross86 only), or null. */
        public final String[] venusHostEnv;

        Launch(String[] argv, String[] hostEnv, File workingDir, String executionMode) {
            this(argv, hostEnv, workingDir, executionMode, "");
        }

        Launch(String[] argv, String[] hostEnv, File workingDir, String executionMode, String box64Build) {
            this(argv, hostEnv, workingDir, executionMode, box64Build, null);
        }

        Launch(String[] argv, String[] hostEnv, File workingDir, String executionMode, String box64Build, String[] venusHostEnv) {
            this.venusHostEnv = venusHostEnv;
            this.argv = argv;
            this.hostEnv = hostEnv;
            this.workingDir = workingDir;
            this.executionMode = executionMode;
            this.box64Build = box64Build;
        }
    }

    private static final String TAG = "LinuxSession";
    /** Container extra: "sw" (default) draws Vulkan frames with a CPU copy, "native" leaves the driver's own presentation. */
    public static final String EXTRA_VULKAN_PRESENT = "linuxVulkanPresent";
    /** Container extra: "software" (default, llvmpipe) or "zink" (OpenGL on the Turnip Vulkan driver). */
    public static final String EXTRA_GL_DRIVER = "linuxGlDriver";
    /** "0" when a finger should not act where it touches (the touchpad way is used); on when absent. */
    public static final String EXTRA_TOUCHSCREEN = "linuxTouchscreen";
    /** On a Steam game's shortcut: "0" starts the whole Steam client; absent, the client starts without its window. */
    public static final String EXTRA_STEAM_MINIMAL = "steamMinimal";
    /** A Steam game's Steam client state at its start: "1" offline, "0" online, empty leaves the client as it is. */
    public static final String EXTRA_STEAM_OFFLINE = "steamOffline";
    /** Container extra: "0" keeps the Steam client's web helper drawing on the CPU; otherwise it draws on the GPU (steam-taskset.sh). */
    public static final String EXTRA_STEAM_GPU = "linuxSteamGpu";
    /** "0" hides the button that opens the on-screen keyboard; shown when absent. */
    public static final String EXTRA_KEYBOARD_BUTTON = "linuxKeyboardButton";
    /** "0" stops the keyboard opening by itself when a text field is tapped; on when absent. */
    public static final String EXTRA_AUTO_KEYBOARD = "linuxAutoKeyboard";

    private LinuxSession() {}

    /**
     * The X display number the guest uses. libxcb tries the abstract socket "@/tmp/.X11-unix/X<n>" before the file, and
     * abstract sockets are shared by every app on the device: another app's X server on display 0 (Bannerlator, for
     * one) answers first and refuses us, and libxcb does not fall back. A number of our own avoids that clash.
     */
    public static int displayNumber() {
        return 100 + Process.myUid() % 800;
    }

    /** The ELF header's machine type of a file: 62 is x86-64, 3 is 32-bit x86, 183 is AArch64; -1 if not an ELF file. */
    public static int elfMachine(File file) {
        if (file == null || !file.isFile()) return -1;
        try (java.io.InputStream in = new java.io.FileInputStream(file)) {
            byte[] header = new byte[20];
            if (in.read(header) < 20) return -1;
            if (header[0] != 0x7f || header[1] != 'E' || header[2] != 'L' || header[3] != 'F') return -1;
            return (header[18] & 0xff) | ((header[19] & 0xff) << 8);
        }
        catch (java.io.IOException e) {
            return -1;
        }
    }

    /** The dynamic loader an ELF executable asks for (its PT_INTERP, e.g. /system/bin/linker64 for a program built for Android's C library); null when it has none or is no ELF file. */
    public static String elfInterpreter(File file) {
        if (file == null || !file.isFile()) return null;
        try (java.io.RandomAccessFile in = new java.io.RandomAccessFile(file, "r")) {
            byte[] h = new byte[64];
            if (in.read(h) < 64 || h[0] != 0x7f || h[1] != 'E' || h[2] != 'L' || h[3] != 'F' || h[4] != 2) return null;   // 64-bit ELF only
            java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(h).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            long phoff = b.getLong(0x20); int phentsize = b.getShort(0x36) & 0xffff, phnum = b.getShort(0x38) & 0xffff;
            for (int i = 0; i < phnum && i < 64; i++) {
                byte[] ph = new byte[56];
                in.seek(phoff + (long) i * phentsize);
                if (in.read(ph) < 56) return null;
                java.nio.ByteBuffer p = java.nio.ByteBuffer.wrap(ph).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                if (p.getInt(0) != 3) continue;   // PT_INTERP
                long off = p.getLong(8), size = p.getLong(32);
                if (size <= 1 || size > 256) return null;
                byte[] name = new byte[(int) size - 1];
                in.seek(off);
                in.readFully(name);
                return new String(name, java.nio.charset.StandardCharsets.UTF_8);
            }
        }
        catch (java.io.IOException e) {
            return null;
        }
        return null;
    }

    /** Where a program, given as the guest sees its path, lives on the host (null if it cannot be told). */
    public static File hostFile(Context context, Container container, String guestPath) {
        if (guestPath == null || guestPath.isEmpty()) return null;
        if (guestPath.startsWith("/root/")) return new File(container.getLinuxHomeDir(), guestPath.substring(6));
        if (guestPath.startsWith("/storage/") || guestPath.startsWith("/sdcard/") || guestPath.startsWith("/data/"))
            return new File(guestPath);
        LinuxRuntime.Installed runtime = LinuxRuntime.resolve(context, container);
        return runtime == null ? null : new File(LinuxRuntime.rootDir(context, runtime.id), guestPath.substring(1));
    }

    /** A command that only prints why the program cannot start, so the failure dialog explains it. */
    static String[] refusal(String message) {
        return new String[]{"/bin/sh", "-c", REFUSAL_SCRIPT, "bannerlator-run", message};
    }

    private static final String REFUSAL_SCRIPT = "echo \"$1\" >&2; exit 127";

    /** What a {@link #refusal} says, or null for any other command. */
    static String refusalMessage(String[] command) {
        return command.length == 5 && command[2].equals(REFUSAL_SCRIPT) ? command[4] : null;
    }

    /**
     * A program started from a shortcut. Scripts run through bash and ARM64 programs run natively; an x86-64 program
     * is started through the container's emulator, or refused with a message when there is none to use.
     */
    public static String[] programCommand(Context context, Container container, String path) {
        return programCommand(context, container, path, null);
    }

    /**
     * A shortcut's program, with its launch options (see {@link LinuxLaunchOptions}) laid over what the game's registry profile
     * says (see {@link GameProfiles}). The Steam client always opens in Big Picture mode. A Steam game whose profile says
     * "without Steam" runs its own executable straight away; otherwise it is started through the client.
     */
    public static String[] programCommand(Context context, Container container, com.winlator.cmod.container.Shortcut shortcut) {
        return programCommand(context, container, shortcut, false);
    }

    /** @param steamDownload the session is a version download: the Steam client starts as the desktop client, not Big Picture */
    public static String[] programCommand(Context context, Container container, com.winlator.cmod.container.Shortcut shortcut, boolean steamDownload) {
        String path = shortcut.path;
        if (isSteam(path)) {
            LinuxLaunchOptions options = LinuxLaunchOptions.parse(shortcut.getExtra(LinuxLaunchOptions.EXTRA),
                    shortcut.getExtra(LinuxLaunchOptions.EXTRA_ENV_VARS));
            List<String> command = new ArrayList<>();
            command.add("/usr/bin/env");
            for (Map.Entry<String, String> e : options.env.entrySet()) command.add(e.getKey() + "=" + e.getValue());
            command.addAll(options.wrapper);
            // A version download needs the Steam servers, and an offline client never signs in (the download would wait for it for good): it is
            // online for this session only.
            // The Steam client started on its own never inherits a game's offline choice: apply() puts the user's own setting back first.
            LinuxSteamOffline.apply(container, steamDownload ? "0" : null);
            // A version download types into the client's console, which needs the desktop client, not Big Picture.
            command.addAll(java.util.Arrays.asList(steamCommand("", false, !steamDownload)));
            command.addAll(options.args);
            return command.toArray(new String[0]);
        }
        GameProfiles.Effective profile = GameProfiles.resolve(context, container, shortcut);
        LinuxLaunchOptions own = LinuxLaunchOptions.parse(shortcut.getExtra(LinuxLaunchOptions.EXTRA),
                shortcut.getExtra(LinuxLaunchOptions.EXTRA_ENV_VARS));
        LinuxLaunchOptions options = profile == null ? own : LinuxLaunchOptions.merged(profile.env, profile.programArgs(), own);
        if (isSteamGame(path)) {
            String appId = steamAppId(path);
            if (!appId.matches("\\d+")) return refusal("Not a Steam game: " + path);
            if (profile != null && profile.runsWithoutSteam()) {
                File program = hostFile(context, container, profile.executableGuest);
                if (program == null || !program.isFile()) {
                    return refusal("The game's program " + profile.executableGuest + " is not there. Turn off \"Launch without Steam\" "
                            + "in the shortcut's settings to start the game through Steam.");
                }
                LinuxUserData.apply(container, profile, options);
                return directCommand(context, container, profile.executableGuest, options);
            }
            if (com.skynetemu.app.steamhost.SteamLinuxLaunch.enabled(shortcut)) {
                // The app's own Steam sign-in: the game starts through the compatibility launcher beside the app's Steam host, with no Steam client.
                String program = profile != null && profile.executableGuest != null ? profile.executableGuest : steamGameProgram(context, container, shortcut);
                // Debug builds only: a program of the guest to run in place of the game (a test program that asks for Steam and plays no game).
                String override = shortcut.getExtra("steamAppClientProgram");
                if (!override.isEmpty() && com.winlator.cmod.core.AppUtils.isDebugBuild(context)) program = override;
                File host = program == null ? null : hostFile(context, container, program);
                if (host == null || !host.isFile()) {
                    return refusal(program == null ? "It is not clear which file starts this game. Turn off the app's Steam sign-in for it."
                            : "The game's program " + program + " is not there.");
                }
                String why = com.skynetemu.app.steamhost.SteamLinuxLaunch.prepare(context, container, shortcut);
                if (why != null) return refusal(why);
                LinuxSteamFiles.writeLaunchOptions(container, appId, options);
                return com.skynetemu.app.launch.linux.SteamClientPlanner.commandWithHost(appId, program, com.skynetemu.app.steamhost.SteamLinuxLaunch.offline(shortcut));
            }
            if (noSteamRequested(shortcut, profile)) {
                // Without the Steam client, for a game that has no "no Steam" argument of its own: the compatibility launcher starts the game's
                // program as the client would have, with its emulator, libraries and launch options.
                String program = profile != null && profile.executableGuest != null ? profile.executableGuest : steamGameProgram(context, container, shortcut);
                File host = program == null ? null : hostFile(context, container, program);
                if (host == null || !host.isFile()) {
                    return refusal(program == null
                            ? "It is not clear which file starts this game without the Steam client. Turn off \"Launch without Steam\" in the shortcut's "
                                    + "settings to start it through Steam."
                            : "The game's program " + program + " is not there. Turn off \"Launch without Steam\" in the shortcut's settings to start "
                                    + "the game through Steam.");
                }
                LinuxSteamFiles.writeLaunchOptions(container, appId, options);
                return com.skynetemu.app.launch.linux.SteamClientPlanner.commandWithoutClient(appId, program);
            }
            if (profile != null && !profile.profile.linuxExecutables.isEmpty()) {
                // A native Linux game with a profile must start through this app's tool (Valve's own ones fail in this
                // container); a fresh Steam has no tool chosen for it.
                try {
                    selectNativeTool(container, appId, profile.profile.linuxExecutables);
                } catch (java.io.IOException | IllegalArgumentException e) {
                    LinuxFail.w(TAG, "Cannot configure the native Steam compatibility tool of " + appId, e);
                    return refusal("Cannot configure the native Steam compatibility tool: " + e.getMessage());
                }
            }
            // A Steam game starts the client without its window unless the shortcut asks for the whole client.
            LinuxSteamFiles.writeLaunchOptions(container, appId, options);
            LinuxSteamOffline.apply(container, shortcut.getExtra(EXTRA_STEAM_OFFLINE));
            return steamCommand(appId, !"0".equals(shortcut.getExtra(EXTRA_STEAM_MINIMAL)), false);
        }
        LinuxUserData.apply(container, profile, options);
        return directCommand(context, container, path, options);
    }

    /**
     * Whether a Steam game's shortcut starts the game without the Steam client through the compatibility launcher: it asks for it ("Launch without
     * Steam" on, or on in its profile) and has no "no Steam" argument of its own (a game that has one starts its own program, see
     * {@link GameProfiles.Effective#runsWithoutSteam}).
     */
    public static boolean noSteamRequested(com.winlator.cmod.container.Shortcut shortcut, GameProfiles.Effective profile) {
        if (profile != null) return profile.noSteam && !profile.hasNoSteam;
        return "1".equals(shortcut.getExtra(GameProfiles.EXTRA_NO_STEAM));
    }

    /** The program of an installed Steam game that has no profile, as the guest names it: the one Steam starts, else as {@link SteamGameProgram} finds it; null when it is not clear. */
    static String steamGameProgram(Context context, Container container, com.winlator.cmod.container.Shortcut shortcut) {
        LinuxSteamGames.Game game = LinuxSteamGames.game(container, shortcut);
        if (game == null || game.installDir.isEmpty()) return null;
        String relative = com.skynetemu.app.steamlibrary.SteamGameLibrary.linuxProgram(context, Long.parseLong(game.appId), game.copyId);
        if (relative == null) relative = SteamGameProgram.find(new File(game.library, "steamapps/common/" + game.installDir), game.installDir);
        return relative == null ? null : game.commonGuest() + game.installDir + "/" + relative;
    }

    public static String[] programCommand(Context context, Container container, String path, String launchOptions) {
        if (isSteam(path)) return steamCommand("", false, true);
        if (isSteamGame(path)) {
            String appId = steamAppId(path);
            if (!appId.matches("\\d+")) return refusal("Not a Steam game: " + path);
            return steamCommand(appId, true, false);
        }
        return directCommand(context, container, path, LinuxLaunchOptions.parse(launchOptions));
    }

    /** A program of the guest, run with these launch options through the container's emulator when it is an x86-64 one. */
    private static String[] directCommand(Context context, Container container, String path, LinuxLaunchOptions options) {
        if (path == null || path.trim().isEmpty()) {
            return refusal("This shortcut has no program to start. Edit it and choose the game's program, or delete it.");
        }
        path = com.skynetemu.app.games.GameAdapters.selectProgram(context, container, path, options);
        String emulatorPath = "";
        boolean runsOnFex = false;
        int machine = elfMachine(hostFile(context, container, path));
        if (machine == 62) {
            String choice = LinuxEmulator.choice(container);
            LinuxEmulator.Installed emulator = LinuxEmulator.resolve(context, container);
            if (choice.equals(LinuxEmulator.NONE)) {
                return refusal("This is an x86-64 program. Choose an x86 emulator (Box64, FEX or Cross86) in the container's settings.");
            }
            if (emulator == null) {
                return refusal("The selected x86 emulator is not installed. Install it in Components, Linux Emulator.");
            }
            if ((emulator.emulator.equals(LinuxEmulator.FEX) || emulator.emulator.equals(LinuxEmulator.CROSS86))
                    && LinuxRootfs.resolve(context, container) == null) {
                return refusal(LinuxFex.NEEDS_ROOTFS);
            }
            emulatorPath = LinuxEmulator.binary(emulator).getPath();
            runsOnFex = emulator.emulator.equals(LinuxEmulator.FEX);
        }
        else if (machine == 3) {
            // Box64 cannot run a 32-bit program; FEX can, with a root filesystem that has the 32-bit libraries.
            LinuxEmulator.Installed fex = LinuxEmulator.resolve(context, container);
            if (fex == null || !fex.emulator.equals(LinuxEmulator.FEX)) {
                java.util.List<LinuxEmulator.Installed> builds = LinuxEmulator.list(context, LinuxEmulator.FEX);
                fex = builds.isEmpty() ? null : builds.get(0);
            }
            if (fex == null) {
                return refusal("This is a 32-bit x86 program. Install FEX and an x86-64 root filesystem (Components, Linux Emulator) to run it.");
            }
            if (LinuxRootfs.resolve(context, container) == null && LinuxRootfs.list(context).isEmpty()) return refusal(LinuxFex.NEEDS_ROOTFS);
            emulatorPath = LinuxEmulator.binary(fex).getPath();
            runsOnFex = true;
        }
        File program = hostFile(context, container, path);
        if (runsOnFex && program != null
                && LinuxProgramPaths.isWithin(Environment.getExternalStorageDirectory(), program)
                && !(machine == 62 && LinuxBionicSession.enabled(container)
                && com.skynetemu.app.games.GameAdapters.runsOnFexFromSharedStorage(program))) {
            // FEX maps a program and its libraries as executable, which shared storage (mounted noexec) refuses.
            return refusal((machine == 3 ? "This 32-bit program is run by FEX (Box64 cannot run it), and " : "") + "FEX cannot run a program from shared storage. Copy the program into the container (add it with \"Program only\" "
                    + "or \"Whole game\"), or choose Box64 for this shortcut.");
        }
        // $1 the program, $2 the emulator (empty for a native program), $3 and $4 how many variables and wrapper words
        // follow, then those, then the program's arguments. The variables go through env so they reach the emulator and,
        // through it, the program; the wrapper (taskset, ...) starts the emulator.
        List<String> command = new ArrayList<>(java.util.Arrays.asList(
                "/bin/bash", "-c",
                "chmod +x \"$1\" 2>/dev/null; cd \"$(dirname \"$1\")\" || exit 1; "
                        + "prog=\"$1\"; emu=\"$2\"; nenv=\"$3\"; nwrap=\"$4\"; shift 4; "
                        + "envs=(\"${@:1:$nenv}\"); shift \"$nenv\"; wrap=(\"${@:1:$nwrap}\"); shift \"$nwrap\"; "
                        // A 32-bit program on FEX with the OpenGL thunk: its thunk selection and Mesa's version and vendor (as the launcher
                        // does for a game Steam starts).
                        + "if [ -n \"$emu\" ] && [ -n \"$SKY_FEX_THUNKCONFIG32\" ] && [ -f \"$SKY_FEX_GL32_SCRIPT\" ] && "
                        + "[ \"$(od -An -tx1 -j4 -N1 \"$prog\" 2>/dev/null | tr -d ' \\n')\" = 01 ]; then "
                        + "export FEX_THUNKCONFIG=\"$SKY_FEX_THUNKCONFIG32\"; . \"$SKY_FEX_GL32_SCRIPT\"; sky_gl32_mesa_env; fi; "
                        + "if [ -n \"$SKY_VENUS_PROBE_RUNNER\" ] && [ -n \"$emu\" ] && [ \"$emu\" = \"$SKY_X86_EMULATOR\" ]; then "
                        + "case \"$prog\" in */BinLinux/BeamNG.drive.x64) "
                        + "env \"${envs[@]}\" /bin/bash \"$SKY_VENUS_PROBE_RUNNER\" \"$emu\";; esac; fi; "
                        + "case \"$prog\" in *.sh) exec env \"${envs[@]}\" \"${wrap[@]}\" bash \"$prog\" \"$@\";; "
                        + "*) if [ -n \"$emu\" ]; then exec env \"${envs[@]}\" \"${wrap[@]}\" \"$emu\" \"$prog\" \"$@\"; "
                        + "else exec env \"${envs[@]}\" \"${wrap[@]}\" \"$prog\" \"$@\"; fi;; esac",
                "bannerlator-run", path, emulatorPath,
                String.valueOf(options.env.size()), String.valueOf(options.wrapper.size())));
        for (Map.Entry<String, String> entry : options.env.entrySet()) command.add(entry.getKey() + "=" + entry.getValue());
        command.addAll(options.wrapper);
        command.addAll(com.skynetemu.app.games.GameAdapters.emulatedArguments(container, program, runsOnFex, options));
        return command.toArray(new String[0]);
    }

    /** The program of a container's Steam shortcut: not a file, the runtime's Steam client. */
    public static final String STEAM_PROGRAM = com.skynetemu.app.platform.SteamLinuxPlatform.CLIENT_PROGRAM;

    public static boolean isSteam(String path) {
        return com.skynetemu.app.platform.AppPlatforms.steam().isClient(path);
    }

    /** The program of a shortcut for a game installed in the container's Steam: started through the client. */
    public static final String STEAM_GAME_PREFIX = com.skynetemu.app.platform.SteamLinuxPlatform.GAME_PREFIX;
    /** The word after the script of a Steam session's command: what tells {@link #build} that the session runs the Steam client. */
    static final String STEAM_MARKER = com.skynetemu.app.launch.linux.SteamClientPlanner.MARKER;

    public static boolean isSteamGame(String path) {
        return com.skynetemu.app.platform.AppPlatforms.steam().isGame(path);
    }

    public static String steamAppId(String path) {
        return com.skynetemu.app.platform.AppPlatforms.steam().appId(path);
    }

    /** Selects this app's compatibility tool for an installed Steam game that ships a native x86 Linux program (listed by its profile). */
    private static void selectNativeTool(Container container, String appId, List<String> executables) throws java.io.IOException {
        LinuxSteamGames.Game game = LinuxSteamGames.installed(container).get(appId);
        if (game == null) return;
        File installed = new File(game.library, "steamapps/common/" + game.installDir);
        boolean native86 = false;
        for (String relative : executables) {
            int machine = elfMachine(new File(installed, relative));
            if (machine == 62 || machine == 3) {
                native86 = true;
                break;
            }
        }
        if (!native86) return;
        File config = new File(LinuxSteamGames.steamRoot(container), "config/config.vdf");
        String text = new String(java.nio.file.Files.readAllBytes(config.toPath()), java.nio.charset.StandardCharsets.UTF_8);
        String updated = SteamCompatConfig.selectNativeTool(text, game.appId);
        if (text.equals(updated)) return;
        File pidFile = new File(LinuxSteamGames.steamRoot(container), "steam.pid");
        if (pidFile.isFile()) {
            String pid = new String(java.nio.file.Files.readAllBytes(pidFile.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8).trim();
            if (pid.matches("[0-9]+") && new File("/proc/" + pid).exists())
                throw new java.io.IOException("Close Steam before selecting the native game tool");
        }
        File backup = new File(config.getPath() + ".skynet-native.bak");
        if (!backup.exists()) java.nio.file.Files.copy(config.toPath(), backup.toPath());
        File temporary = new File(config.getPath() + ".skynet-native.tmp");
        try {
            java.nio.file.Files.write(temporary.toPath(), updated.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            java.nio.file.Files.move(temporary.toPath(), config.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } finally {
            java.nio.file.Files.deleteIfExists(temporary.toPath());
        }
    }

    /**
     * Runs the runtime's native arm64 Steam client on the container's own display (no gamescope). The first run
     * downloads the client through the app-staged installer; its output goes to Winlator/logs/linux-steam.log
     * unless SKY_STEAM_LOG_DIR selects another destination. Files a killed session left behind are cleared first.
     */
    private static String[] steamCommand(String appId, boolean minimal, boolean bigPicture) {
        return com.skynetemu.app.launch.linux.SteamClientPlanner.command(appId, minimal, bigPicture);
    }

    /**
     * The launch of a program of the glibc runtime. The session itself (the proot command and its binds, the guest and host environments and
     * the files it prepares) is planned by {@code ProotSessionPlanner} and carried out by {@link LinuxProotSession}; the stages after it (the
     * Android-libc builders, the session without proot) take the guest environment of that plan.
     */
    public static Launch build(Context context, ImageFs imageFs, Container container,
                               LinuxRuntime.Installed runtime, String[] guestCommand) {
        // Nothing of the guest is needed to say why a program cannot start, and a session without PRoot would not get as far as saying it.
        String refused = refusalMessage(guestCommand);
        if (refused != null) return explain(container.getLinuxHomeDir(), refused);
        boolean steam = java.util.Arrays.asList(guestCommand).contains(STEAM_MARKER);
        if (steam) LinuxSteamGames.removeEmptySharedLibrary(container);
        File rt = LinuxRuntime.rootDir(context, runtime.id);
        String programGuestPath = programGuestPath(guestCommand);
        // The session choice is made by LinuxRuntimeSelector from the facts read here (once, before anything is built).
        LinuxRuntimeSelector.Input facts = selectorInput(context, container, guestCommand, programGuestPath);
        // A program of a shortcut never runs under PRoot (only the Steam client does); the container desktop has no program and keeps its session.
        boolean program = programGuestPath != null && !steam;
        if (program) facts = withoutProot(facts);
        LinuxRuntimeSelector.RuntimeChoice choice = LinuxRuntimeSelector.select(facts);
        File home = container.getLinuxHomeDir();
        if (program && (choice.predictedToThrow || choice.variant == LinuxRuntimeSelector.Variant.L1 || choice.variant == LinuxRuntimeSelector.Variant.L2))
            return noRoute(home, facts);
        // A Steam session writes the launch files of the container's other games first (they need the guest environment of their containers).
        if (steam) prepareSteamGames(context, rt, imageFs.getRootDir(), container);
        LinuxProotSession.Session session = LinuxProotSession.prepare(context, imageFs, container, runtime, guestCommand, programGuestPath, choice.fastpath);
        List<String> guestEnv = session.getGuestEnv();
        LinuxSteamFiles.writeEmulatorEnvironment(home, guestCommand, guestEnv,
                "1".equals(container.getExtra(LinuxEmulatorSetup.EXTRA_ISOLATE_GAME_GPU)));

        // Keep Venus on the glibc PRoot route for both FEX and Box64 (LinuxRuntimeSelector lists no other attempt then).
        for (LinuxRuntimeSelector.Stage stage : choice.attempts) {
            Launch launch = null;
            switch (stage) {
                case LIFTED_BIONIC:   // an AArch64 program built for Android's C library runs there, never under proot (build() returns null for any other program)
                    launch = LinuxLiftedBionicDirect.build(context, imageFs, container, guestCommand, guestEnv, home);
                    break;
                case FEX_BIONIC_DIRECT:
                    try {
                        return LinuxFexBionicDirect.build(context, imageFs, container, guestCommand, guestEnv, home);
                    } catch (java.io.IOException | org.json.JSONException e) {
                        throw new IllegalStateException("Cannot prepare Android FEX direct launch", e);
                    }
                case CROSS86_BIONIC_DIRECT:
                    try {
                        return LinuxCross86BionicDirect.build(context, imageFs, container, guestCommand, guestEnv, home);
                    } catch (java.io.IOException e) {
                        throw new IllegalStateException("Cannot prepare Cross86 direct launch", e);
                    }
                case BOX64_BIONIC:
                    launch = LinuxBox64BionicDirect.build(context, imageFs, container, guestCommand, guestEnv, home);
                    break;
                case NO_PROOT: {
                    List<String> directEnv = guestEnv;
                    if (steam) {
                        // The Steam client compares the executable of the process that connects to its web socket (/proc/<pid>/exe) with the web helper's
                        // own path, and finds its own folders from /proc/self/exe: both are named as the guest names them, as under proot.
                        directEnv = new ArrayList<>(guestEnv);
                        directEnv.add("SKY_EXE_GUEST=1");
                    }
                    launch = LinuxNoProotDirect.build(context, rt, home, session.getPlan().getArguments(), directEnv, guestCommand, steam);
                    break;
                }
            }
            if (launch != null) return launch;
        }
        if (program) return noRoute(home, facts);
        return session.getLaunch();
    }

    /**
     * The facts of a program session without PRoot: no PRoot file on shared storage and no Venus skip (both only ever kept a session under
     * PRoot), bionic for an x86-64 or Android-linker program (glibc's loader is for any other), the default pair, and a native AArch64 program
     * does not count as FEX's because the container's emulator is FEX.
     */
    static LinuxRuntimeSelector.Input withoutProot(LinuxRuntimeSelector.Input facts) {
        LinuxRuntimeSelector.Input.Builder in = LinuxRuntimeSelector.Input.builder()
                .venus(false).steamClient(false)
                .bionicExtra(facts.elfMachine == 62 || facts.elfMachine == 3 || LinuxRuntimeSelector.bionicProgram(facts) ? "1" : "0").noProotExtra("1").prootMode("runtime").prootFilePresent(false)
                .emulatorExtra(facts.programKnown && facts.elfMachine == 183 ? LinuxRuntimeSelector.CHOICE_NONE : facts.emulatorExtra);
        if (facts.programKnown) in.program(facts.elfMachine, facts.elfInterpreter);
        return in.build();
    }

    /** A program that no route without PRoot can run: a command that says why and exits, so the usual program-stopped dialog explains it. */
    private static Launch noRoute(File home, LinuxRuntimeSelector.Input facts) {
        String why = facts.elfMachine == 3
                ? "This is a 32-bit x86 program, which cannot start from a shortcut. Use a 64-bit build of the program."
                : "This program cannot be started here. Check that it is an x86-64 or ARM64 Linux program and that the x86 emulator and root filesystem are installed.";
        android.util.Log.w(TAG, "No route without PRoot: " + why);
        return explain(home, why);
    }

    private static Launch explain(File home, String why) {
        return new Launch(new String[]{"/system/bin/sh", "-c", REFUSAL_SCRIPT, "bannerlator-run", why},
                new String[0], home, "no_route");
    }


    /**
     * The facts LinuxSession.build's session choice reads, for {@link LinuxRuntimeSelector}. This is the only place the choice touches the
     * container, the device and the program file.
     */
    static LinuxRuntimeSelector.Input selectorInput(Context context, Container container, String[] guestCommand, String programGuestPath) {
        LinuxRuntimeSelector.Input.Builder in = LinuxRuntimeSelector.Input.builder()
                .venus(LinuxVenus.selected(context))
                .steamClient(java.util.Arrays.asList(guestCommand).contains(STEAM_MARKER))
                .steamNoProot(steamNoProot(container) || appSteamHost(guestCommand))
                .bionicExtra(container.getExtra(LinuxBionicSession.EXTRA))
                .noProotExtra(container.getExtra(EXTRA_NO_PROOT))
                .emulatorExtra(container.getExtra(LinuxEmulator.EXTRA_EMULATOR))
                .prootMode(LinuxProot.mode(container))
                .prootFilePresent(new File(Environment.getExternalStorageDirectory(), "Winlator/linux-proot").exists());
        if (programGuestPath != null) {
            File program = hostFile(context, container, programGuestPath);
            int machine = elfMachine(program);
            in.program(machine, machine == 183 ? elfInterpreter(program) : null);
        }
        return in.build();
    }

    /**
     * The opt-in to run the Steam client without proot, left out when the session starts a 32-bit FEX game: that game runs in the client's own
     * (glibc) session, and glibc FEX needs proot. Left out as well when the direct FEX bridge is on: the bridge hooks the proot command of the
     * client ({@link LinuxDirectFexBridge#attach}), nothing hooks a client without proot yet, so a 64-bit FEX game (Counter-Strike 2) keeps
     * the client under proot and runs itself on the Android FEX without it. Box64 containers keep the opt-in.
     */
    /**
     * The sessions that start a game without the Steam client: beside the app's own Steam host (SteamClientPlanner.commandWithHost; a glibc program that aborts under proot) or
     * with no Steam at all (commandWithoutClient). Neither runs under proot.
     */
    static boolean appSteamHost(String[] guestCommand) {
        java.util.List<String> words = java.util.Arrays.asList(guestCommand);
        return words.contains(STEAM_MARKER) && (words.contains(com.skynetemu.app.launch.linux.SteamClientPlanner.HOST)
                || words.contains(com.skynetemu.app.launch.linux.SteamClientPlanner.NO_CLIENT));
    }

    static boolean steamNoProot(Container container) {
        if (!"1".equals(container.getExtra(EXTRA_STEAM_NO_PROOT))) return false;
        boolean fex = LinuxEmulator.FEX.equals(container.getExtra(LinuxEmulator.EXTRA_EMULATOR));
        return !fex && !"1".equals(container.getExtra(LinuxDirectFexBridge.EXTRA));
    }

    static File sessionDirectory(Context context, String name) {
        // Android and component-screen cleanup may evict cache files during gameplay.
        File directory = new File(context.getFilesDir(), "linux-session/" + name);
        if (!directory.isDirectory() && !directory.mkdirs())
            throw new IllegalStateException("Cannot create Linux session directory: " + directory);
        return directory;
    }

    /** Opt-in container extra (experimental): "1" starts the Steam client without proot, through the glibc loader and libskypath. */
    public static final String EXTRA_STEAM_NO_PROOT = "linuxSteamNoProot";

    /** Legacy container extra: only "1" disables proot; absent values use proot. */
    public static final String EXTRA_NO_PROOT = "linuxNoProot";

    /** Proot is enabled by default. Existing explicit direct-execution choices remain valid. */
    public static boolean prootEnabled(String noProotValue) {
        return !"1".equals(noProotValue);
    }

    /**
     * Android's seccomp filter for apps kills a process that calls a system call it does not allow with SIGSYS; proot absorbs that signal. Without proot,
     * libskypath answers such calls itself (a SIGSYS handler), but the loader and libc make two of them before any library is loaded (set_robust_list and
     * rseq, for the main thread): a copy of both has those calls replaced by "return 0" and "return ENOSYS" (robust futex lists only matter when a thread dies
     * holding a lock; glibc runs without rseq when the kernel has none). The copies are made once per runtime.
     *
     * @return the folder holding the patched libc.so.6, or null when it cannot be made
     */
    static String sigsysFreeLibc(Context context, File rt) {
        try {
            File dir = new File(context.getFilesDir(), "linux-shim/libc-v2-" + rt.getName());
            if (!dir.isDirectory() && !dir.mkdirs()) return null;
            // The loader makes the call too, for the main thread, before libc is even loaded.
            for (String name : new String[]{"libc.so.6", "ld-linux-aarch64.so.1"}) {
                File src = new File(rt, "usr/lib/" + name).getCanonicalFile();
                File out = new File(dir, name);
                if (out.isFile() && out.length() == src.length() && out.lastModified() >= src.lastModified()) continue;
                byte[] d = java.nio.file.Files.readAllBytes(src.toPath());
                java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(d).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                int patched = 0;
                for (int off = 0; off + 4 * 12 <= d.length; off += 4) {
                    int result;
                    if (b.getInt(off) == 0xD2800C68) result = 0xD2800000; // mov x8, #99 (set_robust_list): mov x0, #0
                    else if (b.getInt(off) == 0xD28024A8) result = 0x928004A0; // mov x8, #293 (rseq): mov x0, #-ENOSYS, which glibc takes as "no rseq here"
                    else continue;
                    for (int k = 1; k <= 10; k++) {
                        if (b.getInt(off + 4 * k) == 0xD4000001) { // svc #0
                            b.putInt(off + 4 * k, result);
                            patched++;
                            break;
                        }
                    }
                }
                if (patched == 0) return null;
                File tmp = new File(dir, name + ".tmp");
                java.nio.file.Files.write(tmp.toPath(), d);
                tmp.setExecutable(true, false);
                if (!tmp.renameTo(out)) return null;
            }
            return dir.getPath();
        }
        catch (java.io.IOException e) {
            LinuxFail.w(TAG, "Cannot make a libc without set_robust_list: " + e);
            return null;
        }
    }

    static void prepareSteamGames(Context context, File rt, File imageFsRoot, Container container) {
        LinuxSteamGames.sync(context, container);
        File[] shortcuts = container.getDesktopDir().listFiles((dir, name) -> name.endsWith(".desktop"));
        if (shortcuts == null) return;
        for (File file : shortcuts) {
            com.winlator.cmod.container.Shortcut shortcut = new com.winlator.cmod.container.Shortcut(container, file);
            // These files are for the Steam client, which knows the main copy only; a further copy writes its own when it starts.
            if (!isSteamGame(shortcut.path) || !com.skynetemu.app.steamlibrary.SteamCopies.of(shortcut).isEmpty()) continue;
            String appId = steamAppId(shortcut.path);
            if (!appId.matches("\\d+")) continue;
            GameProfiles.Effective profile = GameProfiles.resolve(context, container, shortcut);
            LinuxLaunchOptions own = LinuxLaunchOptions.parse(shortcut.getExtra(LinuxLaunchOptions.EXTRA),
                    shortcut.getExtra(LinuxLaunchOptions.EXTRA_ENV_VARS));
            LinuxLaunchOptions options = profile == null ? own : LinuxLaunchOptions.merged(profile.env, profile.programArgs(), own);
            LinuxSteamFiles.writeLaunchOptions(container, appId, options);
            Container gameContainer = LinuxEmulatorSetup.of(container, shortcut);
            if (!gameContainer.getLinuxRuntime().equals(container.getLinuxRuntime())) {
                LinuxSteamFiles.writeEmulatorEnvironment(container.getLinuxHomeDir(), new String[]{STEAM_MARKER, appId},
                        java.util.Collections.singletonList("SKY_GAME_SETUP_ERROR=This game needs a different Linux runtime; start it from its SkyNetEmu shortcut."), false);
                continue;
            }
            LinuxRootfs.Installed sessionRootfs = LinuxRootfs.resolve(context, container);
            LinuxRootfs.Installed gameRootfs = LinuxRootfs.resolve(context, gameContainer);
            if (gameRootfs != null && (sessionRootfs == null || !gameRootfs.dir.equals(sessionRootfs.dir))) {
                LinuxSteamFiles.writeEmulatorEnvironment(container.getLinuxHomeDir(), new String[]{STEAM_MARKER, appId},
                        java.util.Collections.singletonList("SKY_GAME_SETUP_ERROR=This game needs a different FEX root filesystem; start it from its SkyNetEmu shortcut."), false);
                continue;
            }
            List<String> env = LinuxGuestEnvironment.build(context, rt, imageFsRoot, gameContainer, null, null, false);
            LinuxSteamFiles.writeEmulatorEnvironment(container.getLinuxHomeDir(), new String[]{STEAM_MARKER, appId}, env,
                    "1".equals(gameContainer.getExtra(LinuxEmulatorSetup.EXTRA_ISOLATE_GAME_GPU)));
        }
    }
    /** The program a session starts, as the guest sees its path (the argument after "bannerlator-run"); null if none. */
    static String programGuestPath(String[] guestCommand) {
        for (int i = 0; i + 1 < guestCommand.length; i++) {
            if ("bannerlator-run".equals(guestCommand[i])) return guestCommand[i + 1];
        }
        return null;
    }

    /**
     * Debug builds only: a Box64 binary at Winlator/box64-override on shared storage replaces the installed build's, so
     * a patched Box64 can be tried from a computer without publishing it. Shared storage cannot run programs, hence the
     * copy; it is made once per file (by size and time).
     */
    static void installDebugBox64(Context context, LinuxEmulator.Installed emulator) {
        if (!com.winlator.cmod.core.AppUtils.isDebugBuild(context)) return;
        File extras = new File(android.os.Environment.getExternalStorageDirectory(), "Winlator/box64-override-files");
        File[] extraFiles = extras.listFiles();
        if (extraFiles != null) {
            for (File extra : extraFiles) {
                File copy = new File(LinuxEmulator.binary(emulator).getParentFile(), extra.getName());
                if (extra.isFile() && (!copy.isFile() || copy.length() != extra.length())) FileUtils.copy(extra, copy);
            }
        }
        File source = new File(android.os.Environment.getExternalStorageDirectory(), "Winlator/box64-override");
        File target = LinuxEmulator.binary(emulator);
        if (!source.isFile()) return;
        File stamp = new File(target.getParentFile(), ".override-stamp");
        String id = source.length() + ":" + source.lastModified();
        if (stamp.isFile() && id.equals(FileUtils.readString(stamp))) return;
        if (FileUtils.copy(source, target)) {
            FileUtils.chmod(target, 0755);
            FileUtils.writeString(stamp, id);
            Log.i(TAG, "Box64 replaced by " + source + " (" + id + ")");
        }
    }

    private static File stageAsset(Context context, String name) {
        return stageAsset(context, "linux-shim", name);
    }

    /** Copies one of the app's own Linux binaries out of the APK into files/{@code dirName}. */
    static File stageAsset(Context context, String dirName, String name) {
        return stageAsset(context, dirName, name, "linux/" + name);
    }

    static File stageAsset(Context context, String dirName, String name, String assetPath) {
        File dir = new File(context.getFilesDir(), dirName);
        File shim = new File(dir, name);
        try (java.io.InputStream in = context.getAssets().open(assetPath)) {
            byte[] data = in.readAllBytes();
            // The same size is not the same file (a rebuilt binary can come out as long as the last one): the bytes are compared.
            if (!shim.isFile() || shim.length() != data.length || !java.util.Arrays.equals(java.nio.file.Files.readAllBytes(shim.toPath()), data)) {
                dir.mkdirs();
                File temp = new File(dir, name + ".tmp");
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(temp)) {
                    out.write(data);
                }
                FileUtils.chmod(temp, 0755);
                if (!temp.renameTo(shim)) return null;
            }
            return shim;
        }
        catch (java.io.IOException e) {
            LinuxFail.w(TAG, "Cannot stage " + name, e);
            return null;
        }
    }

    /** Where the app writes the controllers' evdev events; bound over /dev/input in the session. */
    public static File inputDir(Context context) {
        return new File(context.getFilesDir(), "imagefs/dev/input");
    }

}
