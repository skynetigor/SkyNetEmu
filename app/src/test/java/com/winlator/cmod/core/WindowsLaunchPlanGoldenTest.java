package com.winlator.cmod.core;

import static com.winlator.cmod.testing.Fixtures.container;
import static com.winlator.cmod.testing.Fixtures.pe;
import static com.winlator.cmod.testing.Fixtures.scrub;
import static com.winlator.cmod.testing.Fixtures.shortcut;

import com.skynetemu.app.games.GameAdapters;
import com.skynetemu.app.games.WindowsGameAdapter;
import com.skynetemu.app.games.WindowsGameLaunch;
import com.winlator.cmod.container.Container;
import com.winlator.cmod.container.Shortcut;
import com.winlator.cmod.testing.Golden;
import com.winlator.cmod.xenvironment.ImageFs;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Characterises WindowsLaunchPlan with the real Container, Shortcut, ImageFs, GameFolder and EnvVars classes on a
 * temporary directory: no Android runtime, no mocks, only org.json (a test dependency) and the stubbed android.jar.
 */
public class WindowsLaunchPlanGoldenTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void argumentParsingAndSerialisation() {
        String[] commands = {null, "", "  \t ", "\"\"", "one \"\" two",
                "-userpath \"C:\\BeamNG User\\current\" -level gridmap_v2", "prefix\"with spaces\"suffix",
                "\"ab\\\"c\" \"\\\\\" d", "a\\\\\\b d\"e f\"g h", "a\"b\"\" c d", "'single quotes' $HOME %PATH%"};
        StringBuilder out = new StringBuilder();
        for (String command : commands) out.append("parse ").append(command == null ? "null" : "[" + command + "]")
                .append(" -> ").append(WindowsLaunchPlan.parseArguments(command)).append('\n');
        List<List<String>> lists = Arrays.asList(Collections.emptyList(), Arrays.asList(""), Arrays.asList("plain", "path with spaces"),
                Arrays.asList("C:\\dir\\"), Arrays.asList("a\"b"), Arrays.asList("slash\\\"quote"), Arrays.asList("space slash \\"),
                Arrays.asList("-gfx", "vk", "-nosteam", "-userpath", "C:/beamng-arm64-user"));
        for (List<String> list : lists) out.append("serialize ").append(list).append(" -> [")
                .append(WindowsLaunchPlan.serializeArguments(list)).append("]\n");
        Golden.check("WindowsLaunchPlan.arguments", out.toString());
    }

    /** As the launch asks for them. */
    private static String gameArguments(Container c, Shortcut s, WindowsLaunchPlan plan) {
        return GameAdapters.windowsArguments(new WindowsGameLaunch(null, c, s, plan.executable, plan.inlineArguments, new com.skynetemu.app.games.DirectXSetup("wined3d", "", "")), s.getExtra("execArgs"));
    }

    private WineInfo nativeWine(File dir) throws Exception {
        File elf = new File(dir, "bin/wine");
        elf.getParentFile().mkdirs();
        byte[] header = new byte[64];
        header[0] = 0x7f; header[1] = 'E'; header[2] = 'L'; header[3] = 'F'; header[4] = 2; header[5] = 1; header[18] = (byte) 183;
        Files.write(elf.toPath(), header);
        pe(new File(dir, "lib/wine/aarch64-windows/ntdll.dll"), 0xaa64);
        pe(new File(dir, "lib/wine/aarch64-windows/kernel32.dll"), 0xaa64);
        return new WineInfo("proton", "9.0", "arm64ec", dir.getPath());
    }

    @Test
    public void nativeArm64PlansForDifferentShortcuts() throws Exception {
        File work = tmp.getRoot();
        ImageFs fs = ImageFs.find(new File(work, "imagefs"));
        Container c = container(new File(work, "imagefs/home/xuser-7"), 7, false);
        WineInfo wine = nativeWine(new File(work, "proton-arm64"));
        File dShared = new File(work, "shared games");
        c.setDrives("D:" + dShared.getPath());
        File generic = pe(new File(fs.getRootDir(), "home/games/ARM Game with spaces/BinArm64/Game.arm64.exe"), 0xaa64);
        File beamng = pe(new File(fs.getRootDir(), "home/games/BeamNG.drive/BinArm64/BeamNG.drive.arm64.exe"), 0xaa64);
        File drive = pe(new File(dShared, "ARM Game/Game.exe"), 0xaa64);
        File x64 = pe(new File(fs.getRootDir(), "home/games/x64/Game.exe"), 0x8664);

        String[][] cases = {
                {"generic", "\"" + generic + "\" -inline \"two words\"", "-userpath \"C:\\user path\\current\" \"\""},
                {"beamng", "\"" + beamng + "\" -level gridmap_v2", ""},
                {"mapped-drive", "\"D:\\ARM Game\\Game.exe\"", ""},
                {"x86-64", "\"" + x64 + "\"", ""},
        };
        StringBuilder out = new StringBuilder();
        for (String[] k : cases) {
            Shortcut s = shortcut(c, new File(work, "desktop"), k[0], k[1], Collections.singletonMap("execArgs", k[2]));
            WindowsLaunchPlan plan = WindowsLaunchPlan.resolve(fs, c, s, wine, GameAdapters::windowsWorkingFolder);
            out.append("== ").append(k[0]).append("\n  architecture=").append(plan.architecture)
                    .append(" nativeArm64=").append(plan.nativeArm64).append('\n')
                    .append("  nativeExecutablePath=").append(plan.nativeExecutablePath).append('\n')
                    .append("  nativeWorkingDirectory=").append(plan.nativeWorkingDirectory).append('\n');
            if (plan.nativeArm64) {
                for (String arg : plan.wineArguments("1280x720", gameArguments(c, s, plan))) out.append("  argv ").append(arg).append('\n');
                EnvVars env = new EnvVars("HODLL=libwow64fex.dll WINE_NO_DUPLICATE_EXPLORER=1 WINEDLLOVERRIDES=ddraw=n WINEESYNC=1 CUSTOM=kept");
                plan.applyEnvironment(env);
                WindowsGameAdapter game = GameAdapters.forWindowsProgram(plan.executable);
                if (game != null) game.windowsEnvironment(plan.executable, env);
                out.append("  env ").append(env).append('\n');
            }
        }
        // Rejections are part of the behaviour too.
        try {
            WindowsLaunchPlan.resolve(fs, c, shortcut(c, new File(work, "desktop"), "no-native-wine", "\"" + generic + "\"", Collections.emptyMap()), new WineInfo("proton", "9.0", "arm64ec", (String) null), GameAdapters::windowsWorkingFolder);
            out.append("== rejected: none\n");
        } catch (IllegalArgumentException e) {
            out.append("== rejected: ").append(e.getMessage()).append('\n');
        }
        Golden.check("WindowsLaunchPlan.resolve", scrub(out.toString(), work));
    }

    @Test
    public void moreShortcutKinds() throws Exception {
        File work = tmp.getRoot();
        ImageFs fs = ImageFs.find(new File(work, "imagefs"));
        Container c = container(new File(work, "imagefs/home/xuser-8"), 8, false);
        WineInfo wine = nativeWine(new File(work, "proton-arm64"));
        File games = new File(fs.getRootDir(), "home/games");
        File x86 = pe(new File(games, "x86/Game32.exe"), 0x014c);
        File upper = pe(new File(games, "upper/GAME.EXE"), 0xaa64);
        File arm = pe(new File(games, "arm/Bin/Game.exe"), 0xaa64);
        File notPe = new File(games, "bad/Game.exe");
        notPe.getParentFile().mkdirs();
        Files.write(notPe.toPath(), new byte[]{1, 2, 3});
        String[][] cases = {
                {"x86-32", "\"" + x86 + "\"", ""},
                {"upper-case-extension", "\"" + upper + "\"", "-windowed"},
                {"arm64-in-bin", "\"" + arm + "\"", "-a \"b c\" -d"},
                {"not-a-pe", "\"" + notPe + "\"", ""},
                {"missing-file", "\"" + new File(games, "none/Game.exe") + "\"", ""},
                {"unquoted-path", arm.getPath(), ""},
                {"z-drive-path", "\"Z:" + arm.getPath().replace('/', '\\') + "\"", ""},
                {"empty-exec", "", ""},
        };
        StringBuilder out = new StringBuilder();
        for (String[] k : cases) {
            out.append("== ").append(k[0]).append('\n');
            try {
                Shortcut s = shortcut(c, new File(work, "desktop"), k[0], k[1], Collections.singletonMap("execArgs", k[2]));
                WindowsLaunchPlan plan = WindowsLaunchPlan.resolve(fs, c, s, wine, GameAdapters::windowsWorkingFolder);
                out.append("  architecture=").append(plan.architecture).append(" nativeArm64=").append(plan.nativeArm64)
                        .append('\n')
                        .append("  nativeExecutablePath=").append(plan.nativeExecutablePath).append('\n');
                if (plan.nativeArm64) for (String arg : plan.wineArguments("1280x720", gameArguments(c, s, plan))) out.append("  argv ").append(arg).append('\n');
            } catch (RuntimeException e) {
                out.append("  rejected ").append(e.getClass().getSimpleName()).append(": ").append(e.getMessage()).append('\n');
            }
        }
        Golden.check("WindowsLaunchPlan.kinds", scrub(out.toString(), work));
    }
}
