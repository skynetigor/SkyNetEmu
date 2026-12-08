package com.skynetemu.app.session

import android.content.SharedPreferences
import android.os.Handler

/**
 * The shortcut's playtime and play count (SharedPreferences "playtime_stats"): the elapsed time is added every second while the
 * session is in the foreground, and when it is left. Moved out of XServerDisplayActivity as it was.
 */
class PlaytimeTracker(private val handler: Handler) {

    private var startTime = 0L
    private var playtimePrefs: SharedPreferences? = null
    private var shortcutName: String? = null

    private val savePlaytimeRunnable: Runnable = object : Runnable {
        override fun run() {
            save()
            handler.postDelayed(this, SAVE_INTERVAL_MS)
        }
    }

    /** Starts counting and the periodic save. */
    fun start() {
        startTime = System.currentTimeMillis()
        handler.postDelayed(savePlaytimeRunnable, SAVE_INTERVAL_MS)
    }

    /** The statistics file and the name its keys use; set once the shortcut is known. */
    fun open(prefs: SharedPreferences) {
        playtimePrefs = prefs
    }

    fun setShortcutName(name: String?) {
        shortcutName = name
    }

    /** The session came back to the foreground. */
    fun resume() {
        startTime = System.currentTimeMillis()
        handler.postDelayed(savePlaytimeRunnable, SAVE_INTERVAL_MS)
    }

    /** Saves what has been played and stops the periodic save (pause, stop, exit). */
    fun saveAndStop() {
        save()
        handler.removeCallbacks(savePlaytimeRunnable)
    }

    private fun save() {
        val endTime = System.currentTimeMillis()
        var playtime = endTime - startTime

        if (playtime < 0) {
            playtime = 0
        }

        val prefs = playtimePrefs!!
        val editor = prefs.edit()
        val playtimeKey = shortcutName + "_playtime"

        val totalPlaytime = prefs.getLong(playtimeKey, 0) + playtime
        editor.putLong(playtimeKey, totalPlaytime)
        editor.apply()

        startTime = System.currentTimeMillis()
    }

    fun incrementPlayCount() {
        val prefs = playtimePrefs!!
        val editor = prefs.edit()
        val playCountKey = shortcutName + "_play_count"
        val playCount = prefs.getInt(playCountKey, 0) + 1
        editor.putInt(playCountKey, playCount)
        editor.apply()
    }

    private companion object {
        const val SAVE_INTERVAL_MS = 1000L
    }
}
