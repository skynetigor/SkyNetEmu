package com.winlator.cmod.linux;

import static com.winlator.cmod.testing.Fixtures.container;
import static com.winlator.cmod.testing.Fixtures.scrub;
import static com.winlator.cmod.testing.Fixtures.shortcut;
import static org.junit.Assert.assertNotNull;

import com.winlator.cmod.container.Container;
import com.winlator.cmod.container.Shortcut;
import com.winlator.cmod.gameprofile.GameProfile;
import com.winlator.cmod.gameprofile.GameProfiles;
import com.winlator.cmod.testing.Golden;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A Context-taking entry point characterised on the JVM: the Context parameter of GameProfiles.resolve and
 * LinuxUpscale.apply is never dereferenced on this path, so null is enough. Everything else is real.
 */
public class LinuxUpscaleEnvGoldenTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void sgsr2EnvironmentForLiftedBeamNg039() throws Exception {
        File work = tmp.getRoot();
        StringBuilder out = new StringBuilder();
        // x86-64 BeamNG 0.39 under FEX: the capability needs nothing from the game folder.
        run(out, work, "beamng-drive", "/storage/emulated/0/Games/BeamNG", false);
        // Lifted ARM64 BeamNG 0.39: only a payload carrying the upscaler marker provides "temporal".
        run(out, work, "beamng-drive-arm64", "/root/games/BeamNG", false);
        run(out, work, "beamng-drive-arm64", "/root/games/BeamNG", true);
        Golden.check("LinuxUpscale.apply", scrub(out.toString(), work));
    }

    private static void run(StringBuilder out, File work, String game, String root, boolean withMarker) throws Exception {
        String text = new String(Files.readAllBytes(new File("src/main/assets/registry/games/" + game + ".json").toPath()), StandardCharsets.UTF_8);
        GameProfile profile = GameProfile.parse(text);
        assertNotNull(profile);
        Container container = container(new File(work, "c1"), 1, true);

        String[][] cases = {
                {"default-resolution", "", "", ""},
                {"1280x720-fit-noaa", "1280x720", "fit", "none"},
                {"1600x900-stretch-fxaa", "1600x900", "stretch", "fxaa"},
        };
        out.append("##### ").append(game).append(" root=").append(root).append(" marker=").append(withMarker).append('\n');
        if (withMarker) {
            File marker = new File(container.getLinuxHomeDir(), root.substring("/root/".length()) + "/" + LinuxUpscale.PAYLOAD_MARKER);
            marker.getParentFile().mkdirs();
            Files.write(marker.toPath(), "skynet-upscaler sgsr2-temporal v1\n".getBytes(StandardCharsets.UTF_8));
        }
        for (String[] k : cases) {
            Map<String, String> extras = new LinkedHashMap<>();
            extras.put("graphicsFilterMode", String.valueOf(LinuxUpscale.MODE_SGSR2));
            extras.put("gameRoot", root);
            extras.put("screenSize", "1920x1200");
            if (!k[1].isEmpty()) extras.put(LinuxUpscale.GAME_RESOLUTION, k[1]);
            if (!k[2].isEmpty()) extras.put(LinuxUpscale.ASPECT, k[2]);
            if (!k[3].isEmpty()) extras.put(LinuxUpscale.ANTIALIAS, k[3]);
            Shortcut shortcut = shortcut(container, new File(work, "desktop"), k[0] + "-" + game, "/root/BeamNG.drive.x64", extras);
            GameProfiles.Effective effective = GameProfiles.resolve(null, container, shortcut, profile, "0.39", "", root);
            LinuxLaunchOptions options = LinuxLaunchOptions.parse("FOO=1 %command% -x");
            LinuxUpscale.apply(null, container, shortcut, effective, options);
            out.append("== ").append(k[0]).append("\n  describe=").append(LinuxUpscale.describe(shortcut, container))
                    .append("\n  capabilities=[").append(LinuxUpscale.capabilities(shortcut, container, effective)).append("]")
                    .append("\n  profile env=").append(effective.env).append(" args=").append(effective.args)
                    .append("\n  options env=").append(options.env).append(" wrapper=").append(options.wrapper).append(" args=").append(options.args).append('\n');
        }
    }
}
