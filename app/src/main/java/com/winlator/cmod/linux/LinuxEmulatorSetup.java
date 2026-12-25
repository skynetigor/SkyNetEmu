package com.winlator.cmod.linux;

import com.winlator.cmod.container.Container;
import com.winlator.cmod.container.Shortcut;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The x86 emulator a Linux program runs under: what its shortcut says, which is a copy of the container's settings made when
 * the shortcut was written (see {@link LinuxShortcutDefaults}). A shortcut's extras have the container's names, so the setup
 * code is shared. The settings are decided when the session is built (the emulator's variables, the FEX configuration, the
 * binds of its root filesystem), so the session gets {@link #of} instead of the container.
 */
public final class LinuxEmulatorSetup {
    /** Container (or shortcut) extra: "1" runs Turnip without its tiled (GMEM) rendering, TU_DEBUG=sysmem. */
    public static final String EXTRA_TU_SYSMEM = "linuxTuSysmem";
    public static final String EXTRA_ISOLATE_GAME_GPU = "linuxIsolateGameGpu";

    /** The shortcut extras that belong to the emulator. */
    public static final String[] EXTRAS = {
            LinuxEmulator.EXTRA_EMULATOR, LinuxEmulator.EXTRA_ID, LinuxEmulator.EXTRA_PRESET, LinuxEmulator.EXTRA_ROOTFS,
            LinuxEmulator.EXTRA_FEX_PRESET, LinuxEmulator.EXTRA_CROSS86_PRESET, LinuxEmulator.EXTRA_FEX_THUNKS, LinuxFex.EXTRA_GL_32,
            LinuxFex.EXTRA_GL_VENDOR, EXTRA_TU_SYSMEM, EXTRA_ISOLATE_GAME_GPU,
            LinuxDriverManager.EXTRA_DRIVER, LinuxGpuMemory.EXTRA, LinuxSession.EXTRA_GL_DRIVER, LinuxSession.EXTRA_VULKAN_PRESENT,
            LinuxBionicSession.EXTRA, LinuxLiftedBionicSession.EXTRA, LinuxSession.EXTRA_NO_PROOT, LinuxDirectFexBridge.EXTRA, LinuxProot.EXTRA, LinuxTouchMode.EXTRA,
            com.skynetemu.app.features.FrameGenerationFeature.EXTRA_PERFORMANCE_MODE, com.skynetemu.app.features.FrameGenerationFeature.EXTRA_PRESENT_MODE
    };

    private LinuxEmulatorSetup() {}

    /** Whether the shortcut sets any of the emulator's settings. */
    public static boolean overrides(Shortcut shortcut) {
        if (shortcut == null) return false;
        for (String name : EXTRAS) if (!shortcut.getExtra(name).isEmpty()) return true;
        return false;
    }

    /**
     * The container the session is built for: this one when the shortcut leaves the emulator alone, otherwise a copy that has the
     * shortcut's settings. Choosing another emulator drops the container's build and preset (they name builds of the other one).
     */
    public static Container of(Container container, Shortcut shortcut) {
        return noProotProgram(sharedStorageBeamNG(settings(container, shortcut), shortcut), shortcut);
    }

    /**
     * A program started from a shortcut (not the Steam client, not a Steam game) never runs under PRoot: the session is built for a copy
     * of the container that says no PRoot and the default PRoot pair, whatever the container or shortcut stored (an old
     * {@code linuxNoProot=0}, a {@code linuxProotMode}, or nothing), and bionic when the program is one the Android routes run (an x86-64 ELF,
     * or an AArch64 one built for Android's linker); any other program is glibc's, for the hidden last route (the glibc loader).
     * The stored settings are left as they are; the copy is never saved.
     */
    private static Container noProotProgram(Container effective, Shortcut shortcut) {
        if (effective == null || shortcut == null || !effective.isLinux()) return effective;
        String path = shortcut.path;
        if (path == null || path.isEmpty() || LinuxSession.isSteam(path) || LinuxSession.isSteamGame(path)) return effective;
        Map<String, String> over = new LinkedHashMap<>();
        over.put(LinuxSession.EXTRA_NO_PROOT, "1");
        over.put(LinuxBionicSession.EXTRA, androidProgram(effective, path) ? "1" : "0");
        over.put(LinuxProot.EXTRA, "runtime");
        return effective.copyWithExtras(over);
    }

    /** Whether the program is an x86-64 ELF or an AArch64 one built for Android (read from the file; the runtime's own programs are glibc's). */
    private static boolean androidProgram(Container container, String guestPath) {
        File file = null;
        if (guestPath.startsWith("/root/")) file = new File(container.getLinuxHomeDir(), guestPath.substring(6));
        else if (guestPath.startsWith("/storage/") || guestPath.startsWith("/sdcard/") || guestPath.startsWith("/data/")) file = new File(guestPath);
        if (file == null) return false;
        int machine = LinuxSession.elfMachine(file);
        if (machine == 62) return true;
        String interpreter = machine == 183 ? LinuxSession.elfInterpreter(file) : null;
        return interpreter != null && interpreter.startsWith("/system/bin/linker");
    }

    /**
     * FEX under PRoot cannot map programs from noexec shared storage. For BeamNG there it is not refused: the direct Android FEX
     * session maps guest files without PROT_EXEC and runs the game from shared storage, which needs bionic and no PRoot, so those
     * are chosen for the session whatever the shortcut says. The shortcut itself is not changed.
     */
    private static Container sharedStorageBeamNG(Container effective, Shortcut shortcut) {
        if (effective == null || shortcut == null || !effective.isLinux()
                || !LinuxEmulator.FEX.equals(LinuxEmulator.choice(effective)) || LinuxBionicSession.enabled(effective)) return effective;
        String path = shortcut.path;
        File program = com.skynetemu.app.games.GameAdapters.sharedStorageProgram(path, shortcut.getExtra("gameRoot"));
        if (program == null || !com.skynetemu.app.games.GameAdapters.runsOnFexFromSharedStorage(program)
                || !LinuxProgramPaths.isWithin(android.os.Environment.getExternalStorageDirectory(), program)
                || LinuxSession.elfMachine(program) != 62) return effective;
        Map<String, String> over = new LinkedHashMap<>();
        over.put(LinuxBionicSession.EXTRA, "1");
        over.put(LinuxSession.EXTRA_NO_PROOT, "1");
        return effective.copyWithExtras(over);
    }

    private static Container settings(Container container, Shortcut shortcut) {
        if (container == null || !container.isLinux() || shortcut == null) return container;
        // A shortcut with its own settings decides all of them, an empty one included (no driver of its own, say, means the
        // runtime's, not the container's).
        if (LinuxShortcutDefaults.isOwn(shortcut)) {
            Map<String, String> own = new LinkedHashMap<>();
            for (String name : EXTRAS) own.put(name, shortcut.getExtra(name));
            return session(container.copyWithExtras(own), shortcut);
        }
        if (!overrides(shortcut) && shortcut.getExtra("graphicsDriverConfig").isEmpty()) return container;
        Map<String, String> over = new LinkedHashMap<>();
        String emulator = shortcut.getExtra(LinuxEmulator.EXTRA_EMULATOR);
        boolean switched = !emulator.isEmpty() && !emulator.equals(LinuxEmulator.choice(container));
        if (switched) {
            over.put(LinuxEmulator.EXTRA_ID, "");
            over.put(LinuxEmulator.EXTRA_PRESET, "");
        }
        for (String name : EXTRAS) {
            String value = shortcut.getExtra(name);
            if (!value.isEmpty()) over.put(name, value);
        }
        return session(container.copyWithExtras(over), shortcut);
    }

    private static Container session(Container copy, Shortcut shortcut) {
        // The GPU memory budget is the Windows editor's Max Device Memory when the shortcut has one (maxDeviceMemory in its graphics driver config),
        // else the older key of Linux shortcuts, which the copy already carries.
        String config = shortcut.getExtra("graphicsDriverConfig");
        if (!"0".equals(LinuxGpuMemory.normalize(LinuxGpuMemory.configValue(config, "maxDeviceMemory"))))
            copy.putExtra(LinuxGpuMemory.EXTRA, LinuxGpuMemory.resolve(config, shortcut.getExtra(LinuxGpuMemory.EXTRA)));
        String runtime = shortcut.getExtra(LinuxShortcutDefaults.RUNTIME);
        if (!runtime.isEmpty()) copy.setLinuxRuntime(runtime);
        String variables = shortcut.getExtra(LinuxLaunchOptions.EXTRA_ENV_VARS);
        com.winlator.cmod.core.EnvVars env = new com.winlator.cmod.core.EnvVars(
                LinuxShortcutDefaults.isOwn(shortcut) || Container.DEFAULT_ENV_VARS.equals(copy.getEnvVars()) ? "" : copy.getEnvVars());
        LinuxLaunchOptions.parse("", variables).env.forEach(env::put);
        copy.setEnvVars(env.toString());
        String cpu = shortcut.getExtra("cpuList");
        if (!cpu.isEmpty()) copy.setCPUList(cpu);
        String graphics = shortcut.getExtra("graphicsDriverConfig");
        if (!graphics.isEmpty()) copy.setGraphicsDriverConfig(graphics);
        return copy;
    }
}
