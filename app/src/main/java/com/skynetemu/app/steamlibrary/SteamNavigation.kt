package com.skynetemu.app.steamlibrary

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.winlator.cmod.MainActivity

/**
 * Opening a Steam game's page from outside the Library (a download's notification): the intent carries the app id, the activity stores it, and the Library takes it
 * when it is on screen and shows the game's page (the installed game's details when it is installed, else the page with the install and its progress).
 */
object SteamNavigation {
    private const val EXTRA_APP_ID = "steam_open_app_id"
    @Volatile private var pending = 0L

    /** An intent that opens [appId]'s page in the app (a request code per game keeps the extras of one notification from replacing another's). */
    @JvmStatic
    fun pendingIntent(context: Context, appId: Long): PendingIntent {
        return PendingIntent.getActivity(context, (appId and 0x7fffffff).toInt(), intent(context, appId), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun intent(context: Context, appId: Long): Intent = Intent(context, MainActivity::class.java)
        .putExtra(EXTRA_APP_ID, appId)
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    /** Called by the activity with each intent it gets. */
    @JvmStatic
    fun fromIntent(intent: Intent?) {
        val id = intent?.getLongExtra(EXTRA_APP_ID, 0L) ?: 0L
        if (id != 0L) {
            pending = id
            intent?.removeExtra(EXTRA_APP_ID)
        }
    }

    /** The app id a notification asked for, once (0 when none). */
    @JvmStatic
    fun take(): Long = pending.also { pending = 0 }
}
