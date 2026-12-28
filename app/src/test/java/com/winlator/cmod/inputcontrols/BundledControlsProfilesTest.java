package com.winlator.cmod.inputcontrols;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;

/** The bundled on-screen controls profiles: every file reads, ids and names are unique, every binding is a known one. */
public class BundledControlsProfilesTest {
    private static final File DIR = new File("src/main/assets/inputcontrols/profiles");

    private static JSONObject read(File file) throws Exception {
        return new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
    }

    @Test public void everyBundledProfileIsReadableWithKnownBindings() throws Exception {
        Set<Integer> ids = new HashSet<>();
        Set<String> names = new HashSet<>();
        File[] files = DIR.listFiles((d, n) -> n.endsWith(".icp"));
        assertNotNull(files);
        for (File file : files) {
            JSONObject profile = read(file);
            assertTrue(file + ": id used twice", ids.add(profile.getInt("id")));
            assertTrue(file + ": name used twice", names.add(profile.getString("name")));
            JSONArray elements = profile.getJSONArray("elements");
            for (int i = 0; i < elements.length(); i++) {
                JSONArray bindings = elements.getJSONObject(i).getJSONArray("bindings");
                for (int b = 0; b < bindings.length(); b++) Binding.valueOf(bindings.getString(b));
            }
        }
    }

    /** The ETS2 profile follows BeamNG's Xbox layout: R2 accelerates, L2 brakes, the left stick only steers, A/X shift, B is the parking brake. */
    @Test public void ets2ProfileKeepsTheDrivingLayout() throws Exception {
        JSONObject profile = read(new File(DIR, "controls-5.icp"));
        assertEquals("ETS2 Gamepad", profile.getString("name"));
        JSONArray elements = profile.getJSONArray("elements");
        assertEquals("KEY_W", binding(elements, "R2"));
        assertEquals("KEY_S", binding(elements, "L2"));
        assertEquals("KEY_SHIFT_L", binding(elements, "A"));
        assertEquals("KEY_CTRL_L", binding(elements, "X"));
        assertEquals("KEY_SPACE", binding(elements, "B"));
        assertEquals("KEY_9", binding(elements, "Y"));
        for (int i = 0; i < elements.length(); i++) {
            JSONObject element = elements.getJSONObject(i);
            if (!"STICK".equals(element.getString("type"))) continue;
            JSONArray bindings = element.getJSONArray("bindings");
            if (!"KEY_D".equals(bindings.getString(1))) continue;
            assertEquals("NONE", bindings.getString(0));
            assertEquals("NONE", bindings.getString(2));
            assertEquals("KEY_A", bindings.getString(3));
        }
    }

    private static String binding(JSONArray elements, String text) throws Exception {
        for (int i = 0; i < elements.length(); i++) {
            JSONObject element = elements.getJSONObject(i);
            if (text.equals(element.getString("text"))) return element.getJSONArray("bindings").getString(0);
        }
        throw new AssertionError("no element " + text);
    }
}
