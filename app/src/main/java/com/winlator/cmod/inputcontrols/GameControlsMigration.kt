package com.winlator.cmod.inputcontrols

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.skynetemu.app.features.OverlayGamepadInput
import com.skynetemu.app.games.GameAdapters
import com.skynetemu.core.api.games.GameAdapter
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/**
 * Once: the layouts of a game used to be copied into the user's profiles, where every game showed them, and the choice for all games was stored as a
 * position in that list. The copies nobody changed go (the game brings them itself now); a changed one, or a duplicate of one, becomes a clone that
 * stays with its game; the position becomes a key.
 */
internal object GameControlsMigration {
    private const val INSTALLED = "game_controls_revision_"
    private const val OLD_POSITION = "selected_profile_index"
    private const val DONE = "controls_by_key"
    private const val VIRTUAL_GAMEPAD = "3"

    private class Entry(val file: File, val data: JSONObject, val text: String) {
        val id = data.optInt("id")
        val name: String = data.optString("name")
    }

    @JvmStatic
    @Synchronized
    fun run(context: Context) {
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        if (preferences.getBoolean(DONE, false)) return
        val entries = InputControlsManager.getProfilesDir(context).listFiles { file -> file.name.endsWith(".icp") }.orEmpty().mapNotNull { file ->
            try {
                val text = file.readText()
                Entry(file, JSONObject(text), text)
            } catch (e: JSONException) {
                Log.w("GameControls", "Cannot read the controls profile $file", e)
                null
            }
        }.sortedBy { it.id }
        val chosen = entries.filter { !it.name.lowercase().contains("template") }.getOrNull(preferences.getInt(OLD_POSITION, -1))
        var choice = chosen?.id?.toString()
        val icons = File(context.filesDir, "controls-icons")
        for (entry in entries) {
            val installed = preferences.contains(INSTALLED + entry.name)
            val game = (if (installed) byLayoutName(entry.name) else null) ?: byIcons(entry.data, icons)
            // A file the app installed starts with the layout; one that was saved from the editor starts with its id.
            val untouched = installed && !entry.text.trimStart().startsWith("{\"id\"")
            if (untouched) entry.file.delete()
            else if (game != null) {
                entry.data.put("game", game.id.value)
                if (installed) entry.data.put("replaces", entry.name).put("name", entry.name + " (edited)")
                ControlsCatalog.ownIcons(context, entry.data, entry.id, game.id.value)
                entry.file.writeText(entry.data.toString())
            } else continue
            if (entry === chosen) choice = VIRTUAL_GAMEPAD   // one game's layout is of no use in the others
        }
        icons.listFiles { file -> file.isDirectory && !file.name.startsWith("profile-") }.orEmpty().forEach { it.deleteRecursively() }
        preferences.edit {
            for (key in preferences.all.keys) if (key.startsWith(INSTALLED)) remove(key)
            remove(OLD_POSITION)
            if (choice != null) putString(OverlayGamepadInput.PREF_SELECTED_PROFILE, choice)
            putBoolean(DONE, true)
        }
    }

    private fun byLayoutName(name: String): GameAdapter? =
        GameAdapters.registry.all().firstOrNull { game -> game.controls()?.layouts.orEmpty().any { it.name == name || name in it.formerNames } }

    /** The game whose icons the profile uses: they were in a folder with the name of the game's profile. */
    private fun byIcons(data: JSONObject, icons: File): GameAdapter? {
        val elements = data.optJSONArray("elements") ?: return null
        for (i in 0 until elements.length()) {
            val folder = File(elements.getJSONObject(i).optString("customIconPath")).parentFile ?: continue
            if (folder.parentFile == icons) ControlsCatalog.ofProfile(folder.name)?.takeIf { it.controls() != null }?.let { return it }
        }
        return null
    }
}
