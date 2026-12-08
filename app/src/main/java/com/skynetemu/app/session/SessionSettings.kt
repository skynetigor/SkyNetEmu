package com.skynetemu.app.session

import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut

/** Reads and writes the per-game settings a running session shows in its sidebar; the callers pass what they hold. */
object SessionSettings {
    /** A Linux setting: the shortcut's own when it sets one, otherwise the container's. */
    @JvmStatic
    fun linuxSetting(shortcut: Shortcut?, container: Container?, name: String): String {
        val own = if (shortcut != null) shortcut.getExtra(name) else ""
        return if (own.isNotEmpty()) own else container!!.getExtra(name)
    }

    /** A setting for the current session: the Linux rules above for a Linux session, the container's value otherwise. */
    @JvmStatic
    fun sessionSetting(shortcut: Shortcut?, container: Container?, linuxSession: Boolean, name: String): String =
        if (linuxSession) linuxSetting(shortcut, container, name) else container!!.getExtra(name)

    /** Saves a setting of the in-game upscaler on the shortcut (or the container when there is no shortcut). */
    @JvmStatic
    fun saveUpscaleExtra(shortcut: Shortcut?, container: Container?, key: String, value: String) {
        if (shortcut != null) {
            shortcut.putExtra(key, value)
            shortcut.saveData()
        } else if (container != null) {
            container.putExtra(key, value)
            container.saveData()
        }
    }
}
