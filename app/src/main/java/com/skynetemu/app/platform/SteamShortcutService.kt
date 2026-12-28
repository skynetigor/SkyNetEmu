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
     * The old Steam client (SteamOS's) had a shortcut that only the container owned. It is not needed any more (the app has its own Steam sign-in, downloads and launch):
     * it is removed here and never written again. Games installed through the old client keep their own shortcuts.
     */
    override fun removeClient(context: Context, container: Container) {
        val file = ContainerManager.linuxShortcutFile(container, CLIENT_SHORTCUT)
        if (file.exists() && file.delete()) Log.d(TAG, "Removed the Steam client shortcut")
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
