package com.skynetemu.app.downloads

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The line of downloads: one runs at a time (they share one network connection and one disk), the rest wait in order, and the ones that ended stay as a short history.
 * A paused one keeps its place in the list and does not hold up the others.
 * It has no Android in it: [starter] begins a task's work, [discarder] deletes what a cancelled one had fetched (and then calls its second argument, from any thread), and
 * [now] is the clock, so the rules are tested on the host.
 */
class DownloadQueue(
    private val now: () -> Long,
    private val starter: (DownloadTask, DownloadTask.Listener) -> DownloadTask.Handle,
    private val historyLimit: Int = 30,
    private val discarder: (DownloadTask, () -> Unit) -> Unit = { _, done -> done() },
) {
    private val list = ArrayList<DownloadEntry>()
    private val state = MutableStateFlow<List<DownloadEntry>>(emptyList())
    val entries: StateFlow<List<DownloadEntry>> get() = state

    private var runningId: String? = null
    private var runToken = 0
    private var handle: DownloadTask.Handle? = null
    private var stats: DownloadStats? = null
    private var cancelRequested = false
    private var pauseRequested = false

    /** Called (outside the lock, on the thread that reported it) when a download ended, with its final entry. */
    @Volatile var onEnded: ((DownloadEntry) -> Unit)? = null

    /** Called (outside the lock) after the history changed, to save it. */
    @Volatile var onHistoryChanged: ((List<DownloadEntry>) -> Unit)? = null

    /** Puts the history of an earlier run first (finished entries only). */
    @Synchronized
    fun restore(history: List<DownloadEntry>) {
        list.addAll(0, history.filter { it.state.finished }.filter { old -> list.none { it.id == old.id } })
        publish()
    }

    /** Adds downloads that stopped in an earlier run ([DownloadState.Paused] or [DownloadState.Failed], with a task that can go on). One that is here already is left alone. */
    fun restoreStopped(stopped: List<DownloadEntry>) {
        synchronized(this) {
            val new = stopped.filter { it.resumable }.filter { s -> list.none { it.id == s.id && (!it.state.finished || it.resumable) } }
            if (new.isEmpty()) return
            list.removeAll { old -> new.any { it.id == old.id } }
            list.addAll(new)
            publish()
        }
        historyChanged()
    }

    /** False when the same download already waits, runs or is paused. A finished entry of the same id is replaced. */
    fun enqueue(task: DownloadTask): Boolean {
        synchronized(this) {
            val existing = list.firstOrNull { it.id == task.id }
            if (existing != null && !existing.state.finished) return false
            list.removeAll { it.id == task.id }
            list.add(DownloadEntry(task.id, task.provider, task.itemKey, task.title, task.totalBytes, DownloadState.Queued, now(), 0, task))
            pump()
            publish()
        }
        launchPending()
        historyChanged()
        return true
    }

    @Synchronized
    fun entry(id: String): DownloadEntry? = list.firstOrNull { it.id == id }

    @Synchronized
    fun running(): DownloadEntry? = list.firstOrNull { it.state is DownloadState.Running }

    /** Waiting and running downloads (and one whose files are being deleted). */
    @Synchronized
    fun activeCount(): Int = list.count { it.state.active }

    /** Cancels a download and has its files deleted: at once when it is not running, else when its task has stopped. */
    fun cancel(id: String) {
        var cancelHandle: DownloadTask.Handle? = null
        var toDiscard: DownloadEntry? = null
        synchronized(this) {
            val entry = list.firstOrNull { it.id == id } ?: return
            when (entry.state) {
                is DownloadState.Running -> {
                    cancelRequested = true
                    cancelHandle = handle
                    showStopping(entry, "Cancelling…")
                }
                DownloadState.Queued, is DownloadState.Paused, is DownloadState.Failed -> {
                    if (entry.task == null) return
                    toDiscard = entry.with(DownloadState.Removing).also { replace(it); publish() }
                }
                else -> return
            }
        }
        // Outside the lock: a task may call back from inside cancel().
        try { cancelHandle?.cancel() } catch (e: RuntimeException) { /* the task is ending anyway */ }
        toDiscard?.let { discard(it) }
        historyChanged()
    }

    private fun discard(entry: DownloadEntry) {
        val finish = {
            var ended: DownloadEntry? = null
            synchronized(this) {
                list.firstOrNull { it.id == entry.id && it.state === DownloadState.Removing }?.let {
                    ended = it.with(DownloadState.Cancelled, now(), 0)
                    replace(ended!!)
                    publish()
                }
            }
            historyChanged()
            ended?.let { onEnded?.invoke(it) }
            Unit
        }
        val task = entry.task
        if (task == null) finish() else discarder(task, finish)
    }

    /** Stops a running or waiting download and keeps what it fetched; the next one starts. False when it cannot be paused (now, or at all). */
    fun pause(id: String): Boolean {
        val stop: DownloadTask.Handle?
        synchronized(this) {
            val entry = list.firstOrNull { it.id == id && it.pausable } ?: return false
            if (entry.state === DownloadState.Queued) {
                replace(entry.with(DownloadState.Paused(entry.fetched, entry.totalBytes)))
                publish()
                return true
            }
            pauseRequested = true
            stop = handle
            showStopping(entry, "Pausing…")
        }
        try { stop?.cancel() } catch (e: RuntimeException) { /* the task is ending anyway */ }
        return true
    }

    /** Lets a paused or failed download go on: it is the next one to run, and runs at once when nothing else does. */
    fun resume(id: String): Boolean {
        synchronized(this) {
            val entry = list.firstOrNull { it.id == id && it.resumable } ?: return false
            list.remove(entry)
            val firstQueued = list.indexOfFirst { it.state === DownloadState.Queued }
            list.add(if (firstQueued < 0) list.size else firstQueued, entry.with(DownloadState.Queued, 0))
            pump()
            publish()
        }
        launchPending()
        historyChanged()
        return true
    }

    /** Makes a waiting download the next one to run. */
    @Synchronized
    fun moveToFront(id: String) {
        val entry = list.firstOrNull { it.id == id && it.state is DownloadState.Queued } ?: return
        val firstQueued = list.indexOfFirst { it.state is DownloadState.Queued }
        list.remove(entry)
        list.add(firstQueued.coerceAtLeast(0), entry)
        publish()
    }

    /** Queues a cancelled download again, or lets a failed or paused one go on (not possible for an entry restored from the history: its task is gone). */
    fun retry(id: String): Boolean {
        val task = synchronized(this) {
            val entry = list.firstOrNull { it.id == id } ?: return false
            if (entry.resumable) return@synchronized null
            if (entry.state !== DownloadState.Cancelled) return false
            entry.task ?: return false
        } ?: return resume(id)
        return enqueue(task)
    }

    fun remove(id: String) {
        synchronized(this) {
            if (list.removeAll { it.id == id && it.state.finished }) publish() else return
        }
        historyChanged()
    }

    /** Takes a paused or failed download out of the list and leaves its files to the caller. */
    @Synchronized
    fun forget(id: String) {
        if (list.removeAll { it.id == id && it.resumable }) publish()
    }

    fun clearFinished() {
        synchronized(this) {
            if (list.removeAll { it.state.finished }) publish() else return
        }
        historyChanged()
    }

    // ---- inside the lock ----

    private fun showStopping(entry: DownloadEntry, message: String) {
        val running = entry.state as? DownloadState.Running ?: return
        replace(entry.with(DownloadState.Running(message, running.done, running.total, 0, -1, running.startedAtMillis, stopping = true)))
        publish()
    }

    private fun replace(next: DownloadEntry) {
        val index = list.indexOfFirst { it.id == next.id }
        if (index >= 0) list[index] = next
    }

    private fun publish() {
        // The oldest finished entries beyond the limit go.
        val finished = list.filter { it.state.finished }
        if (finished.size > historyLimit) {
            val drop = finished.sortedBy { it.finishedAt }.take(finished.size - historyLimit).toSet()
            list.removeAll(drop)
        }
        state.value = ArrayList(list)
    }

    private fun pump() {
        if (runningId != null) return
        val next = list.firstOrNull { it.state is DownloadState.Queued } ?: return
        val task = next.task ?: return
        val startedAt = now()
        runningId = next.id
        val token = ++runToken
        cancelRequested = false
        pauseRequested = false
        stats = DownloadStats(startedAt)
        replace(next.with(DownloadState.Running("Starting…", 0, next.totalBytes, 0, -1, startedAt)))
        val listener = Listener(next.id, token)
        // The task starts outside the lock (it may report at once), in the caller's thread; its work runs where it wants.
        pendingStart = Triple(task, listener, token)
    }

    private var pendingStart: Triple<DownloadTask, DownloadTask.Listener, Int>? = null

    /** Starts what [pump] chose; called by every entry point right after it released the state. */
    private fun launchPending() {
        val (task, listener, token) = synchronized(this) { pendingStart.also { pendingStart = null } } ?: return
        try {
            val started = starter(task, listener)
            synchronized(this) { if (token == runToken && runningId != null) handle = started }
            // A cancel or pause that came before the handle existed.
            val cancelNow = synchronized(this) { token == runToken && (cancelRequested || pauseRequested) }
            if (cancelNow) try { started.cancel() } catch (e: RuntimeException) { /* ending anyway */ }
        } catch (e: RuntimeException) {
            listener.onFinished(false, e.message ?: "The download could not start.")
        }
    }

    private fun historyChanged() {
        val snapshot = synchronized(this) { list.filter { it.state.finished } }
        onHistoryChanged?.invoke(snapshot)
    }

    private inner class Listener(private val id: String, private val token: Int) : DownloadTask.Listener {
        private var message = "Starting…"
        private var done = 0L
        private var total = 0L
        private var note = ""

        override fun onMessage(message: String) {
            synchronized(this@DownloadQueue) {
                if (token != runToken || runningId != id) return
                this.message = message
                update()
            }
        }

        override fun onNote(note: String) {
            synchronized(this@DownloadQueue) { if (token == runToken && runningId == id) this.note = note }
        }

        override fun onBytes(done: Long, total: Long) {
            synchronized(this@DownloadQueue) {
                if (token != runToken || runningId != id) return
                this.done = done
                this.total = total
                stats?.update(now(), done, total)
                update()
            }
        }

        private fun update() {
            val entry = list.firstOrNull { it.id == id } ?: return
            val running = entry.state as? DownloadState.Running ?: return
            if (running.stopping) return
            val s = stats
            val shownTotal = if (total > 0) total else entry.totalBytes
            replace(entry.with(DownloadState.Running(message, done, shownTotal, s?.bytesPerSecond ?: 0, s?.etaSeconds ?: -1, running.startedAtMillis), fetched = maxOf(entry.fetched, done)))
            publish()
        }

        override fun onFinished(ok: Boolean, error: String?) {
            var ended: DownloadEntry? = null
            var removing: DownloadEntry? = null
            synchronized(this@DownloadQueue) {
                if (token != runToken || runningId != id) return
                val entry = list.firstOrNull { it.id == id }
                val at = now()
                if (entry != null) {
                    val next = when {
                        ok -> DownloadState.Done(stats?.elapsedSeconds(at) ?: 0, note)
                        cancelRequested -> DownloadState.Removing
                        pauseRequested -> DownloadState.Paused(maxOf(entry.fetched, done), if (total > 0) total else entry.totalBytes)
                        else -> DownloadState.Failed(error ?: "The download did not finish.")
                    }
                    val changed = entry.with(next, if (next.finished) at else 0)
                    replace(changed)
                    if (next.finished) ended = changed else if (next === DownloadState.Removing) removing = changed
                }
                runningId = null
                handle = null
                stats = null
                cancelRequested = false
                pauseRequested = false
                pump()
                publish()
            }
            launchPending()
            removing?.let { discard(it) }
            historyChanged()
            ended?.let { onEnded?.invoke(it) }
        }
    }
}
