package com.winlator.cmod.linux;

import static com.winlator.cmod.testing.Fixtures.container;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.os.Environment;

import androidx.test.core.app.ApplicationProvider;

import com.winlator.cmod.container.Container;
import com.winlator.cmod.xenvironment.ImageFs;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.stream.Stream;

/**
 * TEMPORARY (delete at the end of phase 2, with {@link OldFexBionicSessionOracle}): proves that the planned L5 launch
 * (LinuxFexBionicDirect: edge, LinuxFexBionicPlanner, PlanExecutor) is identical to the old builder. For every input of a grid
 * both run on the same seeded device (the app's files folder under Robolectric, the real shipped assets) and must give the same
 * Launch (argv, environment array in order, working directory, execution mode) and leave the same files (every file's content,
 * every link's target, every folder), or fail with the same exception class and message.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class, shadows = {ShadowProcessHelper.class})
public class LinuxFexBionicOracleTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private Context context;
    private File files;
    private ImageFs imageFs;
    private int containers;

    private static final String CONFIG_WITH_THUNKS = "{\n  \"Config\": {\n    \"RootFS\": \"x\",\n    \"Env\": [\"LD_PRELOAD=/a.so\"]\n  },\n"
            + "  \"ThunksDB\": { \"Vulkan\": 1, \"GL\": 0, \"drm\": 0, \"asound\": 0, \"WaylandClient\": 0, \"cuda\": 0 }\n}\n";
    private static final String CONFIG_NO_THUNKS = "{\n  \"Config\": {\n    \"RootFS\": \"x\"\n  }\n}\n";

    @Before
    public void seedDevice() throws Exception {
        context = ApplicationProvider.getApplicationContext();
        files = context.getFilesDir();
        imageFs = ImageFs.find(context);
        // the graphics runtime is "installed" (otherwise the old and the new path would both try to unpack tarballs)
        touch(new File(imageFs.getLibDir(), "libvulkan_wrapper.so"), "wrapper");
        touch(new File(imageFs.getRootDir(), com.winlator.cmod.core.GraphicsRuntime.MARKER), "installed");
        emulator("fex-2610", "bin/FEX", true);
        emulator("fex-2611", "bin/FEX", false);
        touch(new File(LinuxEmulator.baseDir(context), "fex-2611/bin/FEXServer"), "server2611");
        File rootfs = new File(LinuxRootfs.baseDir(context), "rootfs-a");
        touch(new File(rootfs, LinuxRuntime.INFO_FILE), "{\"name\":\"a\"}");
        new File(rootfs, "usr").mkdirs();
        File alsa = new File(rootfs, "usr/lib/x86_64-linux-gnu/alsa-lib");
        touch(new File(alsa, "libasound_module_pcm_pulse.so"), "p");
        touch(new File(alsa, "libasound_module_ctl_pulse.so"), "c");
        // one warm-up run stages the app's binaries (identical for both runs afterwards)
        Container c = newContainer("fex-2610", CONFIG_WITH_THUNKS);
        File program = elf(new File(c.getLinuxHomeDir(), "warm/prog"));
        OldFexBionicSessionOracle.buildDirect(context, imageFs, c, command("/root/warm/prog", list(), list()), list("HOME=/root"), c.getLinuxHomeDir());
        wipePlanOutputs();
        assertTrue(program.isFile());
    }

    private void emulator(String id, String binary, boolean thunks) throws Exception {
        File dir = new File(LinuxEmulator.baseDir(context), id);
        touch(new File(dir, binary), "fex-" + id);
        touch(new File(dir, LinuxRuntime.INFO_FILE), "{\"name\":\"" + id + "\",\"emulator\":\"fex\"}");
        if (thunks) {
            touch(new File(dir, "share/fex-emu/GuestThunks/libvulkan-guest.so"), "guest");
            touch(new File(dir, "share/fex-emu/ThunksDB.json"), "{\"db\":1}");
        }
    }

    private Container newContainer(String emulatorId, String config) throws Exception {
        Container c = container(new File(tmp.getRoot(), "c" + (++containers)), containers, true);
        c.putExtra("linuxEmulator", "fex");
        c.putExtra("linuxEmulatorId", emulatorId);
        c.putExtra("linuxRootfsId", "rootfs-a");
        c.putExtra("linuxBionic", "1");
        c.putExtra("linuxNoProot", "1");
        if (config != null) touch(new File(c.getLinuxHomeDir(), ".config/fex-emu/Config.json"), config);
        return c;
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------

    private static void touch(File file, String text) throws Exception {
        file.getParentFile().mkdirs();
        Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    private static File elf(File file) throws Exception { return elf(file, 62); }

    private static File elf(File file, int machine) throws Exception {
        ByteBuffer b = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN);
        b.put(0, (byte) 0x7f).put(1, (byte) 'E').put(2, (byte) 'L').put(3, (byte) 'F').put(4, (byte) 2);
        b.putShort(18, (short) machine);
        file.getParentFile().mkdirs();
        Files.write(file.toPath(), b.array());
        return file;
    }

    private static List<String> list(String... values) { return new ArrayList<>(Arrays.asList(values)); }

    /** The command LinuxSession.programCommand gives for a direct program: bannerlator-run, path, "", variables, wrappers, entries, arguments. */
    private static String[] command(String guestPath, List<String> variables, List<String> arguments) {
        List<String> c = list("/bin/bash", "-c", "x", "bannerlator-run", guestPath, "", String.valueOf(variables.size()), "0");
        c.addAll(variables);
        c.addAll(arguments);
        return c.toArray(new String[0]);
    }

    /** What the plan writes (and nothing the shared edge stages): removed between the two runs so each starts from the same device. */
    private void wipePlanOutputs() throws Exception {
        File fex = new File(files, "linux-fex-bionic");
        for (String name : new String[]{"tmp", "shm", "data", "config", "cache", "platform-tls"}) delete(new File(fex, name));
        File[] direct = fex.listFiles((dir, name) -> name.endsWith(".json") || name.equals("alsa-pulse.conf"));
        if (direct != null) for (File f : direct) f.delete();
        delete(new File(LinuxRootfs.baseDir(context), "rootfs-a/dev"));
    }

    private static void delete(File f) throws Exception {
        if (!Files.exists(f.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) return;
        if (Files.isDirectory(f.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) delete(k);
        }
        Files.delete(f.toPath());
    }

    /** Every folder, file (content digest, size only above 1 MB: those are the app's own staged binaries) and link under the files folder. */
    private Map<String, String> tree() throws Exception {
        Map<String, String> out = new TreeMap<>();
        try (Stream<Path> walk = Files.walk(files.toPath())) {
            for (Path p : (Iterable<Path>) walk::iterator) {
                String rel = files.toPath().relativize(p).toString();
                if (Files.isSymbolicLink(p)) out.put(rel, "L " + Files.readSymbolicLink(p));
                else if (Files.isDirectory(p)) out.put(rel, "D");
                else {
                    byte[] data = Files.readAllBytes(p);
                    String digest = data.length > (1 << 20) ? "size " + data.length : hex(MessageDigest.getInstance("SHA-1").digest(data));
                    out.put(rel, "F " + digest);
                }
            }
        }
        return out;
    }

    private static String hex(byte[] bytes) {
        StringBuilder s = new StringBuilder();
        for (byte b : bytes) s.append(String.format("%02x", b));
        return s.toString();
    }

    private static String describe(Callable<LinuxSession.Launch> run) {
        try {
            LinuxSession.Launch l = run.call();
            StringBuilder s = new StringBuilder("OK\nmode=" + l.executionMode + " box64=" + l.box64Build + "\nwd=" + l.workingDir + "\n");
            for (String a : l.argv) s.append("argv ").append(a).append('\n');
            for (String e : l.hostEnv) s.append("env ").append(e).append('\n');
            return s.toString();
        } catch (Throwable t) {
            return "THROWS " + t.getClass().getName() + ": " + t.getMessage();
        }
    }

    private int compared, failures;

    /** Runs the old builder, wipes its files, runs the new path, and compares the launch and the files. */
    private void same(String name, Container c, String[] command, List<String> env) throws Exception {
        wipePlanOutputs();
        String before = describe(() -> OldFexBionicSessionOracle.buildDirect(context, imageFs, c, command, env, c.getLinuxHomeDir()));
        Map<String, String> oldTree = tree();
        wipePlanOutputs();
        String after = describe(() -> LinuxFexBionicDirect.build(context, imageFs, c, command, env, c.getLinuxHomeDir()));
        Map<String, String> newTree = tree();
        wipePlanOutputs();
        assertEquals(name + ": launch", before, after);
        if (before.startsWith("OK")) {
            assertEquals(name + ": files", oldTree, newTree);
            assertTrue(name + ": the plan wrote its config", newTree.keySet().stream().anyMatch(k -> k.endsWith("Direct.json")));
        }
        compared++;
        if (before.startsWith("THROWS")) failures++;
    }

    // ---- the grid ---------------------------------------------------------------------------------------------------------

    private static final String[] PRESETS = {"", "PERFORMANCE", "COMPATIBILITY", "STABILITY", "EXTREME"};

    private List<String> sessionEnv(Container c, String preset, boolean extras) {
        List<String> env = list("HOME=/root", "DISPLAY=:0", "PATH=/usr/bin:/bin", "LANG=C.UTF-8", "LD_LIBRARY_PATH=/root/lib:/usr/lib",
                "MESA_VK_WSI_PRESENT_MODE=mailbox", "TU_DEBUG=noconform", "tu_allow_concurrent_binning=true", "FEX_SILENTLOG=1");
        if (!preset.isEmpty()) {
            c.putExtra(LinuxEmulator.EXTRA_FEX_PRESET, preset);
            Map<String, String> m = new java.util.LinkedHashMap<>();
            LinuxFex.applyPreset(context, c, m);
            m.forEach((k, v) -> env.add(k + "=" + v));
        }
        if (extras) env.addAll(list("FEX_TSOENABLED=1", "FEX_MULTIBLOCK=0", "SKY_HOST_PRELOAD=/host/libx.so", "MESA_GLTHREAD=true",
                "mesa_no_error=true", "BL_SOMETHING=a b"));
        return env;
    }

    @Test
    public void gridOfShapes() throws Exception {
        String[] programs = {
                "/root/games/BeamNG.drive/BinLinux/BeamNG.drive.x64",      // the BeamNG 0.40 BinLinux FEX shortcut
                "/root/steam/Counter-Strike Global Offensive/game/bin/linuxsteamrt64/cs2",   // CS2 without the bridge
                "/root/games/other/app"};
        String[] gameRoots = {"", "/root/games/BeamNG.drive", "/root/games/BeamNG.drive/Content", "/root/missing", "relative"};
        String[] emulators = {"fex-2610", "fex-2611"};
        String[] cpus = {null, "", "0,1,2,3", "4,5,6,7", "0"};
        String[] gpu = {"", "4096", "999"};
        String[][] sessionVariants = {{}, {"SKY_UP=1"}, {"SKY_UP="}, {"SKY_PATHMAP_TMP=/tmp/steam"}, {"HOME=/other", "LD_LIBRARY_PATH="}};
        String[][] argumentVariants = {{}, {"-novid", "-windowed"}};
        File external = Environment.getExternalStorageDirectory();
        for (String program : programs) {
            for (String gameRoot : gameRoots) {
                // game root only matters for the BeamNG shape; the others keep the first value
                if (!program.contains("BeamNG") && !gameRoot.isEmpty()) continue;
                for (String emulatorId : emulators) {
                    for (String cpu : cpus) {
                        for (String budget : gpu) {
                            for (int v = 0; v < sessionVariants.length; v++) {
                                // presets and extras vary over the cases in turn: all five presets and both extras appear with every other axis
                                String preset = PRESETS[(v + (cpu == null ? 0 : cpu.length())) % PRESETS.length];
                                boolean extras = (v + budget.length()) % 2 == 0;
                                String config = (v % 2 == 0) ? CONFIG_WITH_THUNKS : CONFIG_NO_THUNKS;
                                Container c = newContainer(emulatorId, config);
                                String guestDir = program.substring(0, program.lastIndexOf('/'));
                                elf(new File(c.getLinuxHomeDir(), program.substring("/root/".length())));
                                new File(c.getLinuxHomeDir(), "games/BeamNG.drive/Content").mkdirs();
                                if (!gameRoot.isEmpty()) c.putExtra("gameRoot", gameRoot);
                                if (cpu != null) c.setCPUList(cpu);
                                if (!budget.isEmpty()) c.putExtra(LinuxGpuMemory.EXTRA, budget);
                                List<String> env = sessionEnv(c, preset, extras);
                                List<String> variables = list(sessionVariants[v]);
                                String[] command = command(program, variables, list(argumentVariants[v % 2]));
                                String name = program + " root=" + gameRoot + " " + emulatorId + " cpu=" + cpu + " gpu=" + budget
                                        + " variant=" + v + " preset=" + preset + " extras=" + extras;
                                same(name, c, command, env);
                            }
                        }
                    }
                }
            }
        }
        System.out.println("oracle grid: " + compared + " cases, " + failures + " of them failing alike");
        assertTrue(compared > 800);
        assertTrue("some cases must fail alike (missing game root, affinity)", failures > 0);
        assertTrue(external != null);
    }

    @Test
    public void developmentHostEnvFile() throws Exception {
        File external = Environment.getExternalStorageDirectory();
        File hostEnv = new File(external, "Winlator/fex-host.env");
        touch(hostEnv, "# comment\nMESA_GPU_TRACES=1\nLD_PRELOAD=/extra/libdev.so\n\nbadline\n=novalue\n  KEY2 =  value 2 \nXDG_DATA_HOME=/dev/override\nFEX_APP_CONFIG=/dev/config\n");
        for (int variant = 0; variant < 2; variant++) {
            Container c = newContainer("fex-2610", CONFIG_WITH_THUNKS);
            elf(new File(c.getLinuxHomeDir(), "games/x/app"));
            List<String> env = sessionEnv(c, "COMPATIBILITY", variant == 1);
            same("dev env " + variant, c, command("/root/games/x/app", list("SKY_UP=1"), list("-a")), env);
        }
        // and a host env file with an LD_PRELOAD but no sigsys shim and no host preload would add: covered by the grid (always staged).
        hostEnv.delete();
    }

    /** A 32-bit x86 program (the old builder refused it): FEX gets the 32-bit Vulkan thunk beside the 64-bit files and the program the 32-bit shim only. */
    @Test
    public void thirtyTwoBitProgramGetsItsOwnThunkAndShim() throws Exception {
        Container c = newContainer("fex-2610", CONFIG_WITH_THUNKS);
        elf(new File(c.getLinuxHomeDir(), "games/x/app32"), 3);
        wipePlanOutputs();
        LinuxSession.Launch launch = LinuxFexBionicDirect.build(context, imageFs, c, command("/root/games/x/app32", list(), list()), list("HOME=/root"), c.getLinuxHomeDir());
        assertEquals("fex_bionic", launch.executionMode);
        File fex = new File(launch.argv[1]);
        assertTrue("host thunk for a 32-bit guest beside the FEX folder", new File(fex.getParentFile().getPath() + "_32/libvulkan-host.so").isFile());
        String config = new String(Files.readAllBytes(new File(fex.getParentFile(), "Direct.json").toPath()), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(config, config.contains("libskyshim_x86.so"));
        assertFalse(config, config.contains("_x64.so"));
        wipePlanOutputs();
    }

    @Test
    public void failuresFailAlike() throws Exception {
        // each failing input of the old builder fails the same way in the new path (message and class), before any launch is built
        Container ok = newContainer("fex-2610", CONFIG_WITH_THUNKS);
        elf(new File(ok.getLinuxHomeDir(), "games/x/app"));
        String[] cmd = command("/root/games/x/app", list(), list());
        List<String> env = list("HOME=/root");

        same("missing program", ok, command("/root/games/x/none", list(), list()), env);
        Container arm = newContainer("fex-2610", CONFIG_WITH_THUNKS);
        elf(new File(arm.getLinuxHomeDir(), "games/x/app"), 183);
        same("aarch64 program", arm, cmd, env);
        same("no bannerlator-run", ok, new String[]{"/bin/true"}, env);
        same("not enough fields", ok, new String[]{"bannerlator-run", "/root/games/x/app"}, env);
        same("wrappers not 0", ok, new String[]{"bannerlator-run", "/root/games/x/app", "", "0", "1"}, env);
        same("negative variables", ok, new String[]{"bannerlator-run", "/root/games/x/app", "", "-1", "0"}, env);
        same("variables not a number", ok, new String[]{"bannerlator-run", "/root/games/x/app", "", "x", "0"}, env);
        same("variable without =", ok, command("/root/games/x/app", list("NOEQUALS"), list()), env);

        Container noRootfs = newContainer("fex-2610", CONFIG_WITH_THUNKS);
        noRootfs.putExtra("linuxRootfsId", "other");
        elf(new File(noRootfs.getLinuxHomeDir(), "games/x/app"));
        same("no rootfs", noRootfs, cmd, env);

        Container noConfig = newContainer("fex-2610", null);
        elf(new File(noConfig.getLinuxHomeDir(), "games/x/app"));
        same("no config file", noConfig, cmd, env);
        Container badConfig = newContainer("fex-2610", "{not json");
        elf(new File(badConfig.getLinuxHomeDir(), "games/x/app"));
        same("invalid config", badConfig, cmd, env);
        Container noSection = newContainer("fex-2610", "{\"Other\": 1}");
        elf(new File(noSection.getLinuxHomeDir(), "games/x/app"));
        same("config without Config", noSection, cmd, env);

        Container wrongEmulator = newContainer("fex-0000", CONFIG_WITH_THUNKS);
        elf(new File(wrongEmulator.getLinuxHomeDir(), "games/x/app"));
        same("emulator not installed", wrongEmulator, cmd, env);
        Container box = newContainer("fex-2610", CONFIG_WITH_THUNKS);
        box.putExtra("linuxEmulator", "box64");
        elf(new File(box.getLinuxHomeDir(), "games/x/app"));
        same("choice box64", box, cmd, env);

        Container noCores = newContainer("fex-2610", CONFIG_WITH_THUNKS);
        noCores.setCPUList("-1");
        elf(new File(noCores.getLinuxHomeDir(), "games/x/app"));
        same("cpu list selecting no core", noCores, cmd, env);

        Container badCpu = newContainer("fex-2610", CONFIG_WITH_THUNKS);
        badCpu.setCPUList("a,b");
        elf(new File(badCpu.getLinuxHomeDir(), "games/x/app"));
        same("cpu list not numbers", badCpu, cmd, env);

        // the audio plugin missing and the ThunksDB missing change the device, not the container: done last
        File rootfsAlsa = new File(LinuxRootfs.baseDir(context), "rootfs-a/usr/lib/x86_64-linux-gnu/alsa-lib/libasound_module_ctl_pulse.so");
        File keep = new File(rootfsAlsa.getPath() + ".keep");
        assertTrue(rootfsAlsa.renameTo(keep));
        same("audio plugin missing", ok, cmd, env);
        assertTrue(keep.renameTo(rootfsAlsa));
        File db = new File(LinuxEmulator.baseDir(context), "fex-2610/share/fex-emu/ThunksDB.json");
        File dbKeep = new File(db.getPath() + ".keep");
        assertTrue(db.renameTo(dbKeep));
        same("thunks database missing", ok, cmd, env);
        assertTrue(dbKeep.renameTo(db));
        File guest = new File(LinuxEmulator.baseDir(context), "fex-2610/share/fex-emu/GuestThunks/libvulkan-guest.so");
        File guestKeep = new File(guest.getPath() + ".keep");
        assertTrue(guest.renameTo(guestKeep));
        same("guest thunk missing", ok, cmd, env);
        assertTrue(guestKeep.renameTo(guest));
        same("all restored", ok, cmd, env);
    }

    @Test
    public void cpuAffinityMaskEqualsProcessHelper() {
        String[] lists = {null, "", "0", "0,1", "4,5,6,7", "-1", "63", "64", "127", "128", "a", "0,", ",", ",1", "0,,1", " 1", "1 ", "7,7"};
        for (String list : lists) {
            String expected, actual;
            try { expected = String.valueOf(com.winlator.cmod.core.ProcessHelper.getAffinityMask(list)); }
            catch (RuntimeException e) { expected = e.getClass().getName() + ": " + e.getMessage(); }
            try { actual = String.valueOf(com.skynetemu.core.api.CpuAffinity.mask(list)); }
            catch (RuntimeException e) { actual = e.getClass().getName() + ": " + e.getMessage(); }
            assertEquals("cpu list [" + list + "]", expected, actual);
        }
    }

    /** The Steam-game form of the old builder (build with an appId; used by the bridge): same launch from the new planner on the same facts. */
    @Test
    public void steamAppIdForm() throws Exception {
        for (int variant = 0; variant < 4; variant++) {
            Container c = newContainer("fex-2610", CONFIG_WITH_THUNKS);
            File program = elf(new File(c.getLinuxHomeDir(), "steam/cs2"));
            List<String> env = sessionEnv(c, variant % 2 == 0 ? "COMPATIBILITY" : "PERFORMANCE", variant > 1);
            List<String> variables = variant == 3 ? list("SKY_PATHMAP_TMP=/tmp/client", "SKY_UP=1") : list();
            String[] command = command("/root/steam/cs2", variables, list("-novid"));
            File home = c.getLinuxHomeDir();
            if (variant % 2 == 1) touch(new File(home, ".skynet/steam-emulator/730.thunks64.json"), "{\"ThunksDB\": {\"Vulkan\": 0, \"GL\": 1}}");

            wipePlanOutputs();
            String oldResult = describe(() -> oldSteam(c, program, command, env, home));
            Map<String, String> oldTree = tree();
            wipePlanOutputs();
            String newResult = describe(() -> newSteam(c, command, env, home));
            Map<String, String> newTree = tree();
            wipePlanOutputs();
            assertEquals("steam variant " + variant, oldResult, newResult);
            assertEquals("steam variant " + variant + " files", oldTree, newTree);
            assertTrue(oldResult.startsWith("OK"));
        }
    }

    private LinuxSession.Launch oldSteam(Container c, File program, String[] command, List<String> environment, File home) throws Exception {
        int at = 3;
        int variables = Integer.parseInt(command[at + 3]);
        int first = at + 5;
        java.util.Map<String, String> guest = new java.util.LinkedHashMap<>();
        for (String entry : environment) { int s = entry.indexOf('='); if (s > 0) guest.put(entry.substring(0, s), entry.substring(s + 1)); }
        for (int i = first; i < first + variables; i++) { String e = command[i]; int s = e.indexOf('='); guest.put(e.substring(0, s), e.substring(s + 1)); }
        List<String> preloads = new ArrayList<>();
        for (String n : new String[]{"libskyplatform_x64.so", "libskysysv_x64.so", "libskysockets_x64.so", "libskyshim_x64.so", "libcefnosb_x64.so", "libskyshm_x64.so"})
            preloads.add(LinuxSession.stageAsset(context, "linux-shim", n).getPath());
        org.json.JSONObject config = new org.json.JSONObject(new String(Files.readAllBytes(new File(home, ".config/fex-emu/Config.json").toPath()), StandardCharsets.UTF_8));
        String libraries = program.getParent() + ":" + guest.getOrDefault("LD_LIBRARY_PATH", "").replace("/root", home.getPath());
        return OldFexBionicSessionOracle.build(context, imageFs, c, LinuxEmulator.resolve(context, c), LinuxRootfs.resolve(context, c), home, home, program,
                java.util.Arrays.asList(command).subList(first + variables, command.length), guest, libraries, preloads, config, "730");
    }

    private LinuxSession.Launch newSteam(Container c, String[] command, List<String> environment, File home) throws Exception {
        com.skynetemu.app.launch.linux.FexBionicInputs direct = LinuxFexBionicDirect.readInputs(context, imageFs, c, command, environment, home);
        File steamThunks = new File(home, ".skynet/steam-emulator/730.thunks64.json");
        String steamJson = steamThunks.isFile() ? new String(Files.readAllBytes(steamThunks.toPath()), StandardCharsets.UTF_8) : null;
        com.skynetemu.core.api.LaunchPlan plan = com.skynetemu.app.launch.linux.LinuxFexBionicPlanner.plan(
                com.skynetemu.app.launch.linux.TestInputs.forSteamGame(direct, "730", steamJson));
        com.skynetemu.app.launch.PlanExecutor.apply(plan);
        List<String> out = new ArrayList<>();
        plan.getEnvironment().forEach((k, v) -> out.add(k + "=" + v));
        return new LinuxSession.Launch(plan.getArguments().toArray(new String[0]), out.toArray(new String[0]),
                plan.getWorkingDirectory() == null ? null : new File(plan.getWorkingDirectory()), plan.getMode());
    }
}
