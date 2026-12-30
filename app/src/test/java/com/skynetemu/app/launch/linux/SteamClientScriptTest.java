package com.skynetemu.app.launch.linux;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.junit.Assume;
import org.junit.Test;

public class SteamClientScriptTest {
    @Test
    public void theSessionScriptIsValidShell() throws Exception {
        File bash = new File("/bin/bash");
        Assume.assumeTrue(bash.canExecute());
        File script = File.createTempFile("steam-session", ".sh");
        try {
            Files.write(script.toPath(), SteamClientScript.TEXT.getBytes(StandardCharsets.UTF_8));
            Process p = new ProcessBuilder("/bin/bash", "-n", script.getPath()).redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertEquals(out, 0, p.waitFor());
        } finally {
            script.delete();
        }
    }

    /** The compatibility launcher is also the game's start in a session without proot: that is where libskypath (the preload) does the path translation. */
    @Test
    public void theLauncherKeepsTheSkyPathPreloadWithoutProotAndUsesShellBuiltinsThere() throws Exception {
        File launcher = new File("src/main/assets/linux/skynet-launcher.sh");
        Assume.assumeTrue(launcher.isFile());
        String text = new String(Files.readAllBytes(launcher.toPath()), StandardCharsets.UTF_8);
        assertTrue(text.contains("[ -n \"${SKY_PATHMAP:-}\" ] || unset LD_PRELOAD"));
        assertTrue(!text.contains("\nunset LD_PRELOAD\n"));
        // no external head/tr/sed for the interpreter line, no execute-bit test of the game's file without proot
        assertTrue(!text.contains("head -c 2"));
        assertTrue(text.contains("[ -n \"${SKY_PATHMAP:-}\" ] || [ ! -x \"${cmd[0]}\" ]"));
        // the host's own 32-bit client library link is not replaced by the installed client's
        assertTrue(text.contains("[ -z \"${SKY_STEAM_HOST:-}\" ] && [ -f \"$steam_root/linux32/steamclient.so\" ]"));
        Assume.assumeTrue(new File("/bin/bash").canExecute());
        Process p = new ProcessBuilder("/bin/bash", "-n", launcher.getPath()).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(out, 0, p.waitFor());
    }

    @Test
    public void theHostBranchRunsBeforeTheClientInstallerAndNeverStartsTheClient() {
        String text = SteamClientScript.TEXT;
        int host = text.indexOf("\"$4\" = --host");
        int installer = text.indexOf("SKY_STEAM_INSTALLER");
        assertTrue(host > 0 && installer > host);
        String branch = text.substring(host, text.indexOf("fi; ", text.indexOf("kill $hostpid")));
        assertTrue(branch.contains("steamhost"));
        assertTrue(!branch.contains("steamrtarm64/steam\""));
        assertTrue(branch.contains("touch \"$H/stop.txt\""));
        // the host is kept away from the gamepad, the games are not
        assertTrue(branch.contains("SKY_INPUT_DIR=/nonexistent"));
        assertTrue(branch.contains("export SteamAppId="));
    }

    /** With ~/.steam/steam pointing at the client's folder, Valve's library in the host manages the app's game library: it rewrote the install records (2026-12-30). */
    @Test
    public void aStartWithoutSteamSetsNothingOfTheClientUpAndTheHostDropsItsLinks() {
        String text = SteamClientScript.TEXT;
        int withoutSteam = text.indexOf("\"$4\" = --no-client");
        assertTrue(withoutSteam > 0 && withoutSteam < text.indexOf("SKY_STEAM_INSTALLER") && withoutSteam < text.indexOf("$HOME/.steam"));
        String host = text.substring(text.indexOf("\"$4\" = --host"), text.indexOf("./steamhost "));
        assertTrue(host.contains("for i in steam root; do [ ! -L \"$HOME/.steam/$i\" ] || rm -f \"$HOME/.steam/$i\"; done"));
    }

    @Test
    public void theHostCommandNamesTheProgramAndOfflineWhenAsked() {
        assertArrayEquals(new String[] {"/bin/bash", "-c", SteamClientScript.TEXT, "bannerlator-steam", "203160", "0", "0", "--host", "/root/g/TombRaider.sh"},
                SteamClientPlanner.commandWithHost("203160", "/root/g/TombRaider.sh", false));
        String[] offline = SteamClientPlanner.commandWithHost("203160", "/root/g/TombRaider.sh", true);
        assertEquals("--offline", offline[offline.length - 1]);
        assertEquals("--no-client", SteamClientPlanner.commandWithoutClient("203160", "/root/g/x")[7]);
    }
}
