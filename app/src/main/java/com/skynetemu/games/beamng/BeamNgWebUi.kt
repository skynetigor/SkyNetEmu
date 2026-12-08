package com.skynetemu.games.beamng

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException

/**
 * IMPURE EDGE STEP: installs the extension that serves BeamNG's own UI to the app's WebView (copied from the APK into the game's
 * `lua/ge/extensions`, only when it differs). Returns whether the extension is in place: the arguments that load it are added only then.
 */
internal object BeamNgWebUi {
    private const val TAG = "LinuxLiftedBionic"

    fun install(context: Context, program: File): Boolean {
        val game = program.parentFile?.parentFile
        val target = if (game == null) null else File(game, "lua/ge/extensions/skynetwebui.lua")
        if (target == null) return false
        try {
            context.assets.open("linux/skynetwebui.lua").use { input ->
                val data = input.readBytes()
                if (!target.isFile || !java.util.Arrays.equals(java.nio.file.Files.readAllBytes(target.toPath()), data)) {
                    target.parentFile.mkdirs()
                    java.nio.file.Files.write(target.toPath(), data)
                }
            }
            return true
        } catch (e: IOException) {
            Log.w(TAG, "Cannot install the UI extension: " + e.message)
            return false
        }
    }
}
