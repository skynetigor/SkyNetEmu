package com.winlator.cmod.linux;

import static com.winlator.cmod.testing.Fixtures.container;
import static com.winlator.cmod.testing.Fixtures.scrub;

import com.winlator.cmod.container.Container;
import com.winlator.cmod.testing.Golden;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** LinuxSession.programCommand for programs that need neither an emulator nor a registry lookup: Context is null. */
public class LinuxSessionProgramCommandGoldenTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static String sha(String text) throws Exception {
        byte[] d = java.security.MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (int i = 0; i < 6; i++) hex.append(String.format("%02x", d[i]));
        return hex.toString();
    }

    @Test
    public void scriptAndSteamCommands() throws Exception {
        File work = tmp.getRoot();
        Container c = container(new File(work, "c1"), 1, true);
        File script = new File(c.getLinuxHomeDir(), "games/run.sh");
        script.getParentFile().mkdirs();
        Files.write(script.toPath(), "#!/bin/bash\necho hi\n".getBytes(StandardCharsets.UTF_8));
        String[] programs = {"/root/games/run.sh", LinuxSession.STEAM_PROGRAM, LinuxSession.STEAM_GAME_PREFIX + "570", LinuxSession.STEAM_GAME_PREFIX + "x"};
        String[] options = {null, "FOO=1 BAR='a b' taskset -c 4-7 %command% -windowed 'two words'"};
        StringBuilder out = new StringBuilder();
        for (String program : programs) {
            for (String o : options) {
                out.append("== ").append(program).append(" options=").append(o).append('\n');
                String[] command = LinuxSession.programCommand(null, c, program, o);
                for (int i = 0; i < command.length; i++) out.append(String.format("  [%d] %s%n", i, command[i].length() > 90 ? command[i].substring(0, 90) + "...(" + command[i].length() + " chars, sha256 " + sha(command[i]) + ")" : command[i]));
            }
        }
        Golden.check("LinuxSession.programCommand", scrub(out.toString(), work));
    }
}
