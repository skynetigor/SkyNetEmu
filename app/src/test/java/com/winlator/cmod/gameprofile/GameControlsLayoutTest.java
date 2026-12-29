package com.winlator.cmod.gameprofile;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

public class GameControlsLayoutTest {
    private static String ets2() throws Exception {
        return new String(Files.readAllBytes(new File("src/main/assets/registry/games/euro-truck-simulator-2.json").toPath()), StandardCharsets.UTF_8);
    }

    private static Map<String, JSONObject> elements(GameProfile.ControlLayout layout) throws Exception {
        JSONArray array = new JSONObject(layout.layout).getJSONArray("elements");
        Map<String, JSONObject> result = new HashMap<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.getJSONObject(i);
            assertNull("duplicate icon", result.put(item.getString("icon"), item));
        }
        return result;
    }

    @Test public void layoutsHaveResolvedIconsAndPinnedBindings() throws Exception {
        GameProfile.Controls controls = GameProfile.parse(ets2()).controls;
        assertNotNull(controls);
        assertEquals("ETS2 Racing (arrows)", controls.name);
        assertEquals(2, controls.layouts.size());
        Map<String, String> expected = new HashMap<>();
        expected.put("accel", "KEY_W"); expected.put("brake", "KEY_S");
        expected.put("gear_up", "KEY_SHIFT_L"); expected.put("gear_down", "KEY_CTRL_L");
        expected.put("handbrake", "KEY_SPACE"); expected.put("camera", "KEY_9");
        expected.put("blink_l", "KEY_BRACKET_LEFT"); expected.put("blink_r", "KEY_BRACKET_RIGHT");
        expected.put("horn", "KEY_H"); expected.put("engine", "KEY_E");
        expected.put("lights", "KEY_L"); expected.put("beam", "KEY_K");
        expected.put("wipers", "KEY_P"); expected.put("cruise", "KEY_C");
        expected.put("map", "KEY_M"); expected.put("menu", "KEY_ESC");
        expected.put("enter", "KEY_ENTER"); expected.put("trailer", "KEY_T");
        expected.put("hazard", "KEY_F");
        Map<String, JSONObject> wheel = elements(controls.layouts.get(0));
        Map<String, JSONObject> arrows = elements(controls.layouts.get(1));
        for (Map.Entry<String, JSONObject> entry : wheel.entrySet())
            assertTrue(entry.getKey(), controls.icons.containsKey(entry.getKey()));
        for (Map.Entry<String, JSONObject> entry : arrows.entrySet())
            assertTrue(entry.getKey(), controls.icons.containsKey(entry.getKey()));
        for (Map.Entry<String, String> entry : expected.entrySet()) {
            assertEquals(entry.getValue(), wheel.get(entry.getKey()).getJSONArray("bindings").getString(0));
            assertEquals(wheel.get(entry.getKey()).toString(), arrows.get(entry.getKey()).toString());
        }
        assertEquals("TALL_RECT", wheel.get("accel").getString("shape"));
        assertEquals("TALL_RECT", wheel.get("brake").getString("shape"));
        assertEquals("NONE,KEY_D,NONE,KEY_A", join(wheel.get("wheel").getJSONArray("bindings")));
        assertTrue(wheel.get("wheel").getBoolean("iconRotates"));
        assertEquals("KEY_A", arrows.get("steer_left").getJSONArray("bindings").getString(0));
        assertEquals("KEY_D", arrows.get("steer_right").getJSONArray("bindings").getString(0));
        assertEquals("TRACKPAD", wheel.get("look").getString("type"));
        assertEquals("MOUSE_RIGHT_BUTTON", wheel.get("look").getString("holdButton"));
        assertEquals("MOUSE_MOVE_UP,MOUSE_MOVE_RIGHT,MOUSE_MOVE_DOWN,MOUSE_MOVE_LEFT", join(wheel.get("look").getJSONArray("bindings")));
        assertEquals(wheel.get("look").toString(), arrows.get("look").toString());
    }

    private static String join(JSONArray items) throws Exception {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < items.length(); i++) {
            if (i != 0) text.append(',');
            text.append(items.getString(i));
        }
        return text.toString();
    }

    @Test public void malformedGroupsAreDropped() throws Exception {
        JSONObject root = new JSONObject(ets2());
        JSONObject controls = root.getJSONObject("controls");
        controls.getJSONObject("icons").put("wheel", "not-base64");
        assertNull(GameProfile.parse(root.toString()).controls);

        root = new JSONObject(ets2());
        root.getJSONObject("controls").getJSONObject("icons").remove("wheel");
        assertNull(GameProfile.parse(root.toString()).controls);

        root = new JSONObject(ets2());
        root.getJSONObject("controls").getJSONArray("layouts").getJSONObject(0).put("default", true);
        assertNull(GameProfile.parse(root.toString()).controls);

        root = new JSONObject(ets2());
        JSONObject item = root.getJSONObject("controls").getJSONArray("layouts").getJSONObject(0)
                .getJSONObject("layout").getJSONArray("elements").getJSONObject(0);
        item.getJSONArray("bindings").put(0, "KEY_NOPE");
        assertNull(GameProfile.parse(root.toString()).controls);
    }

    @Test public void legacySingleLayoutStillLoads() throws Exception {
        JSONObject root = new JSONObject(ets2());
        JSONObject group = root.getJSONObject("controls");
        JSONObject entry = group.getJSONArray("layouts").getJSONObject(0);
        JSONArray items = entry.getJSONObject("layout").getJSONArray("elements");
        for (int i = 0; i < items.length(); i++) items.getJSONObject(i).remove("icon");
        entry.put("revision", 2);
        root.put("controls", entry);
        GameProfile.Controls controls = GameProfile.parse(root.toString()).controls;
        assertNotNull(controls);
        assertEquals(1, controls.layouts.size());
        assertEquals("ETS2 Racing (wheel)", controls.name);
    }
}
