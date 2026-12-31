package com.winlator.cmod.linux;

import static com.winlator.cmod.linux.OracleSupport.bionicElf;
import static com.winlator.cmod.linux.OracleSupport.command;
import static com.winlator.cmod.linux.OracleSupport.describe;
import static com.winlator.cmod.linux.OracleSupport.elf;
import static com.winlator.cmod.linux.OracleSupport.list;
import static com.winlator.cmod.linux.OracleSupport.touch;
import static com.winlator.cmod.testing.Fixtures.container;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.winlator.cmod.container.Container;
import com.winlator.cmod.lsfg.LsfgManager;
import com.winlator.cmod.xenvironment.ImageFs;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * TEMPORARY (delete at the end of phase 2, with {@link OldLiftedBionicSessionOracle}): proves that the planned L6 launch
 * (LinuxLiftedBionicDirect: edge, LiftedBionicPlanner, PlanExecutor) is identical to the old LinuxLiftedBionicSession.build: the Launch (argv,
 * environment array in order, working directory, mode), every file left behind, the frame generation state, the session's static `active`
 * flag, and the null returns and failures. The grid covers the lifted BeamNG 0.40 and 0.39.4 shortcuts with and without the internal UI
 * environment and the upscaler environment.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class, shadows = {ShadowProcessHelper.class, ShadowOsSymlink.class})
public class LinuxLiftedBionicOracleTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private Context context;
    private File files;
    private File external;
    private ImageFs imageFs;
    private int containers;

    @Before
    public void seedDevice() throws Exception {
        LinuxLiftedBionicSession.markActive(false);
        context = ApplicationProvider.getApplicationContext();
        files = context.getFilesDir();
        external = OracleSupport.externalWinlator().getParentFile();
        imageFs = ImageFs.find(context);
        touch(new File(imageFs.getLibDir(), "libvulkan_wrapper.so"), "wrapper");
        touch(new File(imageFs.getRootDir(), com.winlator.cmod.core.GraphicsRuntime.MARKER), "installed");
        Container c = newContainer();
        bionicElf(new File(c.getLinuxHomeDir(), "warm/prog"), "/system/bin/linker64");
        OldLiftedBionicSessionOracle.build(context, imageFs, c, command("/root/warm/prog", list(), list()), list("HOME=/root"), c.getLinuxHomeDir());
        wipe(null);
    }

    @After
    public void restore() throws Exception {
        LsfgManager.endSession();
        LsfgManager.setPresentCadenceListener(null);
        OracleSupport.delete(LsfgManager.getDllFile(context));
    }

    private Container newContainer() throws Exception {
        Container c = container(new File(tmp.getRoot(), "c" + (++containers)), containers, true);
        c.putExtra("linuxEmulator", "none");
        return c;
    }

    private void wipe(File game) throws Exception {
        File bionic = new File(files, "linux-bionic");
        for (String name : new String[]{"wrapper_icd.json", "platform-tls"}) OracleSupport.delete(new File(bionic, name));
        OracleSupport.delete(new File(files, "linux-gpu-memory"));
        File logs = new File(external, "Winlator/logs");
        File[] dumps = logs.listFiles();
        if (dumps != null) for (File f : dumps) OracleSupport.delete(f);
        OracleSupport.delete(new File(external, "Winlator/linux-bionic.env"));
        OracleSupport.delete(logs);
        if (game != null) OracleSupport.delete(new File(game, "lua"));
    }

    private static final int LOGS_DIR = 1, TLS_BLOCKED = 2, DEBUG_ENV = 4, EXT_SAME = 8, EXT_DIFFERENT = 16, EXT_BLOCKED = 32;
    private static final String DEBUG_TEXT = "# c\nSKY_DLOPEN_DENY=libfoo\nBOX64_LOG=1\n  KEY2 =  v 2 \nbadline\nSKY_PIN=0\n=novalue\n";

    private void prepare(int bits, File game) throws Exception {
        wipe(game);
        if ((bits & LOGS_DIR) != 0) new File(external, "Winlator/logs").mkdirs();
        if ((bits & TLS_BLOCKED) != 0) touch(new File(files, "linux-bionic/platform-tls"), "a file where the folder should be");
        if ((bits & DEBUG_ENV) != 0) touch(new File(external, "Winlator/linux-bionic.env"), DEBUG_TEXT);
        if (game != null) {
            File ext = new File(game, "lua/ge/extensions/skynetwebui.lua");
            if ((bits & EXT_SAME) != 0)
                touch(ext, new String(context.getAssets().open("linux/skynetwebui.lua").readAllBytes(), StandardCharsets.UTF_8));
            if ((bits & EXT_DIFFERENT) != 0) touch(ext, "-- an older version\n");
            if ((bits & EXT_BLOCKED) != 0) touch(new File(game, "lua"), "a file where the folder should be");
        }
    }

    private int compared, nulls, failures;

    private void same(String name, Container c, String[] command, List<String> env, int bits, File game) throws Exception {
        File[] roots = {files, external, c.getRootDir()};
        prepare(bits, game);
        OracleSupport.resetLsfgState();
        org.robolectric.shadows.ShadowLog.clear();
        String before = describe(() -> OldLiftedBionicSessionOracle.build(context, imageFs, c, command, env, c.getLinuxHomeDir()))
                + "\n" + OracleSupport.lsfgState() + " active=" + OldLiftedBionicSessionOracle.enabled(c) + "\n" + OracleSupport.diagnostics();
        Map<String, String> oldTree = OracleSupport.tree(roots);
        prepare(bits, game);
        OracleSupport.resetLsfgState();
        org.robolectric.shadows.ShadowLog.clear();
        String after = describe(() -> LinuxLiftedBionicDirect.build(context, imageFs, c, command, env, c.getLinuxHomeDir()))
                + "\n" + OracleSupport.lsfgState() + " active=" + LinuxLiftedBionicSession.enabled(c) + "\n" + OracleSupport.diagnostics();
        Map<String, String> newTree = OracleSupport.tree(roots);
        prepare(0, game);
        assertEquals(name + ": launch", before, after);
        OracleSupport.assertSameTree(name, oldTree, newTree);
        compared++;
        if (before.startsWith("NULL")) nulls++;
        if (before.startsWith("THROWS")) failures++;
    }

    // ---- shapes ----------------------------------------------------------------------------------------------------------

    private static final String[] PROGRAMS = {
            "/root/games/BeamNG.drive/BinLinuxArm64/BeamNG.drive.x64",              // 0.40: the BinLinux folder with the x86-64 executable is beside it
            "/root/games/BeamNG.drive-0.39.4/BinLinuxArm64/BeamNG.drive.x64",       // 0.39.4: no BinLinux folder
            "/root/games/other-bng/BinLinux/BeamNG.drive.x64",                      // BeamNG's name in BinLinux, built for Android's C library
            "/root/games/lifted/app"};                                              // any other lifted program

    private File shape(Container c, int program, int gpu, int lsfg) throws Exception {
        File home = c.getLinuxHomeDir();
        File exe = bionicElf(new File(home, PROGRAMS[program].substring(6)), "/system/bin/linker64");
        if (program == 0) elf(new File(home, "games/BeamNG.drive/BinLinux/BeamNG.drive.x64"), 62);
        if (program == 2) new File(home, "games/other-bng").mkdirs();
        if (gpu == 1) c.putExtra(LinuxGpuMemory.EXTRA, "4096");
        File dll = LsfgManager.getDllFile(context);
        if (lsfg == 1 || lsfg == 2) touch(dll, "MZ"); else OracleSupport.delete(dll);
        if (lsfg == 1) c.putExtra(LsfgManager.EXTRA_MULTIPLIER, "2");
        if (lsfg == 2) { c.putExtra(LsfgManager.EXTRA_MULTIPLIER, "4"); c.putExtra(LsfgManager.EXTRA_FLOW_SCALE, "0.6"); c.putExtra(LsfgManager.EXTRA_PERFORMANCE_MODE, "1"); }
        if (lsfg == 3) c.putExtra(LsfgManager.EXTRA_MULTIPLIER, "3");
        return exe.getParentFile().getParentFile();
    }

    private static final List<String> BASE = list("HOME=/root", "DISPLAY=:0", "PATH=/usr/bin:/bin", "LANG=C.UTF-8", "LD_LIBRARY_PATH=/root/lib:/usr/lib");

    /** The session's environment: what the glibc session gave (the upscaler's and the internal UI's variables among them). */
    private static List<String> sessionEnv(int variant) {
        List<String> env = list(BASE.toArray(new String[0]));
        switch (variant) {
            case 1: env.addAll(list("SKY_UP=1", "SKY_UP_SCALE=0.7", "SKY_UP_SHARPEN=0.3", "SKY_UP_MODE=fsr")); break;   // the upscaler
            case 2: env.addAll(list("SKY_CEF_NATIVE_TOUCH=1", "SDL_TOUCH_MOUSE_EVENTS=0", "SDL_VIDEO_X11_XINPUT2=1", "FONTCONFIG_FILE=/root/cef040/fonts.conf",
                    "SKY_CEF_LIB=/root/cef040/cef/libcef.so", "SKY_CEF_DIR=/root/cef040/cef", "SKY_EXE_PATH=/root/cef040/game/BinLinux/BeamNG.drive.x64", "TMPDIR=/data/cache",
                    "SKY_CEF_CACHE=/data/cache/bi040", "SKY_CEF_ARGS=--disable-gpu,--disable-in-process-stack-traces")); break;   // the internal UI
            case 3: env.addAll(list("SKY_UP=1", "SKY_UP_SCALE=0.5", "SKY_CEF_NATIVE_TOUCH=1", "SDL_TOUCH_MOUSE_EVENTS=0", "SKY_CEF_LIB=/root/cef040/cef/libcef.so", "SKY_LIFTED_CWD=/root/games/BeamNG.drive/BinLinux")); break;
            case 4: env.addAll(list("SKY_ROOT=/r", "SKY_PATHMAP=a", "SKY_LIBPATH=p", "SKY_LOADER=l", "SKY_SELF=s", "SKY_FEX_X=1", "SKY_X86_EMULATOR=box64", "SKY_X86_32_EMULATOR=fex",
                    "SKY_CUSTOM=/root/x", "TZ=UTC", "SDL_A=1", "TU_DEBUG=noconform", "MESA_GLTHREAD=true", "WRAPPER_X=y", "FEX_NOT_THIS=1", "FEX_OTHER=1", "GDK_BACKEND=x11", "NOEQUALS", "=lead", "A=b=c")); break;
            case 5: env.addAll(list("SKY_DLOPEN_DENY=libx", "SKY_PIN=0", "SKY_EXE_PATH=/mine/exe", "SKY_LIFTED_CWD=/root/cwd-one", "SKY_LIFTED_CWD=/root/cwd-two", "LD_PRELOAD=/pre.so")); break;
            default: break;
        }
        return env;
    }

    @Test
    public void gridOfShapes() throws Exception {
        int[] devices = {LOGS_DIR, LOGS_DIR | EXT_SAME, LOGS_DIR | EXT_DIFFERENT, LOGS_DIR | EXT_BLOCKED, LOGS_DIR | DEBUG_ENV, TLS_BLOCKED | LOGS_DIR, 0, DEBUG_ENV | EXT_DIFFERENT | LOGS_DIR};
        int counter = 0;
        for (int program = 0; program < PROGRAMS.length; program++) {
            for (int gpu = 0; gpu < 2; gpu++) {
                for (int lsfg = 0; lsfg < 4; lsfg++) {
                    for (int v = 0; v < 6; v++) {
                        for (int shape = 0; shape < 2; shape++) {
                            Container c = newContainer();
                            File game = shape(c, program, gpu, lsfg);
                            int bits = devices[counter++ % devices.length];
                            List<String> variables = shape == 0 ? list() : list("SKY_X=/root/y", "HOME=/root/h", "SKY_LIFTED_CWD=/root/games/BeamNG.drive/Content", "BADENTRY", "=x", "SKY_PIN=2");
                            List<String> arguments = shape == 0 ? list() : (v % 2 == 0 ? list("-novid", "/root/save") : list("-lua", "mine()", "-nosteam"));
                            if (v == 3 && shape == 0) arguments = list("-nosfx", "-nogfxbindless");
                            String name = PROGRAMS[program] + " gpu=" + gpu + " lsfg=" + lsfg + " env=" + v + " shape=" + shape + " bits=" + bits;
                            same(name, c, command(PROGRAMS[program], variables, arguments), sessionEnv(v), bits, game);
                        }
                    }
                }
            }
        }
        System.out.println("oracle L6 grid: " + compared + " cases, " + nulls + " returning null, " + failures + " failing alike");
        assertTrue(compared >= 380);
    }

    /** The real-world shortcuts, each with every device quirk: lifted BeamNG 0.40 and 0.39.4, with and without the internal UI and the upscaler. */
    @Test
    public void liftedBeamNgShortcutsWithEveryQuirk() throws Exception {
        int[] quirks = {LOGS_DIR, LOGS_DIR | TLS_BLOCKED, LOGS_DIR | DEBUG_ENV, LOGS_DIR | EXT_SAME, LOGS_DIR | EXT_DIFFERENT, LOGS_DIR | EXT_BLOCKED, 0};
        int[][] shortcuts = {{0, 1}, {0, 2}, {0, 3}, {0, 0}, {1, 1}, {1, 2}, {1, 3}, {1, 0}};   // program, environment variant
        int cases = 0;
        for (int[] s : shortcuts) {
            for (int bits : quirks) {
                Container c = newContainer();
                File game = shape(c, s[0], 1, 1);
                same("lifted BeamNG " + PROGRAMS[s[0]] + " env=" + s[1] + " bits=" + bits, c,
                        command(PROGRAMS[s[0]], list("SKY_PIN=auto"), list("-nosteam")), sessionEnv(s[1]), bits, game);
                cases++;
            }
        }
        assertTrue(cases >= 56);
    }

    @Test
    public void returningNullAndFailingAlike() throws Exception {
        Container ok = newContainer();
        shape(ok, 3, 0, 0);
        File game = new File(ok.getLinuxHomeDir(), "games");
        List<String> env = list("HOME=/root");
        same("missing program", ok, command("/root/games/x/none", list(), list()), env, LOGS_DIR, game);
        elf(new File(ok.getLinuxHomeDir(), "games/x/x86app"), 62);
        same("x86-64 program", ok, command("/root/games/x/x86app", list(), list()), env, 0, game);
        touch(new File(ok.getLinuxHomeDir(), "games/x/glibc"), "not an ELF");
        same("not an ELF file", ok, command("/root/games/x/glibc", list(), list()), env, 0, game);
        bionicElf(new File(ok.getLinuxHomeDir(), "games/x/glibc-arm"), "/lib/ld-linux-aarch64.so.1");
        same("AArch64 glibc program", ok, command("/root/games/x/glibc-arm", list(), list()), env, 0, game);
        same("no bannerlator-run", ok, new String[]{"/bin/true"}, env, 0, game);
        same("not enough fields", ok, new String[]{"bannerlator-run", "/root/games/lifted/app"}, env, 0, game);
        same("count not a number", ok, new String[]{"bannerlator-run", "/root/games/lifted/app", "", "x", "0"}, env, 0, game);
        same("wrapper count not a number", ok, new String[]{"bannerlator-run", "/root/games/lifted/app", "", "0", "y"}, env, 0, game);
        same("counts exceed the command", ok, new String[]{"bannerlator-run", "/root/games/lifted/app", "", "3", "2", "A=b"}, env, 0, game);
        same("negative variable count", ok, new String[]{"bannerlator-run", "/root/games/lifted/app", "", "-1", "0", "-arg"}, env, LOGS_DIR, game);
        same("wrappers skipped", ok, new String[]{"bannerlator-run", "/root/games/lifted/app", "", "1", "2", "A=b", "w1", "w2", "-arg"}, env, LOGS_DIR, game);
        same("ok", ok, command("/root/games/lifted/app", list(), list("-x")), env, LOGS_DIR, game);
    }

    /** `active`: false after a build that returned null, true after a launch was built, false again at the next build that returns null. */
    @Test
    public void theActiveFlagFollowsTheBuilds() throws Exception {
        Container c = newContainer();
        shape(c, 3, 0, 0);
        List<String> env = list("HOME=/root");
        assertFalse(LinuxLiftedBionicSession.enabled(c));
        new File(external, "Winlator/logs").mkdirs();
        LinuxSession.Launch launch = LinuxLiftedBionicDirect.build(context, imageFs, c, command("/root/games/lifted/app", list(), list()), env, c.getLinuxHomeDir());
        assertTrue(launch != null && LinuxLiftedBionicSession.enabled(c));
        assertTrue(OldLiftedBionicSessionOracle.build(context, imageFs, c, command("/root/games/lifted/app", list(), list()), env, c.getLinuxHomeDir()) != null);
        assertTrue(OldLiftedBionicSessionOracle.enabled(c));
        assertTrue(LinuxLiftedBionicDirect.build(context, imageFs, c, new String[]{"/bin/true"}, env, c.getLinuxHomeDir()) == null);
        assertFalse(LinuxLiftedBionicSession.enabled(c));
        assertTrue(OldLiftedBionicSessionOracle.build(context, imageFs, c, new String[]{"/bin/true"}, env, c.getLinuxHomeDir()) == null);
        assertFalse(OldLiftedBionicSessionOracle.enabled(c));
    }

    /** KNOWN DIFFERENCE (dev-only file, same as in L4): an empty name after trimming in Winlator/linux-bionic.env. */
    @Test
    public void emptyDebugKeyIsTheOneKnownDifference() throws Exception {
        Container c = newContainer();
        shape(c, 3, 0, 0);
        touch(new File(external, "Winlator/linux-bionic.env"), "  =x\nBOX64_LOG=1\n");
        String[] cmd = command("/root/games/lifted/app", list(), list());
        String old = describe(() -> OldLiftedBionicSessionOracle.build(context, imageFs, c, cmd, list("HOME=/root"), c.getLinuxHomeDir()));
        String now = describe(() -> LinuxLiftedBionicDirect.build(context, imageFs, c, cmd, list("HOME=/root"), c.getLinuxHomeDir()));
        assertTrue(old, old.startsWith("OK") && old.contains("env =x\n"));
        assertEquals("THROWS java.lang.IllegalArgumentException: invalid variable name ''", now);
        OracleSupport.delete(new File(external, "Winlator/linux-bionic.env"));
    }
}
