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

    /**
     * A setting for the current session: the shortcut's own when it sets one, otherwise the container's, for a Linux and a Windows session
     * alike (a Windows shortcut has its own scaling and upscaler now). [linuxSession] stays in the signature for the callers.
     */
    @JvmStatic
    fun sessionSetting(shortcut: Shortcut?, container: Container?, @Suppress("UNUSED_PARAMETER") linuxSession: Boolean, name: String): String =
        linuxSetting(shortcut, container, name)
}
