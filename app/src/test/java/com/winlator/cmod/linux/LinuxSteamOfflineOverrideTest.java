package com.winlator.cmod.linux;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;

/** A shortcut's offline mode is the setting of that game's session only: the user's own Steam setting comes back before anything else starts. */
public class LinuxSteamOfflineOverrideTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private File home, vdf, marker;

    private static String account(String id, String wants, String skip) {
        return "\t\"" + id + "\"\n\t{\n\t\t\"AccountName\"\t\t\"a\"\n\t\t\"RememberPassword\"\t\t\"1\"\n"
                + (wants == null ? "" : "\t\t\"WantsOfflineMode\"\t\t\"" + wants + "\"\n")
                + (skip == null ? "" : "\t\t\"SkipOfflineModeWarning\"\t\t\"" + skip + "\"\n")
                + "\t\t\"AutoLogin\"\t\t\"1\"\n\t}\n";
    }

    private static String file(String... accounts) {
        StringBuilder sb = new StringBuilder("\"users\"\n{\n");
        for (String a : accounts) sb.append(a);
        return sb.append("}\n").toString();
    }

    private void write(String text) throws Exception { Files.write(vdf.toPath(), text.getBytes(StandardCharsets.UTF_8)); }

    private String read() throws Exception { return new String(Files.readAllBytes(vdf.toPath()), StandardCharsets.UTF_8); }

    @Before public void setUp() {
        home = tmp.getRoot();
        vdf = new File(home, ".local/share/Steam/config/loginusers.vdf");
        vdf.getParentFile().mkdirs();
        marker = new File(home, ".skynet/steam-offline-override.tsv");
    }

    @Test public void offlineForOneGameThenAnyLaunchWithoutASettingStartsAsTheUserHadIt() throws Exception {
        String online = file(account("1", "0", "0"));
        write(online);
        assertTrue(LinuxSteamOffline.apply(home, "1"));
        assertEquals("1", LinuxSteamOffline.read(read()).get("1").wants);       // this game's session is offline
        assertTrue(marker.isFile());
        // the client started on its own, or another game: nothing asked, the user's setting is back
        assertTrue(LinuxSteamOffline.apply(home, null));
        assertEquals(online, read());
        assertFalse(marker.exists());
    }

    @Test public void aGameThatForcesOnlineDoesNotLeaveASteamThatWasOfflineOnline() throws Exception {
        String offline = file(account("1", "1", "1"));
        write(offline);
        LinuxSteamOffline.apply(home, "0");
        assertEquals("0", LinuxSteamOffline.read(read()).get("1").wants);
        LinuxSteamOffline.apply(home, "");
        assertEquals(offline, read());
    }

    @Test public void twoGamesInARowEachGetTheirOwnValueAndTheBaseSurvives() throws Exception {
        String online = file(account("1", "0", "0"));
        write(online);
        LinuxSteamOffline.apply(home, "1");
        LinuxSteamOffline.apply(home, "0");                                         // restores the base, then asks for online (which the base is)
        assertEquals(online, read());
        LinuxSteamOffline.apply(home, "1");
        LinuxSteamOffline.apply(home, "1");
        assertEquals("1", LinuxSteamOffline.read(read()).get("1").wants);
        LinuxSteamOffline.apply(home, null);
        assertEquals(online, read());
    }

    @Test public void aValueThatAlreadyMatchesChangesNothingAndLeavesNoMarker() throws Exception {
        String offline = file(account("1", "1", "1"));
        write(offline);
        assertTrue(LinuxSteamOffline.apply(home, "1"));
        assertEquals(offline, read());
        assertFalse(marker.exists());
    }

    @Test public void aChangeTheUserMadeInTheClientDuringTheSessionIsKept() throws Exception {
        write(file(account("1", "0", "0")));
        LinuxSteamOffline.apply(home, "1");                                         // the game's session is offline
        write(file(account("1", "0", "0")));                                         // the user chose Go Online in the client
        LinuxSteamOffline.apply(home, null);
        assertEquals("0", LinuxSteamOffline.read(read()).get("1").wants);
        assertFalse(marker.exists());
        // and the other way round: the user went offline during an online override
        write(file(account("1", "1", "1")));
        LinuxSteamOffline.apply(home, "0");
        write(file(account("1", "1", "1")));
        LinuxSteamOffline.apply(home, null);
        assertEquals("1", LinuxSteamOffline.read(read()).get("1").wants);
    }

    @Test public void aClientThatDropsTheWarningFlagOnExitStillGetsTheBaseBack() throws Exception {
        write(file(account("1", "0", "0")));
        LinuxSteamOffline.apply(home, "1");
        write(file(account("1", "1", null)));                                        // the client rewrote the entry on exit, without the warning flag
        LinuxSteamOffline.apply(home, null);
        assertEquals(new LinuxSteamOffline.Flags("0", "0"), LinuxSteamOffline.read(read()).get("1"));
    }

    @Test public void anEntryThatHadNoFlagsGetsThemBackRemoved() throws Exception {
        String bare = file(account("1", null, null));
        write(bare);
        LinuxSteamOffline.apply(home, "1");
        assertEquals("1", LinuxSteamOffline.read(read()).get("1").wants);
        LinuxSteamOffline.apply(home, null);
        assertEquals(bare, read());
    }

    @Test public void everyAccountIsHandledAlone() throws Exception {
        String two = file(account("1", "0", "0"), account("2", "1", "1"));
        write(two);
        LinuxSteamOffline.apply(home, "1");
        Map<String, LinuxSteamOffline.Flags> during = LinuxSteamOffline.read(read());
        assertEquals("1", during.get("1").wants);
        assertEquals("1", during.get("2").wants);
        LinuxSteamOffline.apply(home, null);
        assertEquals(two, read());
    }

    @Test public void withoutALoginFileNothingIsWrittenAndItIsReported() {
        assertFalse(LinuxSteamOffline.apply(new File(tmp.getRoot(), "nothing"), "1"));
        assertFalse(marker.exists());
    }

    @Test public void theMarkerSurvivesAKilledSessionSoTheNextLaunchRestores() throws Exception {
        String online = file(account("1", "0", "0"));
        write(online);
        LinuxSteamOffline.apply(home, "1");
        // the app was killed: nothing ran after the launch. A new process only has the two files.
        assertTrue(marker.isFile());
        LinuxSteamOffline.apply(home, null);
        assertEquals(online, read());
    }
}
