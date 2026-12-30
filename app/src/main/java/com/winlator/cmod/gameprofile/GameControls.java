package com.winlator.cmod.gameprofile;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.preference.PreferenceManager;

import com.winlator.cmod.inputcontrols.InputControlsManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** Installs a game's controls without overwriting edits to a layout at the same revision. */
public final class GameControls {
    private static final String TAG = "GameControls";

    private GameControls() {}

    private static String revisionKey(String name) {
        return "game_controls_revision_" + name;
    }

    /** Whether the layout belongs to one game (a game's profile installed it). */
    public static boolean isGameLayout(Context context, String name) {
        return PreferenceManager.getDefaultSharedPreferences(context).contains(revisionKey(name));
    }

    private static void write(File target, byte[] bytes) throws java.io.IOException {
        File temp = File.createTempFile("controls-", ".tmp", target.getParentFile());
        try {
            Files.write(temp.toPath(), bytes);
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp.toPath());
        }
    }

    /** True when a profile file was written and the manager must reload. */
    public static boolean ensureInstalled(Context context, GameProfile.Controls controls) {
        if (controls == null) return false;
        boolean changed = false;
        try {
            File iconDir = new File(new File(context.getFilesDir(), "controls-icons"), controls.gameId);
            if (!controls.icons.isEmpty() && !iconDir.isDirectory() && !iconDir.mkdirs())
                throw new java.io.IOException("Cannot create " + iconDir);
            for (Map.Entry<String, byte[]> icon : controls.icons.entrySet()) {
                File target = new File(iconDir, icon.getKey() + ".png");
                if (!target.isFile() || !Arrays.equals(Files.readAllBytes(target.toPath()), icon.getValue()))
                    write(target, icon.getValue());
            }
            File[] iconFiles = iconDir.listFiles();
            if (iconFiles != null) for (File file : iconFiles) {
                String filename = file.getName();
                if (filename.endsWith(".png") && !controls.icons.containsKey(filename.substring(0, filename.length() - 4)))
                    Files.delete(file.toPath());
            }

            File dir = InputControlsManager.getProfilesDir(context);
            File[] files = dir.listFiles();
            int maxId = 4;
            Map<String, File> existing = new HashMap<>();
            Map<String, Integer> ids = new HashMap<>();
            if (files != null) for (File file : files) {
                if (!file.getName().endsWith(".icp")) continue;
                String filename = file.getName();
                if (filename.matches("controls-[0-9]+\\.icp")) {
                    try {
                        maxId = Math.max(maxId, Integer.parseInt(filename.substring(9, filename.length() - 4)));
                    } catch (NumberFormatException e) {
                        Log.w(TAG, "Invalid controls profile filename " + filename, e);
                    }
                }
                try {
                    JSONObject object = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
                    int id = object.optInt("id", 0);
                    maxId = Math.max(maxId, id);
                    existing.put(object.optString("name"), file);
                    ids.put(object.optString("name"), id);
                } catch (org.json.JSONException | java.io.IOException e) {
                    Log.w(TAG, "Cannot read controls profile " + file, e);
                }
            }
            SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(context);
            for (GameProfile.ControlLayout item : controls.layouts) {
                File target = existing.get(item.name);
                if (target != null && preferences.getInt(revisionKey(item.name), 0) >= controls.revision) continue;
                int id = target != null ? ids.get(item.name) : ++maxId;
                if (target == null) target = new File(dir, "controls-" + id + ".icp");
                JSONObject layout = new JSONObject(item.layout);
                JSONArray elements = layout.getJSONArray("elements");
                for (int i = 0; i < elements.length(); i++) {
                    JSONObject element = elements.getJSONObject(i);
                    if (element.has("icon")) {
                        element.put("customIconPath", new File(iconDir, element.getString("icon") + ".png").getAbsolutePath());
                        element.remove("icon");
                    }
                }
                layout.put("id", id);
                layout.put("name", item.name);
                write(target, layout.toString().getBytes(StandardCharsets.UTF_8));
                preferences.edit().putInt(revisionKey(item.name), controls.revision).apply();
                changed = true;
                Log.i(TAG, "Installed on-screen controls " + item.name + " (revision " + controls.revision + ")");
            }
            return changed;
        } catch (org.json.JSONException | java.io.IOException e) {
            Log.w(TAG, "Cannot install the on-screen controls for " + controls.gameId, e);
            return changed;
        }
    }
}
