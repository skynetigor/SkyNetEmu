package com.winlator.cmod.gameprofile;

import static org.junit.Assert.assertNotNull;

import com.winlator.cmod.testing.Golden;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

/**
 * Reads every registry game file shipped in app/src/main/assets/registry/games with the production parser and records the
 * effective settings of each version and platform. A registry edit that changes launch behaviour changes a golden file.
 */
public class GameProfileRegistryGoldenTest {
    private static final File GAMES = new File("src/main/assets/registry/games"); // Gradle runs from the module directory

    private static void settings(StringBuilder out, String label, GameProfile.Settings s) {
        out.append("    ").append(label).append(": executable=").append(s.executable)
                .append(" args=").append(s.args)
                .append(" env=").append(s.env)
                .append(" resolution=").append(s.resolution)
                .append(" extras=").append(s.extras)
                .append(" noSteam=").append(s.noSteam == null ? "none" : s.noSteam.enabled + "/" + s.noSteam.arg)
                .append(" userData=").append(s.userData == null ? "none" : s.userData.arg + " " + s.userData.links)
                .append('\n');
    }

    @Test
    public void everyShippedGameProfile() throws Exception {
        File[] files = GAMES.listFiles((dir, name) -> name.endsWith(".json"));
        assertNotNull("registry games folder", files);
        Arrays.sort(files);
        StringBuilder out = new StringBuilder();
        for (File file : files) {
            GameProfile game = GameProfile.parse(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            assertNotNull(file.getName(), game);
            out.append("game ").append(game.id).append(" \"").append(game.name).append("\" steam=").append(game.steamAppId)
                    .append(" installDir=").append(game.steamInstallDir).append('\n')
                    .append("  windowsExecutables=").append(game.windowsExecutables).append('\n')
                    .append("  linuxExecutables=").append(game.linuxExecutables).append('\n');
            List<GameProfile.Version> versions = game.versions;
            out.append("  default=").append(game.defaultVersion() == null ? "none" : game.defaultVersion().id).append('\n');
            for (GameProfile.Platform platform : GameProfile.Platform.values()) {
                out.append("  [").append(platform).append("] without a version\n");
                settings(out, "effective", game.effective(null, platform));
                for (GameProfile.Version v : versions) {
                    out.append("  [").append(platform).append("] version ").append(v.id).append(" status=").append(v.status)
                            .append(" containers=").append(v.containers).append('\n');
                    settings(out, "effective", game.effective(v, platform));
                }
            }
        }
        Golden.check("GameProfile.registry", out.toString());
    }

    @Test
    public void indexListsOnlyExistingGameFiles() throws Exception {
        String index = new String(Files.readAllBytes(new File("src/main/assets/registry/games.json").toPath()), StandardCharsets.UTF_8);
        org.json.JSONArray games = new org.json.JSONObject(index).getJSONArray("games");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < games.length(); i++) {
            org.json.JSONObject g = games.getJSONObject(i);
            out.append(g.getString("id")).append(" steamAppId=").append(g.optLong("steamAppId", 0))
                    .append(" file=").append(new File("src/main/assets/registry/" + g.getString("config")).isFile()).append('\n');
        }
        Golden.check("GameProfile.index", out.toString());
    }
}
