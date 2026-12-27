package com.skynetemu.app.steamlibrary

import android.content.Context
import com.skynetemu.app.downloads.DownloadCenter
import com.skynetemu.app.downloads.DownloadEntry
import com.skynetemu.app.downloads.DownloadProvider
import com.skynetemu.app.downloads.DownloadState
import com.skynetemu.app.downloads.DownloadTask
import com.skynetemu.app.steamaccount.SteamAccounts
import java.io.IOException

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

/** What the Steam pages show of a game's install: derived from the entry the download center holds for it ([SteamDownloads.installState]). */
sealed interface InstallState {
    object Idle : InstallState
    object Queued : InstallState
    /** [bytesPerSecond] 0 and [etaSeconds] -1 while unknown; the time taken is [startedAtMillis] to now (the page ticks it). */
    class Running(
        val message: String, val done: Long, val total: Long,
        val bytesPerSecond: Long = 0, val etaSeconds: Long = -1, val startedAtMillis: Long = 0,
    ) : InstallState {
        /** Comparing the files already on the device with the game's, nothing fetched yet. */
        val checking: Boolean get() = done == 0L && message.startsWith("Validating")
    }
    class Done(val folder: java.io.File, val elapsedSeconds: Long = 0, val note: String = "") : InstallState
    class Failed(val message: String) : InstallState
}

/** Steam's side of the download center: Steam games are [com.skynetemu.app.downloads.DownloadTask]s of the one queue the whole app shares. */
object SteamDownloads {
    const val PROVIDER = "Steam"

    fun id(appId: Long) = "steam:$appId"

    /** Puts a planned game in the download queue (false when it is already there). The space it needs is checked when its turn comes. */
    fun start(context: Context, plan: SteamInstallPlan): Boolean = DownloadCenter.enqueue(context, SteamDownloadTask(plan))

    fun cancel(appId: Long) = DownloadCenter.cancel(id(appId))

    /** The game waits or downloads. */
    fun isActive(appId: Long): Boolean = DownloadCenter.isActive(id(appId))

    /** Some Steam game waits or downloads. */
    fun anyActive(): Boolean = DownloadCenter.entries.value.any { it.provider == PROVIDER && !it.state.finished }

    /** What to show on the page of [appId] given the queue. An entry kept from an earlier run (no task) says nothing about this one. */
    fun installState(entries: List<DownloadEntry>, appId: Long): InstallState {
        val entry = entries.firstOrNull { it.id == id(appId) } ?: return InstallState.Idle
        return when (val s = entry.state) {
            DownloadState.Queued -> InstallState.Queued
            is DownloadState.Running -> InstallState.Running(s.message, s.done, s.total, s.bytesPerSecond, s.etaSeconds, s.startedAtMillis)
            is DownloadState.Done -> (entry.task as? SteamDownloadTask)?.let { InstallState.Done(it.plan.folder, s.elapsedSeconds, s.note) } ?: InstallState.Idle
            is DownloadState.Failed -> if (entry.task != null) InstallState.Failed(s.message) else InstallState.Idle
            DownloadState.Cancelled -> InstallState.Idle
        }
    }
}

/** What the download screens need of Steam: a game's cover, and where a tap on it goes (its page). */
object SteamDownloadProvider : DownloadProvider {
    override val name = SteamDownloads.PROVIDER
    override fun cover(context: Context, itemKey: String): android.graphics.Bitmap? = itemKey.toLongOrNull()?.let { SteamArt.cover(context, it) }
    override fun open(context: Context, itemKey: String): android.app.PendingIntent? = itemKey.toLongOrNull()?.let { SteamNavigation.pendingIntent(context, it) }
}

/**
 * One Steam game as a download: its depots, and for a Linux game Valve's scout runtime after it. Runs on its own thread; the queue decides when.
 */
class SteamDownloadTask(val plan: SteamInstallPlan) : DownloadTask {
    override val id = SteamDownloads.id(plan.info.appId)
    override val provider = SteamDownloads.PROVIDER
    override val itemKey = plan.info.appId.toString()
    override val title = plan.info.name
    override val totalBytes = plan.installBytes

    override fun start(context: Context, listener: DownloadTask.Listener): DownloadTask.Handle {
        val app = context.applicationContext
        val run = Run(app, listener)
        Thread(run, "steam-download").apply { isDaemon = true }.start()
        return run
    }

    private inner class Run(private val app: Context, private val listener: DownloadTask.Listener) : Runnable, DownloadTask.Handle {
        @Volatile private var inner: DepotEngine.Handle? = null
        @Volatile private var cancelled = false

        override fun cancel() {
            cancelled = true
            inner?.cancel()
        }

        override fun run() {
            SteamInstallPlanner.spaceProblem(plan)?.let { return listener.onFinished(false, it) }
            val account = SteamAccounts.account(app)
            val session = try {
                SteamLibraryHub.acquire(app)
            } catch (e: IOException) {
                return listener.onFinished(false, e.message ?: "Cannot reach Steam.")
            }
            var released = false
            fun finish(ok: Boolean, error: String?) {
                inner = null
                if (!released) { released = true; SteamLibraryHub.release() }
                listener.onFinished(ok, if (cancelled && !ok) "Cancelled." else error)
            }
            if (cancelled) return finish(false, "Cancelled.")
            val owner = account?.steamId ?: 0
            var tool = ""
            fun say(message: String) = listener.onMessage(if (tool.isEmpty()) message else "$tool: $message")
            inner = SteamInstaller(session, owner).install(plan, object : SteamInstaller.Listener {
                override fun onMessage(message: String) = say(message)
                override fun onBytes(done: Long, total: Long) = listener.onBytes(done, total)
                override fun onNote(note: String) = listener.onNote(note)
                override fun onFinished(ok: Boolean, error: String?) {
                    if (ok && plan.info.appId == SteamLinuxTools.SCOUT_APP) SteamLinuxTools.restoreLinks(plan.folder)
                    val toolLibrary = SteamLinuxTools.library(app)
                    if (!ok || cancelled || plan.platform != "linux" || toolLibrary == null || SteamLinuxTools.scoutInstalled(toolLibrary)) return finish(ok, error)
                    // A Linux game also needs Valve's scout runtime (the old 32-bit libraries games were built against): downloaded once, after the game.
                    Thread({
                        tool = "Steam Linux Runtime"
                        say("Preparing…")
                        val scout = try {
                            SteamLinuxTools.planScout(session, toolLibrary)
                        } catch (e: IOException) {
                            return@Thread finish(false, "The game is installed, but the Steam Linux Runtime it needs could not be read: " + (e.message ?: "Steam did not answer."))
                        }
                        if (scout is SteamInstallRefusal) return@Thread finish(false, "The game is installed, but the Steam Linux Runtime it needs cannot be installed: ${scout.reason}")
                        inner = SteamInstaller(session, owner).install(scout as SteamInstallPlan, object : SteamInstaller.Listener {
                            override fun onMessage(message: String) = say(message)
                            override fun onBytes(done: Long, total: Long) = listener.onBytes(done, total)
                            override fun onFinished(ok: Boolean, error: String?) {
                                if (ok) SteamLinuxTools.restoreLinks(SteamLinuxTools.scoutFolder(toolLibrary))
                                finish(ok, if (ok) null else "The game is installed, but the Steam Linux Runtime it needs did not download: ${error ?: "unknown error"}")
                            }
                        })
                    }, "steam-download-tools").apply { isDaemon = true }.start()
                }
            })
        }
    }
}
