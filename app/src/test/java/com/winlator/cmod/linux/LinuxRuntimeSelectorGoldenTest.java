package com.winlator.cmod.linux;

import static com.winlator.cmod.testing.Fixtures.container;
import static com.winlator.cmod.testing.Fixtures.scrub;
import static org.junit.Assert.assertEquals;

import com.winlator.cmod.container.Container;
import com.winlator.cmod.core.WindowsRuntimeSelector;
import com.winlator.cmod.testing.Golden;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Characterises the runtime selection (docs/inventory-runtime-emulator-matrix-2026-12-07.md in the companion repository), one row per
 * matrix entry and per quirk. Expected values are what the code does, which is not always what the inventory says (see the notes).
 */
public class LinuxRuntimeSelectorGoldenTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static final String LINKER = "/system/bin/linker64";
    private static final String GLIBC = "/lib/ld-linux-aarch64.so.1";

    private static LinuxRuntimeSelector.Input.Builder in(String emulator, String bionic, String noProot) {
        return LinuxRuntimeSelector.Input.builder().emulatorExtra(emulator).bionicExtra(bionic).noProotExtra(noProot);
    }

    private static void row(StringBuilder out, String name, LinuxRuntimeSelector.Input input) {
        out.append(name).append(": ").append(LinuxRuntimeSelector.select(input)).append('\n');
    }

    @Test
    public void linuxMatrixRows() {
        StringBuilder o = new StringBuilder();
        // L1: BeamNG 0.34 Linux, Box64 under proot (beamng-linux-box64-performance.wcfg, linuxNoProot=0).
        row(o, "L1 BeamNG 0.34 Linux Box64 proot", in("box64", "", "0").program(62, null).build());
        row(o, "L1 default container (no extras) x86-64 ELF", in("", "", "").program(62, null).build());
        row(o, "L1 fastpath Box64 proot", in("box64", "", "").prootMode("fastpath").program(62, null).build());
        row(o, "L1 fastpath but FEX: no fastpath", in("fex", "", "").prootMode("fastpath").program(62, null).build());
        row(o, "L1 native glibc aarch64 under proot, choice none", in("none", "", "").program(183, GLIBC).build());
        // L2: FEX under proot.
        row(o, "L2 FEX proot x86-64", in("fex", "", "").program(62, null).build());
        row(o, "L2 32-bit ELF with Box64 choice is FEX (32-bit rule)", in("box64", "", "").program(3, null).build());
        row(o, "L2 32-bit ELF, noProot=1: stays proot (no L3)", in("box64", "", "1").program(3, null).build());
        row(o, "L2 32-bit ELF, bionic Box64: build null, falls to proot", in("box64", "1", "1").program(3, null).build());
        row(o, "L2 32-bit ELF fastpath: no fastpath", in("box64", "", "").prootMode("fastpath").program(3, null).build());
        row(o, "L2 FEX + noProot=1 + Winlator/linux-proot file (shared storage switch)", in("fex", "", "1").prootFilePresent(true).program(62, null).build());
        row(o, "L1 Box64 + noProot=1 + Winlator/linux-proot file", in("box64", "", "1").prootFilePresent(true).program(62, null).build());
        // L3: no-proot glibc loader.
        row(o, "L3 Box64 noProot=1", in("box64", "", "1").program(62, null).build());
        row(o, "L3 native glibc aarch64 noProot=1 (BeamNG internal UI companion route)", in("none", "0", "1").program(183, GLIBC).build());
        row(o, "L3 Box64 bionic extra with glibc aarch64: L4 returns null, then L3", in("box64", "1", "1").program(183, GLIBC).build());
        // L4: Box64 on bionic.
        row(o, "L4 Box64 bionic x86-64", in("box64", "1", "1").program(62, null).build());
        row(o, "L4 choice none + bionic still goes to Box64 bionic (emulator reported none)", in("none", "1", "1").program(62, null).build());
        row(o, "L1 bionic=1 without noProot: explicit proot wins", in("box64", "1", "").program(62, null).build());
        row(o, "L1 bionic=1 with noProot=0: explicit proot wins", in("box64", "1", "0").program(62, null).build());
        // L5: FEX on bionic (BeamNG 0.39/0.40 BinLinux).
        row(o, "L5 BeamNG 0.40 BinLinux FEX bionic", in("fex", "1", "1").program(62, null).build());
        row(o, "L5 FEX bionic with glibc aarch64: throws, no fall-through", in("fex", "1", "1").program(183, GLIBC).build());
        row(o, "L5 FEX bionic with 32-bit ELF: throws", in("fex", "1", "1").program(3, null).build());
        row(o, "L5 FEX bionic with unknown program: throws", in("fex", "1", "1").build());
        // L11: Cross86 on bionic (terminal like FEX: no proot to fall back to).
        row(o, "L11 Cross86 bionic x86-64", in("cross86", "1", "1").program(62, null).build());
        row(o, "L11 Cross86 bionic with glibc aarch64: throws", in("cross86", "1", "1").program(183, GLIBC).build());
        row(o, "L11 Cross86 bionic with 32-bit ELF: throws", in("cross86", "1", "1").program(3, null).build());
        row(o, "L11 Cross86 with the Venus skip set (as for FEX: every attempt skipped; programs never reach this, see withoutProot)", in("cross86", "1", "1").venus(true).program(62, null).build());
        // L6: lifted bionic.
        row(o, "L6 lifted BeamNG (aarch64, linker interpreter), lifted extra set", in("none", "1", "1").program(183, LINKER).build());
        row(o, "L6 lifted needs no extras at all", in("", "", "").program(183, LINKER).build());
        row(o, "L6 lifted beats FEX bionic", in("fex", "1", "1").program(183, LINKER).build());
        row(o, "L1 aarch64 without interpreter is not lifted", in("none", "", "").program(183, null).build());
        row(o, "L1 aarch64 other linker path is not lifted", in("none", "", "").program(183, "/system/lib64/linker64").build());
        // L8: Steam client.
        row(o, "L8 Steam client Box64", in("box64", "", "").steamClient(true).build());
        row(o, "L8 CS2 via Steam: FEX, bionic, noProot, directFex (the bridge is attached later, L7)", in("fex", "1", "1").steamClient(true).build());
        row(o, "L8 Steam client, noProot=1: stays proot", in("box64", "", "1").steamClient(true).build());
        row(o, "L3 Steam client, linuxSteamNoProot=1: loader and libskypath", in("box64", "", "").steamClient(true).steamNoProot(true).build());
        row(o, "L3 Steam client, linuxSteamNoProot=1, FEX container: the client is native, the glibc loader", in("fex", "1", "1").steamClient(true).steamNoProot(true).build());
        row(o, "L8 Steam client, linuxSteamNoProot=1 with Venus: stays proot", in("box64", "", "").steamClient(true).steamNoProot(true).venus(true).build());
        row(o, "L8 Steam client fastpath: no fastpath", in("box64", "", "").prootMode("fastpath").steamClient(true).build());
        // Venus modifier.
        row(o, "Venus + lifted program: proot", in("none", "1", "1").program(183, LINKER).venus(true).build());
        row(o, "Venus + FEX bionic: proot L2", in("fex", "1", "1").program(62, null).venus(true).build());
        row(o, "Venus + Box64 noProot: proot L1", in("box64", "", "1").program(62, null).venus(true).build());
        row(o, "Venus + fastpath: fastpath is still on (fastpath ignores Venus)", in("box64", "", "").prootMode("fastpath").program(62, null).venus(true).build());
        row(o, "Venus + Steam", in("box64", "", "").steamClient(true).venus(true).build());
        // Odd extras.
        row(o, "emulator extra FEX in capitals is none", in("FEX", "", "").program(62, null).build());
        row(o, "noProot extra true is not 1: proot enabled", in("box64", "1", "true").program(62, null).build());
        Golden.check("LinuxRuntimeSelector.linux", o.toString());
    }

    @Test
    public void windowsRows() {
        StringBuilder o = new StringBuilder();
        String[] emulators = {"FEXCore", "fexcore", "FEXCORE", "Box64", "", "garbage"};
        String[] overrides = {"", "box64 wine x.exe;a"};
        for (boolean ec : new boolean[]{false, true}) {
            for (String override : overrides) {
                for (String emulator : emulators) {
                    o.append("x64Wine=").append(!ec).append(" arm64ec=").append(ec).append(" override=[").append(override)
                            .append("] emulator=[").append(emulator).append("]: ")
                            .append(WindowsRuntimeSelector.select(false, override, ec, emulator)).append('\n');
                }
            }
        }
        o.append("native ARM64 (W3), emulator and override ignored: ").append(WindowsRuntimeSelector.select(true, "", true, "FEXCore")).append('\n');
        o.append("native ARM64 with override set: ").append(WindowsRuntimeSelector.select(true, "x", false, "")).append('\n');
        Golden.check("LinuxRuntimeSelector.windows", o.toString());
    }

    /** A minimal 64-bit little-endian ELF header with an optional PT_INTERP; 32-bit class when machine is 3. */
    private static File elf(File file, int machine, String interpreter) throws Exception {
        ByteBuffer b = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN);
        b.put(0, (byte) 0x7f).put(1, (byte) 'E').put(2, (byte) 'L').put(3, (byte) 'F').put(4, (byte) (machine == 3 ? 1 : 2));
        b.putShort(18, (short) machine);
        if (interpreter != null && machine != 3) {
            b.putLong(0x20, 64); b.putShort(0x36, (short) 56); b.putShort(0x38, (short) 1);
            b.putInt(64, 3); b.putLong(64 + 8, 256); b.putLong(64 + 32, interpreter.length() + 1);
            byte[] name = interpreter.getBytes(StandardCharsets.UTF_8);
            for (int i = 0; i < name.length; i++) b.put(256 + i, name[i]);
        }
        file.getParentFile().mkdirs();
        Files.write(file.toPath(), b.array());
        return file;
    }

    /** The plumbing: LinuxSession.selectorInput reads the program file, the extras and the command exactly as the old chain did. */
    @Test
    public void selectorInputReadsFilesAndExtras() throws Exception {
        Container c = container(new File(tmp.getRoot(), "c"), 1, true);
        File home = c.getLinuxHomeDir();
        elf(new File(home, "x64"), 62, null);
        elf(new File(home, "x86"), 3, null);
        elf(new File(home, "lifted"), 183, LINKER);
        elf(new File(home, "glibc"), 183, GLIBC);
        c.putExtra("linuxEmulator", "fex");
        c.putExtra("linuxBionic", "1");
        c.putExtra("linuxNoProot", "1");
        c.putExtra("linuxProotMode", "fastpath");
        StringBuilder o = new StringBuilder();
        for (String program : new String[]{"x64", "x86", "lifted", "glibc", "missing"}) {
            String guest = "/root/" + program;
            String[] command = {"/bin/bash", "-c", "x", "bannerlator-run", guest, "", "0", "0"};
            LinuxRuntimeSelector.Input in = LinuxSession.selectorInput(null, c, command, guest);
            o.append(program).append(": machine=").append(in.elfMachine).append(" interpreter=").append(in.elfInterpreter)
                    .append(" venus=").append(in.venus).append(" steam=").append(in.steamClient).append(" bionic=").append(in.bionicExtra)
                    .append(" noProot=").append(in.noProotExtra).append(" emulator=").append(in.emulatorExtra).append(" mode=").append(in.prootMode)
                    .append(" proot file=").append(in.prootFilePresent).append(" -> ").append(LinuxRuntimeSelector.select(in)).append('\n');
        }
        String[] steam = {"/bin/bash", "-c", "x", LinuxSession.STEAM_MARKER, "1", "0", "0"};
        LinuxRuntimeSelector.Input in = LinuxSession.selectorInput(null, c, steam, null);
        o.append("steam: known=").append(in.programKnown).append(" machine=").append(in.elfMachine).append(" steam=").append(in.steamClient)
                .append(" -> ").append(LinuxRuntimeSelector.select(in)).append('\n');
        Golden.check("LinuxRuntimeSelector.selectorInput", scrub(o.toString(), tmp.getRoot()));
        assertEquals(183, LinuxSession.selectorInput(null, c, new String[]{"bannerlator-run", "/root/lifted"}, "/root/lifted").elfMachine);
    }
}
