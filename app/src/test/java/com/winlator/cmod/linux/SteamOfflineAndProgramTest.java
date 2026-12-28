package com.winlator.cmod.linux;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;

/** The offline flags of the Steam client's login file, the program finder for a Steam game without a profile, and the client-less command. */
public class SteamOfflineAndProgramTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static final String VDF = "\"users\"\n{\n\t\"76561198000000001\"\n\t{\n\t\t\"AccountName\"\t\t\"a\"\n\t\t\"RememberPassword\"\t\t\"1\"\n"
            + "\t\t\"WantsOfflineMode\"\t\t\"0\"\n\t\t\"SkipOfflineModeWarning\"\t\t\"0\"\n\t\t\"AutoLogin\"\t\t\"1\"\n\t}\n}\n";

    @Test public void offlineOnSetsBothFlags() {
        String out = LinuxSteamOffline.withOffline(VDF, true);
        assertTrue(out.contains("\"WantsOfflineMode\"\t\t\"1\""));
        assertTrue(out.contains("\"SkipOfflineModeWarning\"\t\t\"1\""));
        assertTrue(out.contains("\"RememberPassword\"\t\t\"1\""));
    }

    @Test public void offlineOffAndBackIsTheOriginal() {
        assertEquals(VDF, LinuxSteamOffline.withOffline(LinuxSteamOffline.withOffline(VDF, true), false));
    }

    @Test public void flagsAreAddedWhenAnEntryLacksThem() {
        String bare = "\"users\"\n{\n\t\"1\"\n\t{\n\t\t\"AccountName\"\t\t\"a\"\n\t}\n}\n";
        String out = LinuxSteamOffline.withOffline(bare, true);
        assertTrue(out.contains("\"WantsOfflineMode\"\t\t\"1\""));
        assertTrue(out.contains("\"SkipOfflineModeWarning\"\t\t\"1\""));
        assertEquals(out, LinuxSteamOffline.withOffline(out, true));
    }

    @Test public void everyAccountIsSet() {
        String two = VDF.replace("}\n}\n", "}\n\t\"76561198000000002\"\n\t{\n\t\t\"AccountName\"\t\t\"b\"\n\t}\n}\n");
        String out = LinuxSteamOffline.withOffline(two, true);
        assertEquals(2, out.split("\"WantsOfflineMode\"\t\t\"1\"", -1).length - 1);
    }

    private File game(String... names) throws Exception {
        File root = tmp.newFolder();
        for (String n : names) {
            File f = new File(root, n);
            f.getParentFile().mkdirs();
            Files.write(f.toPath(), n.endsWith(".bin") ? new byte[]{0x7f, 'E', 'L', 'F', 2} : "#!/bin/bash\n".getBytes());
        }
        return root;
    }

    @Test public void theOnlyScriptIsTheProgram() throws Exception {
        assertEquals("TombRaider.sh", SteamGameProgram.find(game("TombRaider.sh", "bin/TombRaider", "steam_language"), "Tomb Raider"));
    }

    @Test public void severalScriptsChooseTheOneNamedLikeTheFolder() throws Exception {
        assertEquals("tomb_raider.sh", SteamGameProgram.find(game("tomb_raider.sh", "install.sh"), "Tomb Raider"));
        assertNull(SteamGameProgram.find(game("a.sh", "b.sh"), "Tomb Raider"));
    }

    @Test public void aProgramInAPlatformFolderIsFoundWhenTheTopHasNone() throws Exception {
        // Euro Truck Simulator 2: data archives at the top, the program in bin/linux_x64 beside its libraries.
        assertEquals("bin/linux_x64/eurotrucks2.bin",
                SteamGameProgram.find(game("base.scs", "core.scs", "bin/linux_x64/eurotrucks2.bin", "bin/linux_x64/libfmod.so.14.bin"), "Euro Truck Simulator 2"));
        // Two programs side by side: not guessed.
        assertNull(SteamGameProgram.find(game("bin/linux_x64/a.bin", "bin/linux_x64/b.bin"), "Game"));
        // A clear top-level program still wins over a folder.
        assertEquals("Game.bin", SteamGameProgram.find(game("Game.bin", "bin/linux_x64/Tool.bin"), "Game"));
    }

    @Test public void withoutScriptsTheOnlyExecutableIsTheProgram() throws Exception {
        assertEquals("Game.bin", SteamGameProgram.find(game("Game.bin", "readme.txt", "lib/libfoo.so.1.bin"), "Game"));
        assertNull(SteamGameProgram.find(game("readme.txt"), "Game"));
    }

    @Test public void theCommandWithoutTheClientCarriesTheProgram() {
        String[] c = com.skynetemu.app.launch.linux.SteamClientPlanner.commandWithoutClient("203160", "/root/x/TombRaider.sh");
        String[] tail = java.util.Arrays.copyOfRange(c, c.length - 7, c.length);
        assertArrayEquals(new String[]{"bannerlator-steam", "203160", "0", "0", "--no-client", "/root/x/TombRaider.sh"}, java.util.Arrays.copyOfRange(tail, 1, 7));
    }
}
