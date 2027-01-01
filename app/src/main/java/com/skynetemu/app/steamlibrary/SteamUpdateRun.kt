package com.skynetemu.app.steamlibrary

import android.content.Context
import com.skynetemu.app.downloads.DownloadTask
import com.skynetemu.app.steam.SteamErrors
import java.io.IOException
import java.util.concurrent.CountDownLatch

/**
 * An update as the download queue runs it: compare, prepare, download, check, put in place ([SteamUpdateStage]). It blocks on its own thread. Pause and Cancel stop it at the next
 * chunk; what is there is used when it goes on.
 */
class SteamUpdateRun(private val context: Context, private val plan: SteamInstallPlan, private val listener: DownloadTask.Listener) : Runnable, DownloadTask.Handle {
    @Volatile private var stopped = false
    @Volatile private var inner: DepotEngine.Handle? = null
    private var done = SteamUnfinished.read(plan.library, plan.copyId, plan.appId)?.done ?: 0L
    private var total = plan.update?.downloadBytes ?: 0L
    private var savedAt = 0L
    private var ended = false

    override fun cancel() {
        stopped = true
        inner?.cancel()
    }

    override fun run() {
        val stage = SteamUpdateStage(plan, { stopped })
        val problem = try {
            if (!stage.ready) build(stage)
            listener.onMessage("Putting the update in place…")
            if (!SteamUpdates.swap(context, plan)) listener.onNote("The update is put in place when the running game is closed.")
            null
        } catch (e: SteamUpdateStopped) {
            ""
        } catch (e: IOException) {
            if (stopped) "" else e.message ?: "The update did not finish."
        } catch (e: RuntimeException) {
            android.util.Log.w("SteamUpdateRun", "Update of ${plan.name}", e)
            SteamErrors.report(SteamErrors.UPDATE, e, plan.appId, listOf(plan.title, plan.name, plan.installDir))
            "The update did not finish: ${e.message ?: e.javaClass.simpleName}"
        }
        synchronized(this) {
            ended = true
            if (problem != null) SteamUnfinished.write(plan, done, total, problem)
        }
        listener.onFinished(problem == null, if (problem == null) null else problem.ifEmpty { "Cancelled." })
    }

    private fun build(stage: SteamUpdateStage) {
        listener.onMessage("Reading what is new…")
        val session = SteamLibraryHub.acquire(context)
        try {
            stage.missingLists()?.let { session.fetchLists(it) }
            if (stopped) throw SteamUpdateStopped()
            val diff = stage.compare()
            room(stage.roomNeeded(diff))
            val left = stage.prepare(diff, percent("Preparing the update from the installed files"))
            total = left
            done = done.coerceAtMost(left)
            stage.download(diff, left)?.let { fetch(session, it) }
            stage.check(diff, percent("Checking the new files"))
        } finally {
            SteamLibraryHub.release()
        }
    }

    private fun room(need: Long) {
        val free = plan.library.usableSpace
        if (free < need) throw IOException("There is not enough room for the update: ${need shr 20} MB are needed beside the game and ${free shr 20} MB are free. Nothing was changed.")
    }

    private fun percent(what: String): (Long, Long) -> Unit {
        var last = -1L
        return { part, all ->
            val now = if (all > 0) part * 100 / all else 100
            if (now != last) { last = now; listener.onMessage("$what: $now %") }
        }
    }

    private fun fetch(engine: DepotEngine, request: DepotEngine.DepotRequest) {
        // What an earlier run fetched is found again by the downloader and not reported.
        val before = done
        listener.onBytes(before, total)
        val end = CountDownLatch(1)
        var failure: String? = null
        inner = engine.download(request, object : DepotEngine.DepotProgress {
            override fun onMessage(message: String) = listener.onMessage(if (message.startsWith("Validating")) "Checking the files of the update…" else "Downloading the update…")
            override fun onBytes(done: Long, total: Long) = progress(before + done)
            override fun onFinished(ok: Boolean, error: String?) {
                if (!ok) failure = error ?: "The download did not finish."
                end.countDown()
            }
        })
        if (stopped) inner?.cancel()
        end.await()
        inner = null
        if (stopped) throw SteamUpdateStopped()
        failure?.let { throw IOException(it) }
    }

    @Synchronized
    private fun progress(fetched: Long) {
        // The downloader can still report after it was stopped.
        if (ended) return
        done = maxOf(done, fetched.coerceAtMost(total))
        val now = System.currentTimeMillis()
        if (now - savedAt > 3_000) { savedAt = now; SteamUnfinished.write(plan, done, total) }
        listener.onBytes(done, total)
    }
}
