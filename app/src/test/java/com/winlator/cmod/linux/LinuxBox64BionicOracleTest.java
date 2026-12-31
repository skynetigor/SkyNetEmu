package com.winlator.cmod.linux;

import static com.winlator.cmod.linux.OracleSupport.command;
import static com.winlator.cmod.linux.OracleSupport.describe;
import static com.winlator.cmod.linux.OracleSupport.elf;
import static com.winlator.cmod.linux.OracleSupport.list;
import static com.winlator.cmod.linux.OracleSupport.touch;
import static com.winlator.cmod.testing.Fixtures.container;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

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
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.List;
import java.util.Map;

/**
 * TEMPORARY (delete at the end of phase 2, with {@link OldBox64BionicSessionOracle}): proves that the planned L4 launch
 * (LinuxBox64BionicDirect: edge, Box64BionicPlanner, PlanExecutor) is identical to the old LinuxBionicSession.build. For every input of a
 * grid both run on the same seeded device (the app's files folder, the shared storage and the container's home under Robolectric, the real
 * shipped assets) and must give the same Launch (argv, environment array in order, working directory, mode), leave the same files (every
 * file's content, every link's target, every folder), leave the same frame generation state, or return null / fail alike.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class, shadows = {ShadowProcessHelper.class, ShadowOsSymlink.class})
public class LinuxBox64BionicOracleTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private Context context;
    private File files;
    private File external;
    private ImageFs imageFs;
    private int containers;
    private File rootfs;
    private static final String LIBS = "usr/lib/x86_64-linux-gnu";
    private static final String[] CEF = {"icudtl.dat", "resources.pak", "chrome_100_percent.pak", "chrome_200_percent.pak", "snapshot_blob.bin", "v8_context_snapshot.bin"};

    @Before
    public void seedDevice() throws Exception {
        context = ApplicationProvider.getApplicationContext();
        files = context.getFilesDir();
        external = OracleSupport.externalWinlator().getParentFile();
        imageFs = ImageFs.find(context);
        touch(new File(imageFs.getLibDir(), "libvulkan_wrapper.so"), "wrapper");
        touch(new File(imageFs.getRootDir(), com.winlator.cmod.core.GraphicsRuntime.MARKER), "installed");
        rootfs = new File(LinuxRootfs.baseDir(context), "rootfs-a");
        touch(new File(rootfs, LinuxRuntime.INFO_FILE), "{\"name\":\"a\"}");
        for (String lib : new String[]{"libc.so.6", "libz.so.1", "libfoo.so", "libGL.so.1", "libEGL.so.1", "libOpenGL.so.0", "libgallium-23.so", "libLLVM-15.so",
                "libdrm.so.2", "libvulkan.so.1", "libglapi.so.0", "libgtk-3.so.0", "libglib-2.0.so.0"})
            touch(new File(rootfs, LIBS + "/" + lib), lib);
        touch(new File(rootfs, LIBS + "/alsa-lib/libasound_module_pcm_pulse.so"), "p");
        touch(new File(rootfs, LIBS + "/alsa-lib/libasound_module_ctl_pulse.so"), "c");
        Container c = newContainer();
        elf(new File(c.getLinuxHomeDir(), "warm/prog"), 62);
        OldBox64BionicSessionOracle.build(context, imageFs, c, command("/root/warm/prog", list(), list()), list("HOME=/root"), c.getLinuxHomeDir());
        wipe();
    }

    @After
    public void restore() {
        LsfgManager.endSession();
        LsfgManager.setPresentCadenceListener(null);
        delete(LsfgManager.getDllFile(context));
    }

    private static void delete(File f) {
        try { OracleSupport.delete(f); } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private Container newContainer() throws Exception {
        Container c = container(new File(tmp.getRoot(), "c" + (++containers)), containers, true);
        c.putExtra("linuxEmulator", "box64");
        c.putExtra("linuxRootfsId", "rootfs-a");
        c.putExtra("linuxBionic", "1");
        c.putExtra("linuxNoProot", "1");
        return c;
    }

    /** What the builders may write, removed between the two runs and before the case (the staged binaries stay). */
    private void wipe() {
        File bionic = new File(files, "linux-bionic");
        for (String name : new String[]{"nogl", "dynacache", "x86libs", "alsa-pulse.conf", "wrapper_icd.json", "platform-tls"}) delete(new File(bionic, name));
        delete(new File(files, "linux-gpu-memory"));
        File logs = new File(external, "Winlator/logs");
        File[] dumps = logs.listFiles();
        if (dumps != null) for (File f : dumps) delete(f);
        delete(new File(external, "Winlator/linux-bionic.env"));
        delete(new File(external, "Winlator/box64-bionic-override"));
        delete(logs);
    }

    /** The device quirks of a case (bits), applied before each run. */
    private static final int LOGS_DIR = 1, NOGL_EXISTING = 2, TLS_BLOCKED = 4, ALSA_BLOCKED = 8, X86_PREBUILT = 16, DEBUG_ENV = 32, OVERRIDE_BOX64 = 64;

    private static final String DEBUG_TEXT = "# comment\nBOX64_LOG=1\nSKY_BIONIC_PIPE=grep -B3 foo\n  KEY2 =  v 2 \nbadline\nLD_PRELOAD=/x.so\nBOX64_NOBANNER=0\n=novalue\n#SKIPPED=1\n";

    private void prepare(int bits, File gameDir) throws Exception {
        wipe();
        File bionic = new File(files, "linux-bionic");
        if ((bits & LOGS_DIR) != 0) new File(external, "Winlator/logs").mkdirs();
        if ((bits & NOGL_EXISTING) != 0) {
            touch(new File(bionic, "nogl/libGL.so.1"), "real");
            Files.createSymbolicLink(new File(bionic, "nogl/libEGL.so.1").toPath(), new File(bionic, "nogl/missing-target").toPath());
        }
        if ((bits & TLS_BLOCKED) != 0) touch(new File(bionic, "platform-tls"), "a file where the folder should be");
        if ((bits & ALSA_BLOCKED) != 0) new File(bionic, "alsa-pulse.conf").mkdirs();
        if ((bits & X86_PREBUILT) != 0) {
            // an earlier run of the old builder made the folder of links and its marker; a sentinel shows whether it is rebuilt
            File libs = new File(rootfs, LIBS);
            File out = new File(bionic, "x86libs");
            out.mkdirs();
            String[] skip = {"libGL", "libEGL", "libOpenGL", "libgallium", "libLLVM", "libdrm", "libvulkan", "libglapi"};
            File[] list = libs.listFiles();
            touch(new File(out, ".done-" + list.length + "-" + libs.lastModified() + "-" + String.join(",", skip).hashCode()), "");
            touch(new File(out, "sentinel"), "kept");
        }
        if ((bits & DEBUG_ENV) != 0) touch(new File(external, "Winlator/linux-bionic.env"), DEBUG_TEXT);
        if ((bits & OVERRIDE_BOX64) != 0) { File over = new File(external, "Winlator/box64-bionic-override"); touch(over, "override box64"); over.setLastModified(1_700_000_000_000L); }
        if (gameDir != null) for (String name : CEF) {
            File link = new File(gameDir, name);
            if (Files.isSymbolicLink(link.toPath())) link.delete();
        }
    }

    private int compared, nulls, failures;

    private void same(String name, Container c, String[] command, List<String> env, int bits) throws Exception {
        File program = programFolderOf(c, command);
        File gameDir = program == null ? null : program.getParentFile();
        File[] roots = {files, external, c.getRootDir()};
        prepare(bits, gameDir);
        OracleSupport.resetLsfgState();
        org.robolectric.shadows.ShadowLog.clear();
        String before = describe(() -> OldBox64BionicSessionOracle.build(context, imageFs, c, command, env, c.getLinuxHomeDir())) + "\n" + OracleSupport.lsfgState() + "\n" + OracleSupport.diagnostics();
        Map<String, String> oldTree = OracleSupport.tree(roots);
        prepare(bits, gameDir);
        OracleSupport.resetLsfgState();
        org.robolectric.shadows.ShadowLog.clear();
        String after = describe(() -> LinuxBox64BionicDirect.build(context, imageFs, c, command, env, c.getLinuxHomeDir())) + "\n" + OracleSupport.lsfgState() + "\n" + OracleSupport.diagnostics();
        Map<String, String> newTree = OracleSupport.tree(roots);
        prepare(0, gameDir);
        assertEquals(name + ": launch", before, after);
        OracleSupport.assertSameTree(name, oldTree, newTree);
        compared++;
        if (before.startsWith("NULL")) nulls++;
        if (before.startsWith("THROWS")) failures++;
    }

    /** The program's folder on the host (for the links the builder makes there), or null. */
    private File programFolderOf(Container c, String[] command) {
        int at = list(command).indexOf("bannerlator-run");
        if (at < 0 || at + 1 >= command.length || !command[at + 1].startsWith("/root/")) return null;
        File p = new File(c.getLinuxHomeDir(), command[at + 1].substring(6));
        return p.getParentFile() == null ? null : p;
    }

    // ---- the grid ---------------------------------------------------------------------------------------------------------

    private static final String[] PROGRAMS = {
            "/root/games/other/app",
            "/root/games/BeamNG.drive-0.34/BinLinux/BeamNG.drive.x64",   // BeamNG 0.34 Linux through Box64
            "/root/games/cefgame/bin/game",                                // an embedded Chromium: libcef.so and the .pak files beside it
            "/root/games/cefgame2/bin/game"};                              // the same with some resources missing and some already linked above

    private Container shape(int program, int gpu, int lsfg) throws Exception {
        Container c = newContainer();
        File home = c.getLinuxHomeDir();
        elf(new File(home, PROGRAMS[program].substring(6)), 62);
        File dir = new File(home, PROGRAMS[program].substring(6)).getParentFile();
        if (program >= 2) {
            touch(new File(dir, "libcef.so"), "cef");
            for (int i = 0; i < CEF.length; i++) if (program == 2 || i % 2 == 0) touch(new File(dir, CEF[i]), CEF[i]);
            if (program == 3) touch(new File(dir.getParentFile(), CEF[0]), "already there");
        }
        if (gpu == 1) c.putExtra(LinuxGpuMemory.EXTRA, "4096");
        File dll = LsfgManager.getDllFile(context);
        if (lsfg == 1 || lsfg == 2) touch(dll, "MZ"); else delete(dll);
        if (lsfg == 1) c.putExtra(LsfgManager.EXTRA_MULTIPLIER, "2");
        if (lsfg == 2) { c.putExtra(LsfgManager.EXTRA_MULTIPLIER, "3"); c.putExtra(LsfgManager.EXTRA_LAYER, "0"); c.putExtra(LsfgManager.EXTRA_FLOW_SCALE, "0.5"); }
        if (lsfg == 3) c.putExtra(LsfgManager.EXTRA_MULTIPLIER, "4");
        return c;
    }

    private static List<String> sessionEnv(int variant) {
        List<String> env = list("HOME=/root", "DISPLAY=:0", "PATH=/usr/bin:/bin", "LANG=C.UTF-8", "LD_LIBRARY_PATH=/root/lib:/usr/lib");
        switch (variant) {
            case 1: env.addAll(list("BOX64_LD_LIBRARY_PATH=/root/lib64:/usr/lib/x86", "BOX64_LD_PRELOAD=::/s/libskyshim_x64.so::/s/b.so:", "BOX64_DYNAREC_BIGBLOCK=2")); break;
            case 2: env.addAll(list("SKY_UP=1", "SKY_PATHMAP_TMP=/tmp/x", "SKY_FEX_THUNKS=1", "SKY_ROOT=/r", "SKY_X86_EMULATOR=box64", "SKY_SELF=/self", "SKY_LOADER=l",
                    "SKY_LIBPATH=p", "SKY_X86_32_EMULATOR=fex", "SKY_PATHMAP=a", "SKY_CUSTOM=/root/x")); break;
            case 3: env.addAll(list("TZ=UTC", "SDL_VIDEODRIVER=x11", "GDK_BACKEND=x11", "QT_QPA_PLATFORM=xcb", "TU_DEBUG=noconform", "MESA_GLTHREAD=true", "tu_x=1",
                    "FEX_TSO=1", "NOEQUALS", "=lead", "BOX64_LD_PRELOAD=/only/one.so", "EMPTY=", "A=b=c")); break;
            case 4: env.addAll(list("BOX64_LD_LIBRARY_PATH=/first", "BOX64_LD_LIBRARY_PATH=/root/second", "BOX64_LD_PRELOAD=", "BOX64_LD_LIBRARY_PATH=", "BOX64_LOG=1")); break;
            case 5: env.addAll(list("BOX64_DYNAREC_SAFEFLAGS=1", "BOX64_MAXCPU=8", "BOX64_DYNAREC_BIGBLOCK=3", "BOX64_DYNAREC_STRONGMEM=1", "BOX64_LD_LIBRARY_PATH=/root/games/BeamNG.drive-0.34/BinLinux",
                    "BOX64_LD_PRELOAD=/files/linux-shim/libskyshim_x64.so", "TU_DEBUG=noconform", "MESA_VK_WSI_PRESENT_MODE=mailbox", "SDL_JOYSTICK_DEVICE=/dev/input/event0")); break;
            default: break;
        }
        return env;
    }

    @Test
    public void gridOfShapes() throws Exception {
        int[] devices = {0, LOGS_DIR, LOGS_DIR | NOGL_EXISTING, LOGS_DIR | DEBUG_ENV, TLS_BLOCKED | LOGS_DIR, ALSA_BLOCKED, LOGS_DIR | X86_PREBUILT, DEBUG_ENV,
                LOGS_DIR | NOGL_EXISTING | X86_PREBUILT | DEBUG_ENV, LOGS_DIR | OVERRIDE_BOX64, TLS_BLOCKED | ALSA_BLOCKED | LOGS_DIR | NOGL_EXISTING, LOGS_DIR | X86_PREBUILT | TLS_BLOCKED};
        int[] rootfsModes = {0, 0, 1, 2};   // normal, normal, ALSA plugin missing, no root filesystem
        int counter = 0;
        for (int program = 0; program < PROGRAMS.length; program++) {
            for (int gpu = 0; gpu < 2; gpu++) {
                for (int lsfg = 0; lsfg < 4; lsfg++) {
                    for (int v = 0; v < 6; v++) {
                        int bits = devices[counter % devices.length];
                        int mode = rootfsModes[(counter / devices.length) % rootfsModes.length];
                        counter++;
                        Container c = shape(program, gpu, lsfg);
                        List<String> variables = (v % 2 == 0) ? list() : list("BOX64_NOBANNER=0", "LD_LIBRARY_PATH=/root/cmd", "HOME=/root/h", "SKY_X=/root/y", "BADENTRY", "=x");
                        List<String> arguments = (v % 3 == 0) ? list() : list("-novid", "/root/save", "--x=/root/y");
                        String name = PROGRAMS[program] + " gpu=" + gpu + " lsfg=" + lsfg + " env=" + v + " bits=" + bits + " rootfs=" + mode;
                        File moved = null;
                        File alsaCtl = new File(rootfs, LIBS + "/alsa-lib/libasound_module_ctl_pulse.so");
                        if (mode == 1) java.nio.file.Files.move(alsaCtl.toPath(), new File(alsaCtl.getPath() + ".keep").toPath());
                        if (mode == 2) { moved = new File(tmp.getRoot(), "rootfs-away"); java.nio.file.Files.move(rootfs.toPath(), moved.toPath()); }
                        try {
                            same(name, c, command(PROGRAMS[program], variables, arguments), sessionEnv(v), mode == 2 ? bits & ~X86_PREBUILT : bits);
                        } finally {
                            if (mode == 1) java.nio.file.Files.move(new File(alsaCtl.getPath() + ".keep").toPath(), alsaCtl.toPath());
                            if (mode == 2) java.nio.file.Files.move(moved.toPath(), rootfs.toPath());
                        }
                    }
                }
            }
        }
        System.out.println("oracle L4 grid: " + compared + " cases, " + nulls + " returning null, " + failures + " failing alike");
        assertTrue(compared >= 190);
    }

    /** Every device quirk on its own and in all pairs, on the BeamNG 0.34 shape (the real-world case). */
    @Test
    public void deviceQuirksOnBeamNg034() throws Exception {
        int[] singles = {LOGS_DIR, NOGL_EXISTING, TLS_BLOCKED, ALSA_BLOCKED, X86_PREBUILT, DEBUG_ENV, OVERRIDE_BOX64};
        int cases = 0;
        for (int a = 0; a < singles.length; a++) {
            for (int b = a; b < singles.length; b++) {
                Container c = shape(1, 1, 1);
                int bits = singles[a] | singles[b] | LOGS_DIR;
                same("BeamNG 0.34 quirks " + bits, c, command(PROGRAMS[1], list(), list("-nosteam", "-gfx", "vk")), sessionEnv(5), bits);
                cases++;
            }
        }
        assertTrue(cases >= 28);
    }

    @Test
    public void returningNullAndFailingAlike() throws Exception {
        Container ok = shape(0, 0, 0);
        String[] cmd = command(PROGRAMS[0], list(), list());
        List<String> env = list("HOME=/root");
        same("missing program", ok, command("/root/games/x/none", list(), list()), env, LOGS_DIR);
        Container arm = newContainer();
        elf(new File(arm.getLinuxHomeDir(), "games/x/app"), 183);
        same("aarch64 program", arm, command("/root/games/x/app", list(), list()), env, 0);
        elf(new File(arm.getLinuxHomeDir(), "games/x/app32"), 3);
        same("32-bit program", arm, command("/root/games/x/app32", list(), list()), env, 0);
        same("no bannerlator-run", ok, new String[]{"/bin/true"}, env, 0);
        same("not enough fields", ok, new String[]{"bannerlator-run", "/root/games/other/app"}, env, 0);
        same("count not a number", ok, new String[]{"bannerlator-run", "/root/games/other/app", "", "x", "0"}, env, 0);
        same("wrapper count not a number", ok, new String[]{"bannerlator-run", "/root/games/other/app", "", "0", "y"}, env, 0);
        same("counts exceed the command", ok, new String[]{"bannerlator-run", "/root/games/other/app", "", "3", "2", "A=b"}, env, 0);
        same("wrappers skipped", ok, new String[]{"bannerlator-run", "/root/games/other/app", "", "1", "2", "A=b", "w1", "w2", "-arg"}, env, LOGS_DIR);
        same("negative counts", ok, new String[]{"bannerlator-run", "/root/games/other/app", "", "-1", "0", "-arg"}, env, 0);
        same("last bannerlator-run wins", ok, new String[]{"bannerlator-run", "/root/games/x/none", "", "0", "0", "bannerlator-run", "/root/games/other/app", "", "0", "0"}, env, 0);
        same("ok again", ok, cmd, env, LOGS_DIR);
    }

    /**
     * KNOWN DIFFERENCE (documented, dev-only file): a line of Winlator/linux-bionic.env whose name is empty after trimming (" =x") made the old
     * builder store an entry "=x"; the launch plan cannot hold an empty name and throws IllegalArgumentException, as in the L5 slice.
     */
    @Test
    public void emptyDebugKeyIsTheOneKnownDifference() throws Exception {
        Container c = shape(0, 0, 0);
        touch(new File(external, "Winlator/linux-bionic.env"), "  =x\nBOX64_LOG=1\n");
        String[] cmd = command(PROGRAMS[0], list(), list());
        String old = describe(() -> OldBox64BionicSessionOracle.build(context, imageFs, c, cmd, list("HOME=/root"), c.getLinuxHomeDir()));
        String now = describe(() -> LinuxBox64BionicDirect.build(context, imageFs, c, cmd, list("HOME=/root"), c.getLinuxHomeDir()));
        assertTrue(old, old.startsWith("OK") && old.contains("env =x\n"));
        assertEquals("THROWS java.lang.IllegalArgumentException: invalid variable name ''", now);
        delete(new File(external, "Winlator/linux-bionic.env"));
    }

    /** A mutation guard of the harness itself: the comparison really sees an environment difference. */
    @Test
    public void theComparisonSeesADifference() throws Exception {
        Container c = shape(0, 0, 0);
        String[] cmd = command(PROGRAMS[0], list(), list());
        String a = describe(() -> OldBox64BionicSessionOracle.build(context, imageFs, c, cmd, list("HOME=/root"), c.getLinuxHomeDir()));
        String b = describe(() -> OldBox64BionicSessionOracle.build(context, imageFs, c, cmd, list("HOME=/root", "BOX64_X=1"), c.getLinuxHomeDir()));
        if (a.equals(b)) fail("two different sessions gave the same launch text");
    }
}
