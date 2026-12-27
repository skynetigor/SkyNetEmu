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
        val open = session ?: try {
            openWithRetry(account.accountName, account.refreshToken).also { session = it }
        } catch (e: SessionEndedException) {
            SteamTab.markSessionEnded()
            throw e
        }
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
    /** [bytesPerSecond] 0 and [etaSeconds] -1 while unknown; the time taken is [startedAtMillis] to now (the page ticks it). */
    class Running(
        val message: String, val done: Long, val total: Long,
        val bytesPerSecond: Long = 0, val etaSeconds: Long = -1, val startedAtMillis: Long = 0,
    ) : InstallState
    class Done(val folder: File, val elapsedSeconds: Long = 0) : InstallState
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

    /** The same, for screens that draw it (the Steam tab's tiles): the app id and its state. */
    val flow = kotlinx.coroutines.flow.MutableStateFlow<Pair<Long, InstallState>>(0L to InstallState.Idle)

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
        flow.value = app to next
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
        val startedAt = System.currentTimeMillis()
        val stats = DownloadStats(startedAt)
        publish(InstallState.Running("Starting…", 0, plan.installBytes, 0, -1, startedAt))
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
            var tool = ""
            fun running(message: String) = InstallState.Running(if (tool.isEmpty()) message else "$tool: $message", last.first, last.second, stats.bytesPerSecond, stats.etaSeconds, startedAt)
            fun finish(ok: Boolean, error: String?) {
                handle = null
                SteamLibraryHub.release()
                publish(if (ok) InstallState.Done(plan.folder, stats.elapsedSeconds(System.currentTimeMillis())) else InstallState.Failed(error ?: "The download did not finish."))
            }
            val owner = account?.steamId ?: 0
            handle = SteamInstaller(session, owner).install(plan, object : SteamInstaller.Listener {
                override fun onMessage(message: String) = publish(running(message))
                override fun onBytes(done: Long, total: Long) {
                    last = done to total
                    stats.update(System.currentTimeMillis(), done, total)
                    publish(running("Downloading…"))
                }
                override fun onFinished(ok: Boolean, error: String?) {
                    if (ok && plan.info.appId == SteamLinuxTools.SCOUT_APP) SteamLinuxTools.restoreLinks(plan.folder)
                    val toolLibrary = SteamLinuxTools.library(app)
                    if (!ok || plan.platform != "linux" || toolLibrary == null || SteamLinuxTools.scoutInstalled(toolLibrary)) return finish(ok, error)
                    // A Linux game also needs Valve's scout runtime (the old 32-bit libraries games were built against): downloaded once, after the game.
                    worker.execute {
                        tool = "Steam Linux Runtime"
                        last = 0L to 0L
                        publish(running("Preparing…"))
                        val scout = try {
                            SteamLinuxTools.planScout(session, toolLibrary)
                        } catch (e: IOException) {
                            return@execute finish(false, "The game is installed, but the Steam Linux Runtime it needs could not be read: " + (e.message ?: "Steam did not answer."))
                        }
                        if (scout is SteamInstallRefusal) return@execute finish(false, "The game is installed, but the Steam Linux Runtime it needs cannot be installed: ${scout.reason}")
                        handle = SteamInstaller(session, owner).install(scout as SteamInstallPlan, object : SteamInstaller.Listener {
                            override fun onMessage(message: String) = publish(running(message))
                            override fun onBytes(done: Long, total: Long) {
                                last = done to total
                                stats.update(System.currentTimeMillis(), done, total)
                                publish(running("Downloading…"))
                            }
                            override fun onFinished(ok: Boolean, error: String?) {
                                if (ok) SteamLinuxTools.restoreLinks(SteamLinuxTools.scoutFolder(toolLibrary))
                                finish(ok, if (ok) null else "The game is installed, but the Steam Linux Runtime it needs did not download: ${error ?: "unknown error"}")
                            }
                        })
                    }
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
