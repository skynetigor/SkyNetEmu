package com.skynetemu.app.steamlibrary

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.skynetemu.app.steamaccount.SteamAccounts
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

/**
 * The one Steam connection of the library and downloads, shared by the library screen and the download that goes on when the screen is closed. It is opened
 * when something needs it and closed when nothing does.
 */
object SteamLibraryHub {
    /** How long the connection stays open after its last user: a page that closes it and the install that opens it a moment later share one logon (Steam drops a quick reconnect). */
    private const val LINGER_MILLIS = 90_000L
    private var session: SteamLibrarySession? = null
    private var users = 0
    private var generation = 0
    private val timer = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { Thread(it, "steam-hub-linger").apply { isDaemon = true } }

    /** The shared session (opened now, which takes seconds: not on the main thread). Every call is paired with [release]. */
    @Synchronized
    @Throws(IOException::class)
    fun acquire(context: Context): SteamLibrarySession {
        val account = SteamAccounts.account(context) ?: throw IOException("You are not signed in to Steam.")
        generation++
        val open = session ?: openWithRetry(account.accountName, account.refreshToken).also { session = it }
        users++
        return open
    }

    /** One more try after a short wait: Steam sometimes drops the first connection made right after another one closed. */
    private fun openWithRetry(name: String, token: String): SteamLibrarySession = try {
        SteamLibrarySession.open(name, token)
    } catch (e: IOException) {
        if (e.message?.startsWith("Cannot reach") != true) throw e
        Thread.sleep(4000)
        SteamLibrarySession.open(name, token)
    }

    @Synchronized
    fun release() {
        if (users > 0) users--
        if (users == 0) {
            val mine = ++generation
            timer.schedule({ closeIfIdle(mine) }, LINGER_MILLIS, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }

    @Synchronized
    private fun closeIfIdle(expected: Int) {
        if (users == 0 && generation == expected) {
            session?.close()
            session = null
        }
    }
}

sealed interface InstallState {
    object Idle : InstallState
    class Running(val message: String, val done: Long, val total: Long) : InstallState
    class Done(val folder: File) : InstallState
    class Failed(val message: String) : InstallState
}

/** One download at a time, owned by the app (not by a screen): the library screen watches it, a foreground service keeps the process alive and shows it. */
object SteamDownloads {
    private const val TAG = "SteamDownloads"
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "steam-download-start").apply { isDaemon = true } }
    private val listeners = LinkedHashSet<(Long, InstallState) -> Unit>()
    @Volatile private var handle: DepotEngine.Handle? = null

    @Volatile var activeAppId: Long = 0; private set
    @Volatile var activeName: String = ""; private set
    @Volatile var state: InstallState = InstallState.Idle; private set

    fun isRunning(): Boolean = state is InstallState.Running

    /** Called on the main thread with the app id and the new state; the current state is delivered at once. */
    fun watch(listener: (Long, InstallState) -> Unit) {
        listeners.add(listener)
        if (activeAppId != 0L) listener(activeAppId, state)
    }

    fun unwatch(listener: (Long, InstallState) -> Unit) {
        listeners.remove(listener)
    }

    private fun publish(next: InstallState) {
        state = next
        val app = activeAppId
        main.post { for (l in ArrayList(listeners)) l(app, next) }
    }

    /** Starts the install of a planned game (no-op while another download runs). */
    fun start(context: Context, plan: SteamInstallPlan) {
        if (isRunning()) return
        val app = context.applicationContext
        SteamInstallPlanner.spaceProblem(plan)?.let { problem ->
            activeAppId = plan.info.appId; activeName = plan.info.name
            publish(InstallState.Failed(problem))
            return
        }
        activeAppId = plan.info.appId
        activeName = plan.info.name
        publish(InstallState.Running("Starting…", 0, plan.installBytes))
        ContextCompat.startForegroundService(app, Intent(app, SteamDownloadService::class.java))
        worker.execute {
            val account = SteamAccounts.account(app)
            val session = try {
                SteamLibraryHub.acquire(app)
            } catch (e: IOException) {
                publish(InstallState.Failed(e.message ?: "Cannot reach Steam."))
                return@execute
            }
            var last = 0L to plan.installBytes
            handle = SteamInstaller(session, account?.steamId ?: 0).install(plan, object : SteamInstaller.Listener {
                override fun onMessage(message: String) = publish(InstallState.Running(message, last.first, last.second))
                override fun onBytes(done: Long, total: Long) { last = done to total; publish(InstallState.Running("Downloading…", done, total)) }
                override fun onFinished(ok: Boolean, error: String?) {
                    handle = null
                    SteamLibraryHub.release()
                    publish(if (ok) InstallState.Done(plan.folder) else InstallState.Failed(error ?: "The download did not finish."))
                }
            })
        }
    }

    fun cancel() {
        handle?.cancel()
    }

    /** The service ended without a download finishing (the app was killed and restarted): nothing to show. */
    internal fun forgetIfIdle() {
        if (!isRunning()) Log.d(TAG, "idle")
    }
}
