package com.skynetemu.app.steamlibrary

import android.content.Context
import android.util.Log
import com.skynetemu.app.steamaccount.SteamAccounts
import java.io.File

/**
 * Steam Cloud saves around a game started through the app's Steam host (see [SteamCloudSync]): before the game its saves are brought up to date, after it they are sent.
 * A cloud that cannot be reached never stops the game and never changes the saves.
 */
object SteamCloudLaunch {
    private const val TAG = "SteamCloudLaunch"
    private val lock = Any()

    /** One session of a game whose saves are still to be sent. */
    private class Watch(val app: Int, val folder: File, val stopFile: File) { @Volatile var done = false }

    /** The last session of each game. A new one takes its place: a quick restart is watched too. */
    private val watches = HashMap<Int, Watch>()

    /** Before the game starts (blocking: a few seconds). [steamFolder] holds the host's `userdata`. */
    @JvmStatic
    fun beforeGame(context: Context, steamFolder: File, appId: Long) {
        val app = appId.toInt()
        val account = SteamAccounts.account(context) ?: return
        val folder = SteamCloudSync.appFolder(steamFolder, account.steamId and 0xffffffffL, app)
        // Another version of the game ended a moment ago in another environment: its saves go up first, or this start would not see them.
        val pending = synchronized(watches) { watches[app] }
        if (pending != null && pending.folder != folder && pending.stopFile.exists()) send(context, pending)
        synchronized(lock) {
            SteamCloudSync.logged("Before the game $app", appId) { withSession(context) { SteamCloudSync(it, app, folder).beforeGame() } }
        }
    }

    /**
     * Sends the game's saves once it has ended: the session writes [stopFile] when the game is over. Runs in the background; if the app goes away first, the same files
     * are sent at the next start of the game (the rules there never take a newer save away).
     */
    @JvmStatic
    fun afterGame(context: Context, steamFolder: File, stopFile: File, appId: Long) {
        val app = appId.toInt()
        val account = SteamAccounts.account(context) ?: return
        val watch = Watch(app, SteamCloudSync.appFolder(steamFolder, account.steamId and 0xffffffffL, app), stopFile)
        synchronized(watches) { watches[app] = watch }
        val appContext = context.applicationContext
        Thread({
            try {
                val deadline = System.currentTimeMillis() + 24L * 3600 * 1000
                while (current(watch) && !stopFile.exists() && System.currentTimeMillis() < deadline) Thread.sleep(2000)
                if (!current(watch) || !stopFile.exists()) return@Thread
                Thread.sleep(12_000)   // the host ends and the game's last writes are done
                if (current(watch)) send(appContext, watch)
            } catch (e: InterruptedException) {
                Log.w(TAG, "Watching the game $app was interrupted")
            } finally {
                synchronized(watches) { if (watches[app] === watch) watches.remove(app) }
            }
        }, "steam-cloud-after-$app").apply { isDaemon = true }.start()
    }

    /** False once a newer session of the game took over (its start sent these saves) or they were sent. */
    private fun current(watch: Watch) = !watch.done && synchronized(watches) { watches[watch.app] === watch }

    private fun send(context: Context, watch: Watch) = synchronized(lock) {
        if (watch.done) return@synchronized
        watch.done = true
        SteamCloudSync.logged("After the game ${watch.app}", watch.app.toLong()) { withSession(context) { SteamCloudSync(it, watch.app, watch.folder).afterGame() } }
        Unit
    }

    private fun <T> withSession(context: Context, work: (SteamLibrarySession) -> T): T {
        val session = SteamLibraryHub.acquire(context)
        try { return work(session) } finally { SteamLibraryHub.release() }
    }
}
