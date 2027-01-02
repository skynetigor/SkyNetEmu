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
            LinuxEmulator.EXTRA_FEX_PRESET, LinuxEmulator.EXTRA_CROSS86_PRESET, LinuxEmulator.EXTRA_FEX_THUNKS, LinuxFex.EXTRA_GL_VENDOR, EXTRA_TU_SYSMEM, EXTRA_ISOLATE_GAME_GPU,
            LinuxDriverManager.EXTRA_DRIVER, LinuxGpuMemory.EXTRA, LinuxSession.EXTRA_GL_DRIVER, LinuxSession.EXTRA_VULKAN_PRESENT,
            LinuxBionicSession.EXTRA, LinuxLiftedBionicSession.EXTRA, LinuxDirectFexBridge.EXTRA, LinuxTouchMode.EXTRA,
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
        return onAndroid(settings(container, shortcut), shortcut);
    }

    /**
     * x86 programs and Steam games run on Android's own libraries, whatever the container or the shortcut stored (an old {@code linuxBionic=0}, or
     * nothing): the session is built for a copy that says so. A program of the runtime itself (AArch64 for glibc, a script) says the opposite. The
     * stored settings are left as they are; the copy is never saved.
     */
    private static Container onAndroid(Container effective, Shortcut shortcut) {
        if (effective == null || shortcut == null || !effective.isLinux()) return effective;
        String path = shortcut.path;
        if (path == null || path.isEmpty() || LinuxSession.isSteam(path)) return effective;
        Map<String, String> over = new LinkedHashMap<>();
        if (LinuxSession.isSteamGame(path)) {
            over.put(LinuxBionicSession.EXTRA, "1");
            over.put(LinuxDirectFexBridge.EXTRA, "1");
        }
        else over.put(LinuxBionicSession.EXTRA, androidProgram(effective, path) ? "1" : "0");
        return effective.copyWithExtras(over);
    }

    /** Whether the program is an x86 ELF or an AArch64 one built for Android (read from the file; the runtime's own programs are glibc's). */
    private static boolean androidProgram(Container container, String guestPath) {
        File file = null;
        if (guestPath.startsWith("/root/")) file = new File(container.getLinuxHomeDir(), guestPath.substring(6));
        else if (guestPath.startsWith("/storage/") || guestPath.startsWith("/sdcard/") || guestPath.startsWith("/data/")) file = new File(guestPath);
        if (file == null) return false;
        if (LinuxOwnGame.programOf(guestPath, file) != null) return true;
        int machine = LinuxSession.elfMachine(file);
        if (machine == 62 || machine == 3) return true;
        String interpreter = machine == 183 ? LinuxSession.elfInterpreter(file) : null;
        return LinuxRuntimeSelector.isAndroidLinker(interpreter);
    }

    /** {@code container} for a 32-bit x86 program: Box64 and Cross86 cannot run one, so another emulator than FEX is replaced by the installed FEX. */
    static Container forProgram(android.content.Context context, Container container, int machine) {
        if (machine != 3 || LinuxEmulator.FEX.equals(LinuxEmulator.choice(container))) return container;
        for (LinuxEmulator.Installed fex : LinuxEmulator.list(context, LinuxEmulator.FEX)) {
            if (!LinuxFexBionicSession.supportedBionicBuild(fex.id)) continue;
            Map<String, String> over = new LinkedHashMap<>();
            over.put(LinuxEmulator.EXTRA_EMULATOR, LinuxEmulator.FEX);
            over.put(LinuxEmulator.EXTRA_ID, fex.id);
            return container.copyWithExtras(over);
        }
        return container;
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
