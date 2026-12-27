package com.skynetemu.app.platform

import android.content.Context
import android.util.Log
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.ContainerManager
import com.winlator.cmod.linux.LinuxSession
import com.winlator.cmod.linux.LinuxSteamGames

/**
 * The shortcuts of the Steam flavor (moved from `ContainerManager.syncSteamShortcut`, behaviour unchanged). The games' shortcut sync
 * stays in `LinuxSteamGames` (it reads Steam's library files) and is reached through here.
 */
class SteamShortcutService : SteamShortcuts {
    /**
     * The Steam container has a shortcut for the Steam client that only the container owns: it is written here while Steam can run and
     * removed with the container (or when its runtime is gone), never by the user.
     */
    override fun syncClient(context: Context, container: Container, enabled: Boolean) {
        val file = ContainerManager.linuxShortcutFile(container, CLIENT_SHORTCUT)
        if (!enabled) {
            if (file.exists() && file.delete()) Log.d(TAG, "Removed the Steam shortcut")
            return
        }
        // Written once: what the app saves into it later (when it was last run) must survive the next sync.
        if (file.isFile) return
        ContainerManager.addLinuxShortcut(context, container, CLIENT_SHORTCUT, LinuxSession.STEAM_PROGRAM)
    }

    override fun syncGames(context: Context, container: Container?) {
        LinuxSteamGames.sync(context, container)
        SteamWindowsGames.sync(context, container)
    }

    companion object {
        private const val TAG = "ContainerManager"
        const val CLIENT_SHORTCUT = "Steam"
    }
}
