package com.skynetemu.app.steamhost

import android.content.Context
import android.util.Log
import com.skynetemu.app.steam.SteamErrors
import com.skynetemu.app.steamaccount.SteamAccounts
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import java.io.File
import java.io.IOException

/**
 * A Linux Steam game that uses the app's own Steam sign-in (shortcut extra `steamAppClient=1`, `steamOffline=1` for a host that starts offline): instead of
 * the Steam client, the session runs the app's Steam host beside the game (see SteamClientScript's `--host` branch). This stages what that needs in the
 * container's home: the host program, Valve's client libraries and the login.
 */
object SteamLinuxLaunch {
    private const val TAG = "SteamAppClient"

    @JvmStatic
    fun enabled(shortcut: Shortcut?): Boolean = shortcut != null &&
        (shortcut.getExtra(SteamAppClientLaunch.EXTRA) == "1" || com.skynetemu.app.steamlibrary.SteamCopies.of(shortcut).isNotEmpty())

    @JvmStatic
    fun offline(shortcut: Shortcut): Boolean = shortcut.getExtra(SteamAppClientLaunch.EXTRA_OFFLINE) == "1"

    /** Returns [message], reported as [reason]. */
    private fun refuse(reason: String, message: String): String {
        SteamErrors.report(SteamErrors.LAUNCH, reason, "platform=linux")
        return message
    }

    /** Stages the host in the container's home. Returns null when ready, else why the game cannot use the sign-in (shown to the person). */
    @JvmStatic
    fun prepare(context: Context, container: Container, shortcut: Shortcut): String? {
        val account = SteamAccounts.account(context) ?: return refuse("not_signed_in", "Sign in to Steam first (Settings > Steam).")
        val runtime = SteamAccounts.linuxRuntime(context)
        if (!runtime.isInstalled()) return refuse("no_runtime", "The Linux Steam runtime is not installed (Settings > Steam).")
        val steamFolder = File(container.linuxHomeDir, "Steam")
        val chosen = shortcut.getExtra(SteamAppClientLaunch.EXTRA_OFFLINE)
        val start = SteamOffline.decide(chosen, SteamOffline.hasNetwork(context), SteamOffline.savedLogin(steamFolder, account.steamId))
        if (start == SteamOffline.Start.NEVER_ONLINE) return refuse("never_online", SteamOffline.neverOnline(chosen))
        val offline = start == SteamOffline.Start.OFFLINE
        if (offline && chosen != "1") SteamOffline.tellNoNetwork(context)
        return try {
            val files = LinkedHashMap<String, java.io.File>()
            for (f in SteamLinuxRuntime.HOST.files + SteamLinuxRuntime.GAMES.files) files[f.path] = runtime.file(f.path)
            val folder = SteamLinuxHostFiles.stage(container.linuxHomeDir, files) { context.assets.open("steam/steamhost-linux-arm64").use { it.readBytes() } }
            // An offline host is never given the token (and a host without one starts offline).
            SteamHostFiles.writeLogin(folder, account.accountName, account.steamId, if (offline) null else account.refreshToken)
            Log.i(TAG, "Linux host staged in ${folder.path}" + if (offline) " (offline)" else "")
            val appId = com.skynetemu.app.steamlibrary.SteamGameShortcuts.appId(shortcut)
            SteamHostWatch.start(folder, offline, "linux", appId)
            // The game's Steam Cloud saves (the host's Steam folder is ~/Steam), unless the host starts offline.
            if (appId != 0L && !offline) {
                com.skynetemu.app.steamlibrary.SteamCloudLaunch.beforeGame(context, steamFolder, appId)
                com.skynetemu.app.steamlibrary.SteamCloudLaunch.afterGame(context, steamFolder, File(folder, "stop.txt"), appId)
            }
            null
        } catch (e: IOException) {
            Log.w(TAG, "cannot stage the Linux host", e)
            SteamErrors.report(SteamErrors.LAUNCH, e)
            "The Steam sign-in could not be prepared: " + (e.message ?: e.javaClass.simpleName)
        }
    }
}
