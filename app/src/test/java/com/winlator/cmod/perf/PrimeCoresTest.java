package com.winlator.cmod.perf;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.winlator.cmod.gameprofile.GameProfile;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public class PrimeCoresTest {
    @Test
    public void thePrimeCoresAreLeftOutWhereverThePhoneHasThem() {
        assertEquals("8 Elite Gen 5", "0,1,2,3,4,5", PerformanceTuning.withoutPrimeCores(new long[]{762, 762, 762, 762, 762, 762, 1024, 1024, 0, 0}));
        assertEquals("one prime core", "0,1,2,3,4,5,6", PerformanceTuning.withoutPrimeCores(new long[]{300, 300, 700, 700, 700, 800, 800, 1024}));
        assertEquals("all alike: nothing to leave out", "", PerformanceTuning.withoutPrimeCores(new long[]{1024, 1024, 1024, 1024}));
        assertEquals("the phone does not say", "", PerformanceTuning.withoutPrimeCores(new long[32]));
    }

    @Test
    public void everyBeamNgVersionOnLinuxStartsWithoutThem() throws Exception {
        for (String id : new String[]{"beamng-drive", "beamng-drive-arm64"}) {
            GameProfile game = GameProfile.parse(new String(Files.readAllBytes(new File("src/main/assets/registry/games/" + id + ".json").toPath()), StandardCharsets.UTF_8));
            assertFalse(game.versions.isEmpty());
            for (GameProfile.Version version : game.versions) {
                GameProfile.Settings linux = game.effective(version, GameProfile.Platform.LINUX);
                assertEquals(id + " " + version.id, PerformanceTuning.NO_PRIME_CORES, linux.extras.get("cpuList"));
                assertEquals("0", linux.extras.get("perfPrimeCores"));
                String cores = linux.shortcutExtras().get("cpuList");
                assertTrue("a shortcut never gets the word itself: " + cores, cores == null || cores.matches("[0-9,]+"));
                assertFalse("the x64 Windows builds were not measured", game.effective(version, GameProfile.Platform.WINDOWS).extras.containsKey("cpuList"));
            }
        }
    }

    @Test
    public void aProfileCannotNameCoresByNumber() {
        GameProfile game = GameProfile.parse("{\"id\":\"x\",\"name\":\"X\",\"defaults\":{\"extras\":{\"cpuList\":\"0,1\",\"perfPriority\":\"1\"}},\"versions\":[]}");
        assertEquals("{perfPriority=1}", game.defaults.extras.toString());
    }
}
