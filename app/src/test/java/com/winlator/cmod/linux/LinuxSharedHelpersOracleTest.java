package com.winlator.cmod.linux;

import static com.winlator.cmod.linux.OracleSupport.delete;
import static com.winlator.cmod.linux.OracleSupport.touch;
import static com.winlator.cmod.testing.Fixtures.container;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.winlator.cmod.container.Container;
import com.winlator.cmod.core.EnvVars;
import com.winlator.cmod.lsfg.LsfgManager;
import com.winlator.cmod.xenvironment.ImageFs;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * TEMPORARY (delete at the end of phase 2, with the Old*Oracle copies): proves that the three shared helpers the Android-libc builders use,
 * now split into pure planning and an edge, behave as they did. For every input of a grid the old copy (from branch 0.3) and the production
 * code run on the same seeded device; they must leave the same environment (every entry in order), the same files and, for frame generation,
 * the same process-wide state, or fail with the same exception class and message.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class, shadows = {ShadowProcessHelper.class})
public class LinuxSharedHelpersOracleTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private Context context;
    private File files;
    private ImageFs imageFs;
    private int containers;

    @Before
    public void seedDevice() throws Exception {
        context = ApplicationProvider.getApplicationContext();
        files = context.getFilesDir();
        imageFs = ImageFs.find(context);
        touch(new File(imageFs.getLibDir(), "libvulkan_wrapper.so"), "wrapper");   // the graphics runtime is "installed"
        touch(new File(imageFs.getRootDir(), com.winlator.cmod.core.GraphicsRuntime.MARKER), "installed");
        // one warm-up stages the app's own binaries for both runs
        OldLinuxGpuMemoryOracle.prepare(context, newContainer(), new LinkedHashMap<>(), true, true);
    }

    private Container newContainer() throws Exception {
        Container c = container(new File(tmp.getRoot(), "c" + (++containers)), containers, true);
        new File(c.getLinuxHomeDir(), ".config").mkdirs();
        return c;
    }

    private static String describe(java.util.concurrent.Callable<String> run) {
        try { return run.call(); } catch (Throwable t) { return "THROWS " + t.getClass().getName() + ": " + t.getMessage(); }
    }

    // ---- nativeEnvironment ----------------------------------------------------------------------------------------------

    private void wipeEnvironment() throws Exception {
        delete(new File(files, "linux-bionic/wrapper_icd.json"));
    }

    private void sameEnvironment(String name, Container c) throws Exception {
        wipeEnvironment();
        String before = describe(() -> String.join("\n", OldBox64BionicSessionOracle.nativeEnvironment(context, imageFs, c, c.getLinuxHomeDir()).toStringArray()));
        Map<String, String> oldTree = OracleSupport.tree(files);
        wipeEnvironment();
        String after = describe(() -> String.join("\n", LinuxBionicSession.nativeEnvironment(context, imageFs, c, c.getLinuxHomeDir()).toStringArray()));
        Map<String, String> newTree = OracleSupport.tree(files);
        assertEquals(name + ": environment", before, after);
        assertEquals(name + ": files", oldTree, newTree);
        assertTrue(name, before.contains("HOME="));
        compared++;
    }

    private int compared;

    @Test
    public void nativeEnvironmentGrid() throws Exception {
        String[] configs = {
                "", "version=System", "version=;resourceType=gpu", "vulkanVersion=1.3;version=turnip-a;presentMode=fifo;resourceType=cpu;disablePresentWait=1;bcnEmulation=none",
                "version=turnip-b;bcnEmulation=partial;presentMode=", "version=turnip-missing;bcnEmulation=full", "version=turnip-nolib;bcnEmulation=auto;disablePresentWait=",
                "bcnEmulation=zzz;resourceType=;presentMode=mailbox", "version=turnip-a", "x;y=z;;version=turnip-b"};
        // two installed drivers: one with a library name, one whose meta.json has none
        File drivers = new File(files, "contents/adrenotools");
        touch(new File(drivers, "turnip-a/meta.json"), "{\"libraryName\":\"libvulkan_freedreno.so\"}");
        touch(new File(drivers, "turnip-b/meta.json"), "{\"libraryName\":\"libvulkan_turnip.so\"}");
        touch(new File(drivers, "turnip-nolib/meta.json"), "{\"name\":\"x\"}");
        File sysv = new File(imageFs.getLibDir(), "libandroid-sysvshm.so");
        File qgl = new File(com.winlator.cmod.SettingsFragment.DEFAULT_WINLATOR_PATH, "qgl_config.txt");
        for (String config : configs) {
            for (int sysvPresent = 0; sysvPresent < 2; sysvPresent++) {
                for (int qglPresent = 0; qglPresent < 2; qglPresent++) {
                    if (sysvPresent == 1) touch(sysv, "s"); else delete(sysv);
                    if (qglPresent == 1) touch(qgl, "q"); else delete(qgl);
                    Container c = newContainer();
                    c.setGraphicsDriverConfig(config);
                    sameEnvironment("config=[" + config + "] sysv=" + sysvPresent + " qgl=" + qglPresent, c);
                }
            }
        }
        delete(qgl);
        delete(sysv);
        System.out.println("oracle nativeEnvironment: " + compared + " cases");
        assertTrue(compared >= 40);
    }

    // ---- LinuxGpuMemory.prepare ---------------------------------------------------------------------------------------

    private void emulator(String id, boolean withThunks) throws Exception {
        File dir = new File(LinuxEmulator.baseDir(context), id);
        touch(new File(dir, "bin/FEX"), "fex");
        touch(new File(dir, LinuxRuntime.INFO_FILE), "{\"name\":\"" + id + "\",\"emulator\":\"fex\"}");
        if (withThunks) {
            touch(new File(dir, "share/fex-emu/ThunksDB.json"), "{}");
            new File(dir, "lib/fex-emu/HostThunks").mkdirs();
            new File(dir, "share/fex-emu/GuestThunks").mkdirs();
        }
    }

    private void wipeGpu() throws Exception { delete(new File(files, "linux-gpu-memory")); }

    private String run(boolean old, Container c, Map<String, String> env, boolean bionic, boolean activate, int machine) {
        Map<String, String> work = new LinkedHashMap<>(env);
        return describe(() -> {
            if (old) OldLinuxGpuMemoryOracle.prepare(context, c, work, bionic, activate, machine);
            else LinuxGpuMemory.prepare(context, c, work, bionic, activate, machine);
            StringBuilder s = new StringBuilder("OK\n");
            work.forEach((k, v) -> s.append(k).append('=').append(v).append('\n'));
            return s.toString();
        });
    }

    @Test
    public void gpuMemoryPrepareGrid() throws Exception {
        emulator("fex-thunks", true);
        emulator("fex-plain", false);
        String root = new File(files, "linux-gpu-memory").getAbsolutePath();
        List<Map<String, String>> envs = new ArrayList<>();
        envs.add(new LinkedHashMap<>());
        envs.add(new LinkedHashMap<>(Map.of("VK_LAYER_PATH", "/a:" + root + "/old:/b", "VK_INSTANCE_LAYERS", "VK_LAYER_X:VK_LAYER_SKYNET_gpu_memory")));
        envs.add(new LinkedHashMap<>(Map.of("VK_ADD_LAYER_PATH", root + "/x", "VK_LAYER_PATH", root + "/y", "SKY_FEX_GL32", "1")));
        envs.add(new LinkedHashMap<>(Map.of("VK_ADD_LAYER_PATH", "", "VK_INSTANCE_LAYERS", "", "SKY_FEX_GL32", "0", "OTHER", "1")));
        String[] budgets = {"", "512", "4096", "999", "16384", "0"};
        String[][] emulators = {{"fex", "fex-thunks"}, {"fex", "fex-plain"}, {"none", ""}, {"fex", "fex-gone"}};
        int[] machines = {0, 183, 3, 62};
        int cases = 0;
        for (String[] emulator : emulators) {
            for (String budget : budgets) {
                for (int e = 0; e < envs.size(); e++) {
                    for (int mode = 0; mode < 4; mode++) {
                        boolean bionic = (mode & 1) == 0, activate = (mode & 2) == 0;
                        for (int machine : machines) {
                            Container c = newContainer();
                            c.putExtra("linuxEmulator", emulator[0]);
                            c.putExtra("linuxEmulatorId", emulator[1]);
                            if (!budget.isEmpty()) c.putExtra(LinuxGpuMemory.EXTRA, budget);
                            String name = Arrays.toString(emulator) + " budget=" + budget + " env=" + e + " bionic=" + bionic + " activate=" + activate + " machine=" + machine;
                            wipeGpu();
                            String before = run(true, c, envs.get(e), bionic, activate, machine);
                            Map<String, String> oldTree = OracleSupport.tree(files);
                            wipeGpu();
                            String after = run(false, c, envs.get(e), bionic, activate, machine);
                            Map<String, String> newTree = OracleSupport.tree(files);
                            wipeGpu();
                            assertEquals(name + ": env", before, after);
                            assertEquals(name + ": files", oldTree, newTree);
                            cases++;
                        }
                    }
                }
            }
        }
        System.out.println("oracle LinuxGpuMemory.prepare: " + cases + " cases");
        assertTrue(cases > 1000);
    }

    // ---- LsfgManager host renderer ----------------------------------------------------------------------------------

    private String lsfgRun(boolean old, Container c, boolean armedState) throws Exception {
        OracleSupport.resetLsfgState();
        File vsync = new File(c.getLinuxHomeDir(), ".config/lsfg-vk/vsync.txt");
        touch(vsync, "stale");
        String result;
        try {
            boolean r;
            if (old) r = OldLsfgHostRendererOracle.useHostRendererAndPrepare(context, c);
            else {
                LsfgManager.useHostRenderer(true);
                r = LsfgManager.prepareLaunch(context, imageFs, c, new EnvVars());
            }
            result = "returns " + r;
        } catch (Throwable t) { result = "THROWS " + t.getClass().getName() + ": " + t.getMessage(); }
        File config = new File(c.getLinuxHomeDir(), ".config/lsfg-vk/conf.toml");
        String text = config.isFile() ? new String(java.nio.file.Files.readAllBytes(config.toPath()), java.nio.charset.StandardCharsets.UTF_8) : "<none>";
        return result + "\n" + OracleSupport.lsfgState() + "\nvsync=" + vsync.exists() + "\n" + text;
    }

    @Test
    public void lsfgHostRendererGrid() throws Exception {
        File dll = LsfgManager.getDllFile(context);
        String[] multipliers = {null, "0", "2", "3", "4", "9", "x"};
        String[] layers = {null, "0", "1"};
        String[] flows = {null, "0.5", "0.1", "2", "bad"};
        String[] performance = {null, "1", "0"};
        String[] present = {null, "fifo", "mailbox", "weird"};
        int cases = 0, armed = 0;
        try {
            for (int dllPresent = 0; dllPresent < 2; dllPresent++) {
                if (dllPresent == 1) touch(dll, "MZ-dll"); else delete(dll);
                for (String multiplier : multipliers) for (String layer : layers) {
                    for (int v = 0; v < flows.length; v++) {
                        Container c = newContainer();
                        if (multiplier != null) c.putExtra(LsfgManager.EXTRA_MULTIPLIER, multiplier);
                        if (layer != null) c.putExtra(LsfgManager.EXTRA_LAYER, layer);
                        if (flows[v] != null) c.putExtra(LsfgManager.EXTRA_FLOW_SCALE, flows[v]);
                        if (performance[v % performance.length] != null) c.putExtra(LsfgManager.EXTRA_PERFORMANCE_MODE, performance[v % performance.length]);
                        if (present[v % present.length] != null) c.putExtra(LsfgManager.EXTRA_PRESENT_MODE, present[v % present.length]);
                        String name = "dll=" + dllPresent + " m=" + multiplier + " layer=" + layer + " flow=" + flows[v] + " v=" + v;
                        String before = lsfgRun(true, c, false);
                        File config = new File(c.getLinuxHomeDir(), ".config/lsfg-vk");
                        delete(config);
                        String after = lsfgRun(false, c, false);
                        assertEquals(name, before, after);
                        cases++;
                        if (before.startsWith("returns true")) armed++;
                    }
                }
            }
        } finally {
            delete(dll);
            LsfgManager.endSession();
            LsfgManager.setPresentCadenceListener(null);
        }
        System.out.println("oracle LsfgManager host renderer: " + cases + " cases, " + armed + " armed");
        assertTrue(cases > 200);
        assertTrue("armed cases must be covered", armed > 20);
    }
}
