package com.winlator.cmod.linux;

import static com.winlator.cmod.testing.Fixtures.container;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.winlator.cmod.container.Container;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * TEMPORARY ORACLE, to be deleted at the end of phase 2 (docs/refactoring-core-platforms-plan.md).
 *
 * Runs the original inline chain of LinuxSession.build (copied below, only the builder calls replaced by stubs and the two private
 * helpers that read the file system given their answers) against LinuxRuntimeSelector plus the loop LinuxSession.build now runs, over a
 * generated grid of inputs, and requires the same attempts, the same outcome and the same fastpath flag.
 */
public class LinuxRuntimeSelectorOracleTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    /** What each stage's real builder would answer for a given set of facts (null = returns null / falls through). */
    private static final class Stubs {
        boolean assets;      // staged assets available: lifted, Box64 bionic and no-proot builders can succeed
        int machine; String interpreter; boolean programKnown;
        final List<String> trace = new ArrayList<>();

        String lifted() {   // LinuxLiftedBionicSession.build: needs isBionicProgram
            trace.add("lifted");
            return assets && programKnown && machine == 183 && interpreter != null && interpreter.startsWith("/system/bin/linker") ? "LIFTED" : null;
        }
        String fexBionic() {   // LinuxFexBionicSession.buildDirect: never null, throws for non-x86-64
            trace.add("fexBionic");
            if (!(programKnown && (machine == 62 || machine == 3))) throw new IllegalStateException("Cannot prepare Android FEX direct launch");
            return "FEX_BIONIC";
        }
        String cross86Bionic() {   // LinuxCross86BionicDirect.build: never null, throws for non-x86-64
            trace.add("cross86Bionic");
            if (!(programKnown && machine == 62)) throw new IllegalStateException("Cannot prepare Cross86 direct launch");
            return "CROSS86_BIONIC";
        }
        String box64Bionic() { // LinuxBionicSession.build: null unless ELF 62
            trace.add("box64Bionic");
            return assets && programKnown && machine == 62 ? "BOX64_BIONIC" : null;
        }
        String noProotLaunch() {   // LinuxSession.noProotLaunch: null when assets are missing
            trace.add("noProot");
            return assets ? "NO_PROOT" : null;
        }
    }

    // ---- ORIGINAL CODE (verbatim from LinuxSession at 30a2b96, builders stubbed) ----

    private static boolean runsOnFexOld(Container container, boolean programKnown, int machine) {
        if (LinuxEmulator.FEX.equals(LinuxEmulator.choice(container))) return true;
        return programKnown && machine == 3;   // was: programGuestPath != null && elfMachine(hostFile(context, container, programGuestPath)) == 3
    }

    private static boolean noProotOld(Container container, boolean prootFile) {
        if (LinuxSession.prootEnabled(container.getExtra(LinuxSession.EXTRA_NO_PROOT))) return false;
        return !prootFile;   // was: !new File(Environment.getExternalStorageDirectory(), "Winlator/linux-proot").exists()
    }

    private static boolean fastpathOld(Container container, boolean steam, boolean programKnown, int machine, boolean prootFile) {
        return "fastpath".equals(LinuxProot.mode(container))
                && !noProotOld(container, prootFile) && !LinuxBionicSession.enabled(container)
                && !steam
                && !runsOnFexOld(container, programKnown, machine);
    }

    private static String chainOld(Container container, boolean venus, boolean steam, boolean programKnown, int machine, boolean prootFile, Stubs stubs) {
        if (!venus && !steam) {
            String lifted = stubs.lifted();
            if (lifted != null) return lifted;
        }
        if (!venus && LinuxBionicSession.enabled(container) && !steam) {
            if (LinuxEmulator.FEX.equals(LinuxEmulator.choice(container))) {
                return stubs.fexBionic();
            }
            if (LinuxEmulator.CROSS86.equals(LinuxEmulator.choice(container))) {
                return stubs.cross86Bionic();
            }
            String bionic = stubs.box64Bionic();
            if (bionic != null) return bionic;
        }
        if (!venus && noProotOld(container, prootFile) && !runsOnFexOld(container, programKnown, machine) && !steam
                && !LinuxEmulator.CROSS86.equals(LinuxEmulator.choice(container))) {   // Cross86 has no glibc no-proot route either
            String direct = stubs.noProotLaunch();
            if (direct != null) return direct;
        }
        return "PROOT";
    }

    // ---- END ORIGINAL CODE ----

    /** The loop of LinuxSession.build after the extraction, with the same stubs. */
    private static String chainNew(LinuxRuntimeSelector.RuntimeChoice choice, Stubs stubs) {
        for (LinuxRuntimeSelector.Stage stage : choice.attempts) {
            String launch = null;
            switch (stage) {
                case LIFTED_BIONIC: launch = stubs.lifted(); break;
                case FEX_BIONIC_DIRECT: return stubs.fexBionic();
                case CROSS86_BIONIC_DIRECT: return stubs.cross86Bionic();
                case BOX64_BIONIC: launch = stubs.box64Bionic(); break;
                case NO_PROOT: launch = stubs.noProotLaunch(); break;
            }
            if (launch != null) return launch;
        }
        return "PROOT";
    }

    private static String run(java.util.concurrent.Callable<String> c, Stubs stubs) {
        try { return c.call() + " via " + stubs.trace; }
        catch (IllegalStateException e) { return "THROWS via " + stubs.trace; }
        catch (Exception e) { throw new AssertionError(e); }
    }

    @Test
    public void oldChainAndSelectorAgreeOverTheGrid() {
        Container c = container(new File(tmp.getRoot(), "c"), 1, true);
        String[] emulators = {"", "none", "box64", "fex", "FEX", "cross86", "junk"};
        String[] bionics = {"", "0", "1"};
        String[] noProots = {"", "0", "1", "true"};
        String[] modes = {"", "runtime", "fastpath"};
        Object[][] programs = {{false, -1, null}, {true, -1, null}, {true, 62, null}, {true, 3, null},
                {true, 183, "/system/bin/linker64"}, {true, 183, "/system/bin/linker"}, {true, 183, "/lib/ld-linux-aarch64.so.1"}, {true, 183, null}};
        int cases = 0;
        int[] variants = new int[LinuxRuntimeSelector.Variant.values().length];
        for (String emulator : emulators) for (String bionic : bionics) for (String noProot : noProots) for (String mode : modes)
        for (Object[] p : programs) for (int flags = 0; flags < 16; flags++) {
            boolean venus = (flags & 1) != 0, steam = (flags & 2) != 0, prootFile = (flags & 4) != 0, assets = (flags & 8) != 0;
            boolean known = (Boolean) p[0]; int machine = (Integer) p[1]; String interpreter = (String) p[2];
            c.putExtra("linuxEmulator", emulator); c.putExtra("linuxBionic", bionic);
            c.putExtra("linuxNoProot", noProot); c.putExtra("linuxProotMode", mode);

            Stubs oldStubs = new Stubs(), newStubs = new Stubs();
            for (Stubs s : new Stubs[]{oldStubs, newStubs}) { s.assets = assets; s.machine = machine; s.interpreter = interpreter; s.programKnown = known; }
            String old = run(() -> chainOld(c, venus, steam, known, machine, prootFile, oldStubs), oldStubs);
            boolean oldFast = fastpathOld(c, steam, known, machine, prootFile);

            LinuxRuntimeSelector.Input.Builder b = LinuxRuntimeSelector.Input.builder().venus(venus).steamClient(steam)
                    .bionicExtra(c.getExtra("linuxBionic")).noProotExtra(c.getExtra("linuxNoProot")).emulatorExtra(c.getExtra("linuxEmulator"))
                    .prootMode(LinuxProot.mode(c)).prootFilePresent(prootFile);
            if (known) b.program(machine, interpreter);
            LinuxRuntimeSelector.RuntimeChoice choice = LinuxRuntimeSelector.select(b.build());
            String now = run(() -> chainNew(choice, newStubs), newStubs);

            String where = "emulator=" + emulator + " bionic=" + bionic + " noProot=" + noProot + " mode=" + mode + " machine=" + machine
                    + " interp=" + interpreter + " flags=" + flags;
            assertEquals(where, old, now);
            assertEquals("fastpath " + where, oldFast, choice.fastpath);
            // The predicted variant matches the outcome when every stage the facts do not decide succeeds (assets available).
            if (assets) {
                String outcome = now.substring(0, now.indexOf(' '));
                String expected;
                switch (choice.variant) {
                    case L6: expected = "LIFTED"; break;
                    case L5: expected = choice.predictedToThrow ? "THROWS" : "FEX_BIONIC"; break;
                    case L4: expected = "BOX64_BIONIC"; break;
                    case L11: expected = choice.predictedToThrow ? "THROWS" : "CROSS86_BIONIC"; break;
                    case L3: expected = "NO_PROOT"; break;
                    default: expected = "PROOT"; break;
                }
                assertEquals("variant " + where + " " + choice, expected, outcome);
            }
            variants[choice.variant.ordinal()]++;
            cases++;
        }
        for (int count : variants) assertTrue("every variant is reached by the grid", count > 0);
        assertTrue(cases > 10000);
    }
}
