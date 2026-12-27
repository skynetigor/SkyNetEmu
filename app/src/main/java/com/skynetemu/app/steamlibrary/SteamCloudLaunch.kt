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
    private val watching = HashSet<Int>()

    /** Before the game starts (blocking: a few seconds). [steamFolder] holds the host's `userdata`. */
    @JvmStatic
    fun beforeGame(context: Context, steamFolder: File, appId: Long) {
        val app = appId.toInt()
        val account = SteamAccounts.account(context) ?: return
        synchronized(lock) {
            SteamCloudSync.logged("Before the game $app") {
                val session = SteamLibraryHub.acquire(context)
                try {
                    SteamCloudSync(session, app, SteamCloudSync.appFolder(steamFolder, account.steamId and 0xffffffffL, app)).beforeGame()
                } finally {
                    SteamLibraryHub.release()
                }
            }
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
        synchronized(lock) { if (!watching.add(app)) return }
        val appContext = context.applicationContext
        Thread({
            try {
                val deadline = System.currentTimeMillis() + 24L * 3600 * 1000
                while (!stopFile.exists() && System.currentTimeMillis() < deadline) Thread.sleep(2000)
                if (!stopFile.exists()) return@Thread
                Thread.sleep(12_000)   // the host ends and the game's last writes are done
                synchronized(lock) {
                    SteamCloudSync.logged("After the game $app") {
                        val session = SteamLibraryHub.acquire(appContext)
                        try {
                            SteamCloudSync(session, app, SteamCloudSync.appFolder(steamFolder, account.steamId and 0xffffffffL, app)).afterGame()
                        } finally {
                            SteamLibraryHub.release()
                        }
                    }
                }
            } catch (e: InterruptedException) {
                Log.w(TAG, "Watching the game $app was interrupted")
            } finally {
                synchronized(lock) { watching.remove(app) }
            }
        }, "steam-cloud-after-$app").apply { isDaemon = true }.start()
    }
}
