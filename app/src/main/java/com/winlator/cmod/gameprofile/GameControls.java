package com.winlator.cmod.gameprofile;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.preference.PreferenceManager;

import com.winlator.cmod.inputcontrols.InputControlsManager;

import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Puts the on-screen controls a game profile carries into the app's controls profiles, under the profile's name. A copy that is not there is
 * written (with a free id); a copy of an older revision is replaced; one of the same revision is left alone, so what the user changed in the
 * controls editor stays until the game profile brings a newer layout.
 */
public final class GameControls {
    private static final String TAG = "GameControls";

    private GameControls() {}

    private static String revisionKey(String name) {
        return "game_controls_revision_" + name;
    }

    /** True when a file was written (the manager must load the profiles again). */
    public static boolean ensureInstalled(Context context, GameProfile.Controls controls) {
        if (controls == null) return false;
        try {
            File dir = InputControlsManager.getProfilesDir(context);
            File[] files = dir.listFiles();
            int maxId = 0;
            File existing = null;
            int existingId = 0;
            if (files != null) {
                for (File file : files) {
                    if (!file.getName().endsWith(".icp")) continue;
                    try {
                        JSONObject object = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
                        int id = object.optInt("id", 0);
                        maxId = Math.max(maxId, id);
                        if (controls.name.equals(object.optString("name"))) {
                            existing = file;
                            existingId = id;
                        }
                    }
                    catch (Exception ignored) {
                        // not a profile this code can read: leave it alone
                    }
                }
            }
            SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(context);
            int installed = preferences.getInt(revisionKey(controls.name), 0);
            if (existing != null && installed >= controls.revision) return false;
            int id = existing != null ? existingId : Math.max(maxId, 4) + 1;
            File target = existing != null ? existing : new File(dir, "controls-" + id + ".icp");
            JSONObject layout = new JSONObject(controls.layout);
            layout.put("id", id);
            layout.put("name", controls.name);
            Files.write(target.toPath(), layout.toString().getBytes(StandardCharsets.UTF_8));
            preferences.edit().putInt(revisionKey(controls.name), controls.revision).apply();
            Log.i(TAG, "Installed the on-screen controls " + controls.name + " (revision " + controls.revision + ")");
            return true;
        }
        catch (Exception e) {
            Log.w(TAG, "Cannot install the on-screen controls " + controls.name, e);
            return false;
        }
    }
}
