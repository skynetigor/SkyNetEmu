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

        Launch(String[] argv, String[] hostEnv, File workingDir, String executionMode) {
            this(argv, hostEnv, workingDir, executionMode, "");
        }

        Launch(String[] argv, String[] hostEnv, File workingDir, String executionMode, String box64Build) {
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
        if (guestPath.startsWith("/root/")) return new File(container.getLinuxHomeDir(), guestPath.substring(6));
        if (guestPath.startsWith("/storage/") || guestPath.startsWith("/sdcard/") || guestPath.startsWith("/data/"))
            return new File(guestPath);
        LinuxRuntime.Installed runtime = LinuxRuntime.resolve(context, container);
        return runtime == null ? null : new File(LinuxRuntime.rootDir(context, runtime.id), guestPath.substring(1));
    }

    /** A command that only prints why the program cannot start, so the failure dialog explains it. */
    private static String[] refusal(String message) {
        return new String[]{"/bin/sh", "-c", "echo \"$1\" >&2; exit 127", "bannerlator-run", message};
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
            writeSteamLaunchOptions(container, appId, options);
            return steamCommand(appId, !"0".equals(shortcut.getExtra(EXTRA_STEAM_MINIMAL)), false);
        }
        // The in-game temporal upscaler (SGSR 2): the runtime's configuration and the game's own graphics settings.
        LinuxUpscale.apply(context, container, shortcut, profile, options);
        if (BeamNgShaderResolver.SGSR2.equals(shortcut.getExtra(BeamNgShaderResolver.EXTRA))) {
            File executable = hostFile(context, container, path);
            if (LinuxUserData.applySgsr2(context, container, profile, options, executable, shortcut.getRendererDriverId()))
                return directCommand(context, container, path, options);
        }
        LinuxUserData.apply(container, profile, options);
        return directCommand(context, container, path, options);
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
        path = BeamNgInternalUi.select(context, container, path, options);
        String emulatorPath = "";
        boolean runsOnFex = false;
        int machine = elfMachine(hostFile(context, container, path));
        if (machine == 62) {
            String choice = LinuxEmulator.choice(container);
            LinuxEmulator.Installed emulator = LinuxEmulator.resolve(context, container);
            if (choice.equals(LinuxEmulator.NONE)) {
                return refusal("This is an x86-64 program. Choose an x86 emulator (Box64 or FEX) in the container's settings.");
            }
            if (emulator == null) {
                return refusal("The selected x86 emulator is not installed. Install it in Components, Linux Emulator.");
            }
            if (emulator.emulator.equals(LinuxEmulator.FEX) && LinuxRootfs.resolve(context, container) == null) {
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
                && LinuxProgramPaths.isBeamNG(program))) {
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
        command.addAll(LinuxBeamNgLuaJit.arguments(container, program, runsOnFex, options));
        return command.toArray(new String[0]);
    }

    /** The program of a container's Steam shortcut: not a file, the runtime's Steam client. */
    public static final String STEAM_PROGRAM = "steam://client";

    public static boolean isSteam(String path) {
        return STEAM_PROGRAM.equals(path);
    }

    /** The program of a shortcut for a game installed in the container's Steam: started through the client. */
    public static final String STEAM_GAME_PREFIX = "steam://rungameid/";
    /** The word after the script of a Steam session's command: what tells {@link #build} that the session runs the Steam client. */
    static final String STEAM_MARKER = "bannerlator-steam";

    public static boolean isSteamGame(String path) {
        return path != null && path.startsWith(STEAM_GAME_PREFIX) && path.length() > STEAM_GAME_PREFIX.length();
    }

    public static String steamAppId(String path) {
        return path.substring(STEAM_GAME_PREFIX.length());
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
        return new String[]{"/bin/bash", "-c",
                "export XDG_DATA_HOME=\"${XDG_DATA_HOME:-$HOME/.local/share}\"; steam_root=\"$XDG_DATA_HOME/Steam\"; "
                        + "log_dir=\"${SKY_STEAM_LOG_DIR:-/storage/emulated/0/Winlator/logs}\"; "
                        + "mkdir -p \"$log_dir\" || exit 1; exec >\"$log_dir/linux-steam.log\" 2>&1; "
                        + "echo \"== steam start $(date) uid=$(id -u) home=$HOME\"; "
                        // The runtime ships gawk (what awk links to) without the execute bit, and the installer needs awk.
                        + "chmod 755 /usr/bin/gawk; "
                        + "sky_stage() { printf '== SKY_STEAM stage=%s epoch_s=%s\\n' \"$1\" \"$(date -u +%s)\"; }; "
                        + "sky_stage installer_start; "
                        + "if [ -z \"$SKY_STEAM_INSTALLER\" ] || [ ! -f \"$SKY_STEAM_INSTALLER\" ]; then "
                        + "echo 'SkyNetEmu Steam installer is missing' >&2; exit 1; fi; "
                        + "/bin/bash \"$SKY_STEAM_INSTALLER\" || exit 1; sky_stage installer_complete; "
                        // ~/.steam/sdk64 is where an x86-64 game looks for steamclient.so, and the installer points it at the arm64
                        // client (which Box64 cannot load): the client's x86-64 copy is in linux64. sdkarm64 keeps the arm64 one.
                        + "if [ -f \"$steam_root/linux64/steamclient.so\" ]; then mkdir -p \"$HOME/.steam\"; "
                        + "ln -sfn \"$steam_root/linux64\" \"$HOME/.steam/sdk64\"; fi; "
                        + "/bin/bash \"$SKY_STEAM_COMPAT_INSTALLER\" || exit 1; "
                        // The client's own logs are in the container's private home: keep a copy on shared storage.
                        + "( while sleep 10; do "
                        + "if ! /bin/bash \"$SKY_STEAM_LOG_EXPORT\" \"$steam_root/logs\" \"$log_dir/steam-logs\"; then "
                        + "echo 'SkyNetEmu: Steam diagnostic log export failed' >&2; fi; done ) & "
                        + "rm -f \"$steam_root/.crash\" \"$steam_root/steam.pid\" \"$steam_root/config/htmlcache/\"Singleton*; "
                        // The client starts its web helper through taskset: the stand-in (first in PATH) has the helper draw on the GPU.
                        + "if [ -n \"$SKY_STEAM_TASKSET\" ] && [ -f \"$SKY_STEAM_TASKSET\" ]; then mkdir -p \"$HOME/.skynet/bin\"; "
                        + "if ! cmp -s \"$SKY_STEAM_TASKSET\" \"$HOME/.skynet/bin/taskset\"; then "
                        + "cp -f \"$SKY_STEAM_TASKSET\" \"$HOME/.skynet/bin/taskset\" || exit 1; fi; "
                        + "chmod 755 \"$HOME/.skynet/bin/taskset\"; "
                        + "export PATH=\"$HOME/.skynet/bin:$PATH\"; fi; "
                        // The client works around a bug of old libXrandr by looking its functions up behind its own; with RandR 1.3 offered
                        // it asks for XRRGetOutputInfo, finds nothing (the library is not loaded yet) and crashes. Loading it first fixes that.
                        // The client's own OpenGL stays in software: Zink would break it (its web helper draws through Vulkan, see
                        // steam-taskset.sh). The games it starts get Zink back from the launcher (SKY_GAME_GL).
                        + "if [ \"$GALLIUM_DRIVER\" = zink ]; then export SKY_GAME_GL=zink LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe; "
                        + "unset MESA_LOADER_DRIVER_OVERRIDE; fi; "
                        + "[ -f /usr/lib/libXrandr.so.2 ] && export LD_PRELOAD=\"/usr/lib/libXrandr.so.2${LD_PRELOAD:+:$LD_PRELOAD}\"; "
                        + "export STEAM_RUNTIME=1 SDL_VIDEO_X11_DGAMOUSE=0 STEAM_LAUNCH_WRAPPER_AUDIO_NAMESPACE=0 "
                        + "LD_LIBRARY_PATH=\"$steam_root/steamrtarm64:$steam_root/steamrtarm64/panorama\"; "
                        // The client exits with 42 after updating itself and wants a fresh start; an update that cannot
                        // install asks again every time, so the restarts are capped.
                        // $1: the game to start once the client is up (empty: just the client).
                        + "game=\"$1\"; minimal=\"$2\"; extra=\"\"; "
                        // Big Picture (the Steam Deck interface) fills the screen; the desktop interface is a window of about
                        // 1280x800 that does not fit a smaller screen.
                        + "[ \"$3\" = 1 ] && [ -z \"$game\" ] && extra=\"-gamepadui\"; "
                        // To start a game the client needs no window and no web helper (the Chromium process that draws its
                        // interface and takes most of its memory), but it cannot sign in without them: only when a login is
                        // remembered does the game start that way.
                        + "if [ -n \"$game\" ] && [ \"$minimal\" = 1 ] && grep -qs '\"RememberPassword\"[[:space:]]*\"1\"' "
                        + "\"$steam_root/config/loginusers.vdf\"; then extra=\"$extra -silent -no-browser\"; fi; "
                        + "echo \"== steam launch: game=$game minimal=$minimal flags=$extra\"; "
                        // The client also crashes now and then within seconds of starting (a segmentation fault, exit 139, before any game ran): that
                        // is started again like an update restart. A crash later (a game ran, or the person used the client) ends the session.
                        + "for try in 1 2 3 4; do sky_stage client_attempt_$try; began=$(date +%s); "
                        + "\"$steam_root/steamrtarm64/steam\" -clientbeta publicbeta -no-cef-sandbox "
                        + "-cef-disable-gpu -cef-disable-gpu-compositing -cef-ozone-platform=x11 $extra ${game:+-applaunch $game} \"${@:4}\"; code=$?; "
                        + "sky_stage client_exit_$code; [ \"$code\" = 42 ] && continue; "
                        + "[ \"$code\" = 139 ] && [ $(( $(date +%s) - began )) -lt 45 ] && continue; break; done; exit $code",
                STEAM_MARKER, appId, minimal ? "1" : "0", bigPicture ? "1" : "0"};
    }

    /**
     * The launch of a program of the glibc runtime. The session itself (the proot command and its binds, the guest and host environments and
     * the files it prepares) is planned by {@code ProotSessionPlanner} and carried out by {@link LinuxProotSession}; the stages after it (the
     * Android-libc builders, the session without proot) take the guest environment of that plan.
     */
    public static Launch build(Context context, ImageFs imageFs, Container container,
                               LinuxRuntime.Installed runtime, String[] guestCommand) {
        boolean steam = java.util.Arrays.asList(guestCommand).contains(STEAM_MARKER);
        if (steam) LinuxSteamGames.removeEmptySharedLibrary(container);
        File rt = LinuxRuntime.rootDir(context, runtime.id);
        String programGuestPath = programGuestPath(guestCommand);
        // The session choice is made by LinuxRuntimeSelector from the facts read here (once, before anything is built).
        LinuxRuntimeSelector.RuntimeChoice choice = LinuxRuntimeSelector.select(selectorInput(context, container, guestCommand, programGuestPath));
        File home = container.getLinuxHomeDir();
        // A Steam session writes the launch files of the container's other games first (they need the guest environment of their containers).
        if (steam) prepareSteamGames(context, rt, imageFs.getRootDir(), container);
        LinuxProotSession.Session session = LinuxProotSession.prepare(context, imageFs, container, runtime, guestCommand, programGuestPath, choice.fastpath);
        List<String> guestEnv = session.getGuestEnv();
        writeSteamEmulatorEnv(home, guestCommand, guestEnv,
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
                case BOX64_BIONIC:
                    launch = LinuxBox64BionicDirect.build(context, imageFs, container, guestCommand, guestEnv, home);
                    break;
                case NO_PROOT:
                    launch = LinuxNoProotDirect.build(context, rt, home, session.getPlan().getArguments(), guestEnv, guestCommand);
                    break;
            }
            if (launch != null) return launch;
        }
        return session.getLaunch();
    }


    /**
     * The facts LinuxSession.build's session choice reads, for {@link LinuxRuntimeSelector}. This is the only place the choice touches the
     * container, the device and the program file.
     */
    static LinuxRuntimeSelector.Input selectorInput(Context context, Container container, String[] guestCommand, String programGuestPath) {
        LinuxRuntimeSelector.Input.Builder in = LinuxRuntimeSelector.Input.builder()
                .venus(LinuxVenus.selected(context))
                .steamClient(java.util.Arrays.asList(guestCommand).contains(STEAM_MARKER))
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

    static File sessionDirectory(Context context, String name) {
        // Android and component-screen cleanup may evict cache files during gameplay.
        File directory = new File(context.getFilesDir(), "linux-session/" + name);
        if (!directory.isDirectory() && !directory.mkdirs())
            throw new IllegalStateException("Cannot create Linux session directory: " + directory);
        return directory;
    }

    /** Legacy container extra: only "1" disables proot; absent values use proot. */
    public static final String EXTRA_NO_PROOT = "linuxNoProot";

    /**
     * Whether the program is run by FEX: the container's emulator is FEX, or the program is a 32-bit x86 one (Box64 cannot run it, FEX does). FEX makes its
     * system calls itself, without the libc functions libskypath hooks, so the paths the guest names (/tmp/.X11-unix, the home folder) are not translated: the
     * game cannot find the X server. Such a session stays under proot until libskypath covers FEX.
     */
    /**
     * The Steam client (what starts with STEAM_MARKER) stays under proot too: its links (~/.steam/steam and the others) point at guest paths
     * (/root/.local/share/Steam), which proot translates and the kernel cannot follow, and its start script makes /storage/emulated/0 with
     * mkdir -p, which the phone answers "permission denied" where proot answers "exists".
     */
    private static boolean runsOnFex(Context context, Container container, String programGuestPath) {
        if (LinuxEmulator.FEX.equals(LinuxEmulator.choice(container))) return true;
        return programGuestPath != null && elfMachine(hostFile(context, container, programGuestPath)) == 3;
    }

    /** Proot is enabled by default. Existing explicit direct-execution choices remain valid. */
    public static boolean prootEnabled(String noProotValue) {
        return !"1".equals(noProotValue);
    }

    private static boolean noProot(Container container) {
        if (prootEnabled(container.getExtra(EXTRA_NO_PROOT))) return false;
        return !new File(Environment.getExternalStorageDirectory(), "Winlator/linux-proot").exists();
    }

    /**
     * The session without proot (inventory variant L3), as {@code NoProotPlanner} plans it; the direct FEX bridge starts its guest FEX session
     * through the same function.
     *
     * @param proot the arguments the session would have given proot: its -b options are the path table
     * @return null when libskypath cannot be had (the session then runs under proot)
     */
    static Launch noProotLaunch(Context context, File rt, File home, List<String> proot, List<String> guestEnv, String[] guestCommand) {
        return LinuxNoProotDirect.build(context, rt, home, proot, guestEnv, guestCommand);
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

    private static String shellWord(String word) {
        return "'" + word.replace("'", "'\\''") + "'";
    }

    /**
     * The launch options of a shortcut of a Steam game (the ones in the shortcut's settings, written like Steam's), in
     * ~/.skynet/steam-emulator/&lt;appId&gt;.launch for the registered compatibility tool: the variables are
     * exported, the wrapper goes before the game's command and the arguments after it (Steam's own launch options for the game, set in
     * Steam, are already in that command).
     */
    static void writeSteamLaunchOptions(Container container, String appId, LinuxLaunchOptions options) {
        StringBuilder text = new StringBuilder("unset sky_wrap sky_args\n");
        for (Map.Entry<String, String> entry : options.env.entrySet()) {
            text.append("export ").append(entry.getKey()).append('=').append(shellWord(entry.getValue())).append('\n');
        }
        text.append("sky_wrap=(");
        for (String word : options.wrapper) text.append(shellWord(word)).append(' ');
        text.append(")\nsky_args=(");
        for (String word : options.args) text.append(shellWord(word)).append(' ');
        text.append(")\n");
        File dir = new File(container.getLinuxHomeDir(), ".skynet/steam-emulator");
        dir.mkdirs();
        if (!FileUtils.writeString(new File(dir, appId + ".launch"), text.toString()))
            throw new IllegalStateException("Cannot prepare Steam launch options for " + appId);
    }

    private static boolean isEmulatorVariable(String name) {
        return name.startsWith("BOX64_") || name.startsWith("FEX_") || name.startsWith("SKY_X86_") || name.startsWith("SKY_FEX_")
                || name.startsWith("SKY_GPU_MEMORY_")
                || name.equals("SKY_VENUS_PROBE_RUNNER") || name.equals("SKY_VENUS_PROBE_BINARY")
                || name.equals("SKY_GAME_SETUP_ERROR")
                || name.equals("VK_DRIVER_FILES") || name.equals("VK_ICD_FILENAMES")
                || name.equals("GALLIUM_DRIVER") || name.equals("MESA_LOADER_DRIVER_OVERRIDE")
                || name.equals("LIBGL_ALWAYS_SOFTWARE") || name.equals("LD_LIBRARY_PATH")
                || name.equals("VN_DEBUG") || name.equals("VTEST_SOCKET_NAME") || name.equals("MESA_VK_WSI_DEBUG")
                || name.equals("DROIDDECK_MALI_COMPAT") || name.equals("BL_VENUS") || name.equals("GAMESCOPE_NO_YCBCR_SAMPLERS")
                || name.equals("VK_LAYER_PATH") || name.equals("VK_ADD_IMPLICIT_LAYER_PATH") || name.equals("VK_INSTANCE_LAYERS")
                || name.equals("SDL_TOUCH_MOUSE_EVENTS") || name.equals("SDL_MOUSE_TOUCH_EVENTS")
                || name.equals("SKY_LAUNCHER") || name.equals("SKY_MIMALLOC_STUB") || name.equals("TU_DEBUG");
    }

    /**
     * A Steam game is started by the Steam client, which may already be running (another session of the container started it) with the
     * environment of that session. So a shortcut of a Steam game leaves the emulator's variables for its game in
     * ~/.skynet/steam-emulator/&lt;appId&gt;.env, and the selected SkyNetEmu compatibility tool applies them. This is
     * what lets each Steam game have its own emulator (see {@link LinuxEmulatorSetup}).
     */
    static void writeSteamEmulatorEnv(File home, String[] guestCommand, List<String> guestEnv, boolean isolateGameGpu) {
        String appId = null;
        for (int i = 0; i + 1 < guestCommand.length; i++) {
            if (STEAM_MARKER.equals(guestCommand[i])) appId = guestCommand[i + 1];
        }
        if (appId == null || !appId.matches("\\d+")) return;
        StringBuilder text = new StringBuilder("unset LIBGL_ALWAYS_SOFTWARE MESA_LOADER_DRIVER_OVERRIDE GALLIUM_DRIVER VK_DRIVER_FILES VK_ICD_FILENAMES "
                + "VN_DEBUG VTEST_SOCKET_NAME MESA_VK_WSI_DEBUG DROIDDECK_MALI_COMPAT BL_VENUS GAMESCOPE_NO_YCBCR_SAMPLERS "
                + "VK_LAYER_PATH VK_ADD_IMPLICIT_LAYER_PATH VK_INSTANCE_LAYERS "
                + "SKY_X86_BOX64_BUILD SKY_VENUS_PROBE_RUNNER SKY_VENUS_PROBE_BINARY\n");
        // Steam may still carry another session's Turnip policy. Reapply this game's
        // complete policy below rather than stripping tokens from explicit overrides.
        if (isolateGameGpu) text.append("unset TU_DEBUG\n");
        for (String entry : guestEnv) {
            int eq = entry.indexOf('=');
            if (eq <= 0 || !isEmulatorVariable(entry.substring(0, eq))) continue;
            text.append("export ").append(entry, 0, eq).append("='").append(entry.substring(eq + 1).replace("'", "'\\''")).append("'\n");
        }
        File dir = new File(home, ".skynet/steam-emulator");
        dir.mkdirs();
        File fexConfig = new File(home, ".config/fex-emu/Config.json");
        if (fexConfig.isFile()) {
            try {
                org.json.JSONObject config = new org.json.JSONObject(FileUtils.readString(fexConfig));
                org.json.JSONObject thunkConfig = new org.json.JSONObject();
                if (config.has("ThunksDB")) thunkConfig.put("ThunksDB", config.getJSONObject("ThunksDB"));
                if (!FileUtils.writeString(new File(dir, appId + ".thunks64.json"), thunkConfig.toString()))
                    throw new IllegalStateException("Cannot prepare Steam 64-bit FEX thunks for " + appId);
                // Architecture-specific thunk selection belongs to FEX_THUNKCONFIG, not the app override.
                config.remove("ThunksDB");
                if (!FileUtils.writeString(new File(dir, appId + ".fex.json"), config.toString()))
                    throw new IllegalStateException("Cannot prepare Steam FEX configuration for " + appId);
            } catch (org.json.JSONException e) {
                throw new IllegalStateException("Invalid Steam FEX configuration for " + appId, e);
            }
            text.append("export FEX_APP_CONFIG='/root/.skynet/steam-emulator/").append(appId).append(".fex.json'\n");
            text.append("export SKY_FEX_THUNKCONFIG64='/root/.skynet/steam-emulator/").append(appId).append(".thunks64.json'\n");
        }
        File thunks = new File(home, ".config/fex-emu/ThunkConfig32.json");
        if (thunks.isFile()) {
            if (!FileUtils.copy(thunks, new File(dir, appId + ".thunks.json")))
                throw new IllegalStateException("Cannot prepare Steam FEX thunks for " + appId);
            text.append("export SKY_FEX_THUNKCONFIG32='/root/.skynet/steam-emulator/").append(appId).append(".thunks.json'\n");
        }
        if (!FileUtils.writeString(new File(dir, appId + ".env"), text.toString()))
            throw new IllegalStateException("Cannot prepare Steam emulator for " + appId);
    }

    static void prepareSteamGames(Context context, File rt, File imageFsRoot, Container container) {
        LinuxSteamGames.sync(context, container);
        File[] shortcuts = container.getDesktopDir().listFiles((dir, name) -> name.endsWith(".desktop"));
        if (shortcuts == null) return;
        for (File file : shortcuts) {
            com.winlator.cmod.container.Shortcut shortcut = new com.winlator.cmod.container.Shortcut(container, file);
            if (!isSteamGame(shortcut.path)) continue;
            String appId = steamAppId(shortcut.path);
            if (!appId.matches("\\d+")) continue;
            GameProfiles.Effective profile = GameProfiles.resolve(context, container, shortcut);
            LinuxLaunchOptions own = LinuxLaunchOptions.parse(shortcut.getExtra(LinuxLaunchOptions.EXTRA),
                    shortcut.getExtra(LinuxLaunchOptions.EXTRA_ENV_VARS));
            LinuxLaunchOptions options = profile == null ? own : LinuxLaunchOptions.merged(profile.env, profile.programArgs(), own);
            writeSteamLaunchOptions(container, appId, options);
            Container gameContainer = LinuxEmulatorSetup.of(container, shortcut);
            if (!gameContainer.getLinuxRuntime().equals(container.getLinuxRuntime())) {
                writeSteamEmulatorEnv(container.getLinuxHomeDir(), new String[]{STEAM_MARKER, appId},
                        java.util.Collections.singletonList("SKY_GAME_SETUP_ERROR=This game needs a different Linux runtime; start it from its SkyNetEmu shortcut."), false);
                continue;
            }
            LinuxRootfs.Installed sessionRootfs = LinuxRootfs.resolve(context, container);
            LinuxRootfs.Installed gameRootfs = LinuxRootfs.resolve(context, gameContainer);
            if (gameRootfs != null && (sessionRootfs == null || !gameRootfs.dir.equals(sessionRootfs.dir))) {
                writeSteamEmulatorEnv(container.getLinuxHomeDir(), new String[]{STEAM_MARKER, appId},
                        java.util.Collections.singletonList("SKY_GAME_SETUP_ERROR=This game needs a different FEX root filesystem; start it from its SkyNetEmu shortcut."), false);
                continue;
            }
            List<String> env = LinuxGuestEnvironment.build(context, rt, imageFsRoot, gameContainer, null, null, false);
            writeSteamEmulatorEnv(container.getLinuxHomeDir(), new String[]{STEAM_MARKER, appId}, env,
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
