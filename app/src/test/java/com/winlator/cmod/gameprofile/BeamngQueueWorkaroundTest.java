package com.winlator.cmod.gameprofile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * BeamNG's Vulkan start-up needs three queues of the graphics family, which a driver offers only with the app's Vulkan layer raising the
 * count (SKY_VK_GRAPHICS_QUEUES). The shipped profile gives that setting to every Linux version from 0.28 up to 0.33 and leaves 0.34 and newer alone.
 */
public class BeamngQueueWorkaroundTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    private GameProfile profile() throws Exception {
        File file = new File("src/main/assets/registry/games/beamng-drive.json"); // Gradle runs from the module directory
        GameProfile profile = GameProfile.parse(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        assertNotNull(profile);
        return profile;
    }

    private GameVersionMatcher.Match detect(String version) throws Exception {
        File game = folder.newFolder();
        Files.write(new File(game, "integrity.json").toPath(), ("{\"format\": 1, \"version\": \"" + version + "\"}").getBytes(StandardCharsets.UTF_8));
        return GameVersionMatcher.detect(profile(), game, -1);
    }

    private void assertWorkaround(String version, String entry, boolean expected) throws Exception {
        GameProfile profile = profile();
        GameVersionMatcher.Match match = detect(version);
        assertNotNull(version, match);
        assertEquals(version, entry, match.version.id);
        String value = profile.effective(match.version, GameProfile.Platform.LINUX).env.get("SKY_VK_GRAPHICS_QUEUES");
        if (expected) assertEquals(version, "3", value);
        else assertNull(version, value);
    }

    @Test public void versions28To30UseTheSecondQueueWorkaround() throws Exception {
        for (String version : new String[]{"0.28.0.0", "0.28.2.0", "0.29.1.0", "0.30.2.0"}) assertWorkaround(version, "0.28", true);
    }

    @Test public void versions31To33UseTheSecondQueueWorkaround() throws Exception {
        for (String version : new String[]{"0.31.0.0", "0.32.4.0", "0.33.3.0"}) assertWorkaround(version, "0.31", true);
    }

    @Test public void version34IsLeftAlone() throws Exception {
        assertWorkaround("0.34.2.0", "0.34", false);
    }
}
