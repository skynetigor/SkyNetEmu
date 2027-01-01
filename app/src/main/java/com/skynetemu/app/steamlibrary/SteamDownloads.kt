package com.skynetemu.app.steamlibrary

import android.content.Context
import com.skynetemu.app.downloads.DownloadCenter
import com.skynetemu.app.downloads.DownloadEntry
import com.skynetemu.app.downloads.DownloadProvider
import com.skynetemu.app.downloads.DownloadState
import com.skynetemu.app.downloads.DownloadTask
import com.skynetemu.app.steam.SteamErrors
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
            SteamErrors.report(SteamErrors.CONNECT, e)
            SteamTab.markSessionEnded()
            throw e
        } catch (e: IOException) {
            SteamErrors.report(SteamErrors.CONNECT, e)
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

/** Steam's side of the download center: Steam games are [com.skynetemu.app.downloads.DownloadTask]s of the one queue the whole app shares. */
object SteamDownloads {
    const val PROVIDER = "Steam"

    /** One download per copy of a game. */
    fun id(appId: Long, copyId: String = "") = if (copyId.isEmpty()) "steam:$appId" else "steam:$appId:$copyId"

    /** The copy a download makes ([SteamCopies]). */
    fun copyOf(entry: DownloadEntry): String = entry.id.removePrefix("steam:").substringAfter(':', "")

    /**
     * Puts a planned game in the download queue (false when it is already there), or lets it go on when it was stopped. The space it needs is checked when its turn comes.
     */
    fun start(context: Context, plan: SteamInstallPlan): Boolean {
        val id = id(plan.appId, plan.copyId)
        val before = DownloadCenter.entry(id)
        // An update that was stopped, and a newer build came out since: this one starts anew. What was fetched for the other is of the wrong build.
        val outdated = if (plan.update == null) null else SteamUnfinished.read(plan.library, plan.copyId, plan.appId)?.plan?.takeIf { it.files != plan.files }
        if (outdated != null) {
            if (before?.state?.active == true || !SteamUnfinished.discard(outdated)) return false
            DownloadCenter.forget(id)
        } else if (before?.resumable == true) return DownloadCenter.resume(id)
        if (SteamUnfinished.read(plan.library, plan.copyId, plan.appId) == null) SteamUnfinished.write(plan)
        return DownloadCenter.enqueue(context, SteamDownloadTask(plan))
    }

    /** The copy waits, downloads or is paused: its files belong to the download. */
    fun exists(appId: Long, copyId: String): Boolean = DownloadCenter.entry(id(appId, copyId))?.let { it.state.active || it.resumable } ?: false

    /**
     * Gives the download center the downloads that an earlier run of the app left (paused, failed, or cut off when the app went away): they are paused until the person lets
     * them go on. Reads the storage: off the main thread.
     */
    fun restore() {
        val stopped = SteamUnfinished.all(com.winlator.cmod.linux.SteamPaths.APP_LIBRARY)
            // An update that only has to be put in place is no download any more.
            .filter { it.plan.update == null || !SteamUpdateStage(it.plan).ready }
            .filter { DownloadCenter.entry(id(it.plan.appId, it.plan.copyId))?.let { e -> e.state.active || e.resumable } != true }
            .map { found ->
                val task = SteamDownloadTask(found.plan)
                DownloadEntry(task.id, task.provider, task.itemKey, task.title, task.totalBytes,
                    if (found.error.isEmpty()) DownloadState.Paused(found.done, found.total) else DownloadState.Failed(found.error),
                    System.currentTimeMillis(), 0, task, found.done)
            }
        // A record can have been removed since it was read.
        DownloadCenter.restoreStopped(stopped.filter { e -> (e.task as SteamDownloadTask).plan.let { SteamUnfinished.read(it.library, it.copyId, it.appId) != null } })
    }

    /** The game of a download, for one that is not in the account's list (yet). */
    @JvmStatic
    fun gameOf(appId: Long): OwnedGame? = DownloadCenter.entries.value.firstNotNullOfOrNull { (it.task as? SteamDownloadTask)?.plan?.takeIf { p -> p.appId == appId } }
        ?.let { OwnedGame(it.appId, it.name, listOf(it.platform)) }

    /** Some Steam game waits or downloads. */
    fun anyActive(): Boolean = DownloadCenter.entries.value.any { it.provider == PROVIDER && it.state.active }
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
    override val id = SteamDownloads.id(plan.appId, plan.copyId)
    override val provider = SteamDownloads.PROVIDER
    override val itemKey = plan.appId.toString()
    override val title = plan.title + if (plan.update == null) "" else " · update"
    override val totalBytes = plan.update?.downloadBytes ?: plan.installBytes
    override val canPause get() = true
    override val keeps = if (plan.update == null) null else "The installed game stays as it is."

    override fun discard(context: Context) { SteamUnfinished.discard(plan) }

    override fun start(context: Context, listener: DownloadTask.Listener): DownloadTask.Handle {
        val app = context.applicationContext
        if (plan.update != null) return SteamUpdateRun(app, plan, listener).also { Thread(it, "steam-update").apply { isDaemon = true }.start() }
        val run = Run(app, listener)
        Thread(run, "steam-download").apply { isDaemon = true }.start()
        return run
    }

    private inner class Run(private val app: Context, private val listener: DownloadTask.Listener) : Runnable, DownloadTask.Handle {
        @Volatile private var inner: DepotEngine.Handle? = null
        @Volatile private var cancelled = false
        private var done = SteamUnfinished.read(plan.library, plan.copyId, plan.appId)?.done ?: 0L
        private var total = plan.installBytes
        private var savedAt = 0L
        private var ended = false

        /** The record follows the download, so after a kill it is known how far it was. */
        @Synchronized
        private fun progress(done: Long, total: Long) {
            // The downloader can still report after it was stopped: the record must not come back once it was removed.
            if (ended) return
            this.done = maxOf(this.done, done)
            this.total = total
            val now = System.currentTimeMillis()
            if (now - savedAt > 3_000) { savedAt = now; SteamUnfinished.write(plan, this.done, total) }
            // After a pause it counts from 0 again while it checks the files it has: what is shown waits there for it.
            listener.onBytes(this.done, total)
        }

        override fun cancel() {
            cancelled = true
            inner?.cancel()
        }

        override fun run() {
            val complete = plan.manifestFile.exists()
            if (!complete) SteamInstallPlanner.spaceProblem(plan, done)?.let { SteamUnfinished.write(plan, done, total, it); return listener.onFinished(false, it) }
            if (!complete && done > 0) listener.onBytes(done, total)
            val account = SteamAccounts.account(app)
            val session = try {
                SteamLibraryHub.acquire(app)
            } catch (e: IOException) {
                val message = e.message ?: "Cannot reach Steam."
                if (!complete) SteamUnfinished.write(plan, done, total, if (cancelled) "" else message)
                return listener.onFinished(false, message)
            }
            var released = false
            fun finish(ok: Boolean, error: String?) {
                inner = null
                if (!released) { released = true; SteamLibraryHub.release() }
                synchronized(this) {
                    ended = true
                    if (!ok && !plan.manifestFile.exists()) SteamUnfinished.write(plan, done, total, if (cancelled) "" else error ?: "The download did not finish.")
                }
                listener.onFinished(ok, if (cancelled && !ok) "Cancelled." else error)
            }
            if (cancelled) return finish(false, "Cancelled.")
            val owner = account?.steamId ?: 0
            var tool = ""
            fun say(message: String) = listener.onMessage(if (tool.isEmpty()) message else "$tool: $message")
            // The tools of a Linux game come after it. Stopped there, the game is complete and only they are left.
            fun tools() {
                val toolLibrary = SteamLinuxTools.library(app)
                // Also when a pause came in the last moment: there is nothing left to do.
                if (plan.platform != "linux" || toolLibrary == null || SteamLinuxTools.scoutInstalled(toolLibrary)) return finish(true, null)
                if (cancelled) return finish(false, "Cancelled.")
                // A Linux game also needs Valve's scout runtime (the old 32-bit libraries games were built against): downloaded once, after the game.
                Thread({
                    tool = "Steam Linux Runtime"
                    say("Preparing…")
                    val scout = try {
                        SteamLinuxTools.planScout(session, toolLibrary)
                    } catch (e: IOException) {
                        return@Thread finish(false, "The game is installed, but the Steam Linux Runtime it needs could not be read: " + (e.message ?: "Steam did not answer."))
                    }
                    if (scout !is SteamInstallPlan) return@Thread finish(false, "The game is installed, but the Steam Linux Runtime it needs cannot be installed: " +
                        ((scout as? SteamInstallRefusal)?.reason ?: "its files are damaged."))
                    inner = SteamInstaller(session, owner).install(scout, object : SteamInstaller.Listener {
                        override fun onMessage(message: String) = say(message)
                        override fun onBytes(done: Long, total: Long) = listener.onBytes(done, total)
                        override fun onFinished(ok: Boolean, error: String?) {
                            if (ok) SteamLinuxTools.restoreLinks(SteamLinuxTools.scoutFolder(toolLibrary))
                            finish(ok, if (ok) null else "The game is installed, but the Steam Linux Runtime it needs did not download: ${error ?: "unknown error"}")
                        }
                    })
                }, "steam-download-tools").apply { isDaemon = true }.start()
            }
            if (complete) return tools()
            inner = SteamInstaller(session, owner).install(plan, object : SteamInstaller.Listener {
                override fun onMessage(message: String) = say(message)
                override fun onBytes(done: Long, total: Long) = progress(done, total)
                override fun onNote(note: String) = listener.onNote(note)
                override fun onFinished(ok: Boolean, error: String?) {
                    if (!ok) return finish(false, error)
                    synchronized(this@Run) { ended = true; SteamUnfinished.remove(plan) }
                    if (plan.appId == SteamLinuxTools.SCOUT_APP) SteamLinuxTools.restoreLinks(plan.folder)
                    tools()
                }
            })
            if (cancelled) inner?.cancel()
        }
    }
}
