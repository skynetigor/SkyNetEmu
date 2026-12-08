package com.skynetemu.app.session

import android.util.Log
import java.io.BufferedReader
import java.io.File
import java.io.FileReader
import java.io.IOException

/** Reads the few values the session start needs from a shortcut's .desktop file, and parses boolean shortcut values. */
object DesktopFileReader {
    private const val TAG = "XServerDisplayActivity"

    /** The `container_id:` line of the file, or 0 when the file or the line is missing or unreadable. */
    @JvmStatic
    fun containerId(desktopFile: File): Int {
        var containerId = 0
        if (desktopFile.exists()) {
            try {
                BufferedReader(FileReader(desktopFile)).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.startsWith("container_id:")) {
                            containerId = line.split(":")[1].trim().toInt()
                            break
                        }
                    }
                }
            } catch (e: IOException) {
                Log.e(TAG, "Error parsing container_id from .desktop file", e)
            } catch (e: NumberFormatException) {
                Log.e(TAG, "Error parsing container_id from .desktop file", e)
            }
        }
        return containerId
    }

    /** The `Name=` line of the file, or an empty string when the file or the line is missing or unreadable. */
    @JvmStatic
    fun shortcutName(desktopFile: File): String {
        var shortcutName = ""
        if (desktopFile.exists()) {
            try {
                BufferedReader(FileReader(desktopFile)).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.startsWith("Name=")) {
                            shortcutName = line.split("=")[1].trim()
                            break
                        }
                    }
                }
            } catch (e: IOException) {
                Log.e(TAG, "Error reading shortcut name from .desktop file", e)
            }
        }
        return shortcutName
    }

    /** True for "true" (any case), "1" and "yes" (any case). */
    @JvmStatic
    fun parseBoolean(value: String?): Boolean =
        "true".equals(value, ignoreCase = true) || "1" == value || "yes".equals(value, ignoreCase = true)
}
