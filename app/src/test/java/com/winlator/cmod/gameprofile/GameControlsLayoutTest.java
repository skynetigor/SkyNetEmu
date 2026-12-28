package com.winlator.cmod.gameprofile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;

/** The on-screen controls a game profile carries: ETS2's layout follows the BeamNG-style plan, every button is named, bad layouts are dropped. */
public class GameControlsLayoutTest {
    private static String ets2() throws Exception {
        return new String(Files.readAllBytes(new File("src/main/assets/registry/games/euro-truck-simulator-2.json").toPath()), StandardCharsets.UTF_8);
    }

    private static JSONArray elements(GameProfile.Controls controls) throws Exception {
        return new JSONObject(controls.layout).getJSONArray("elements");
    }

    private static String key(JSONArray elements, String text) throws Exception {
        for (int i = 0; i < elements.length(); i++) {
            JSONObject element = elements.getJSONObject(i);
            if (text.equals(element.getString("text"))) return element.getJSONArray("bindings").getString(0);
        }
        throw new AssertionError("no button " + text);
    }

    @Test public void ets2CarriesItsControls() throws Exception {
        GameProfile profile = GameProfile.parse(ets2());
        assertNotNull(profile);
        assertNotNull(profile.controls);
        assertEquals("ETS2 Gamepad", profile.controls.name);
        JSONArray elements = elements(profile.controls);
        assertEquals("KEY_W", key(elements, "ACCEL"));
        assertEquals("KEY_S", key(elements, "BRAKE"));
        assertEquals("KEY_SHIFT_L", key(elements, "GEAR +"));
        assertEquals("KEY_CTRL_L", key(elements, "GEAR -"));
        assertEquals("KEY_SPACE", key(elements, "P-BRAKE"));
        assertEquals("KEY_9", key(elements, "CAMERA"));
        assertEquals("KEY_L", key(elements, "LIGHTS"));
        assertEquals("KEY_M", key(elements, "MAP"));
        assertEquals("KEY_ESC", key(elements, "MENU"));
    }

    @Test public void everyButtonIsNamedAndNamesAreDistinct() throws Exception {
        JSONArray elements = elements(GameProfile.parse(ets2()).controls);
        Set<String> names = new HashSet<>();
        for (int i = 0; i < elements.length(); i++) {
            JSONObject element = elements.getJSONObject(i);
            if (!"BUTTON".equals(element.getString("type"))) continue;
            String text = element.getString("text");
            assertTrue("a button without a name", !text.trim().isEmpty());
            assertTrue("name used twice: " + text, names.add(text));
        }
    }

    @Test public void theLeftStickOnlySteers() throws Exception {
        JSONArray elements = elements(GameProfile.parse(ets2()).controls);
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

    @Test public void aLayoutWithAnUnknownBindingIsDropped() throws Exception {
        String text = ets2().replace("\"KEY_W\"", "\"KEY_NOPE\"");
        GameProfile profile = GameProfile.parse(text);
        assertNotNull(profile);
        assertNull(profile.controls);
    }
}
