package com.skynetemu.app.steamhost

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import java.io.File

/**
 * Whether a game's Steam host starts online or offline. Offline the account is not signed in to Steam's servers: a game finds a running Steam from what an
 * earlier online start saved in the host's Steam folder (the licenses and Steam's offline ticket), and a game on another device of the account goes on.
 */
object SteamOffline {
    enum class Start { ONLINE, OFFLINE, NEVER_ONLINE }

    /** [chosen] is the shortcut's setting ("1" is offline); without a network there is no other way to start. */
    fun decide(chosen: String, hasNetwork: Boolean, savedLogin: Boolean): Start = when {
        chosen != "1" && hasNetwork -> Start.ONLINE
        savedLogin -> Start.OFFLINE
        else -> Start.NEVER_ONLINE
    }

    /** What an online start leaves for this account in the host's [steamFolder]. Each environment has its own folder, so each needs one online start. */
    fun savedLogin(steamFolder: File, steamId: Long): Boolean =
        File(steamFolder, "config/config.vdf").isFile && File(steamFolder, "userdata/${steamId and 0xffffffffL}/config/licensecache").isFile

    fun neverOnline(chosen: String): String =
        (if (chosen == "1") "Offline mode is on, but" else "There is no internet connection, and") +
            " Steam has not been online for this game's environment yet. Start the game once with internet and offline mode off; after that it starts offline too."

    /** Any network counts: whether it reaches Steam shows when the host tries, and then it goes offline by itself. */
    fun hasNetwork(context: Context): Boolean = try {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        manager?.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (e: RuntimeException) {
        true
    }

    fun tellNoNetwork(context: Context) {
        val app = context.applicationContext
        Handler(Looper.getMainLooper()).post { Toast.makeText(app, "No internet: Steam starts offline for this game.", Toast.LENGTH_LONG).show() }
    }
}
