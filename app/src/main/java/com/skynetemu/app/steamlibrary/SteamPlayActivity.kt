package com.skynetemu.app.steamlibrary

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.skynetemu.app.steamaccount.SteamAccounts

/**
 * Starts the default version of a Steam game, looked up when it is started: what the entries of the app icon's menu open. Anything that needs the person first (the sign-in, a
 * platform that is not set up, a problem) is on the game's page, so that opens instead.
 */
class SteamPlayActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val appId = intent.getLongExtra(EXTRA_APP_ID, 0)
        if (appId == 0L) return finish()
        Thread({
            val way = try { SteamGameLibrary.reload(this)[appId]?.default?.defaultWay } catch (e: RuntimeException) { null }
            val shortcut = way?.setup?.let { SteamGameLibrary.shortcut(this, it.path) }
            val ready = way != null && shortcut != null && (SteamAccounts.account(this) != null || !SteamGameLibrary.needsSignIn(this, way))
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (ready) SteamGameShortcuts.launch(this, shortcut!!) else startActivity(SteamNavigation.intent(this, appId))
                finish()
            }
        }, "steam-play").start()
    }

    companion object {
        private const val EXTRA_APP_ID = "steam_app_id"

        @JvmStatic
        fun intent(context: Context, appId: Long): Intent = Intent(context, SteamPlayActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra(EXTRA_APP_ID, appId)
    }
}
