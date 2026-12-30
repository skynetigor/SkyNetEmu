package com.skynetemu.app.downloads

import android.app.PendingIntent
import android.content.Context
import android.graphics.Bitmap

/** Where one download is. [Queued] waits for the one before it; [Done], [Failed] and [Cancelled] are final. */
sealed interface DownloadState {
    object Queued : DownloadState

    /**
     * [bytesPerSecond] 0 and [etaSeconds] -1 while unknown; the time taken is [startedAtMillis] to now (screens tick it). [stopping]: a pause or a
     * cancel was asked for, and its last writes are ending.
     */
    class Running(
        val message: String, val done: Long, val total: Long,
        val bytesPerSecond: Long = 0, val etaSeconds: Long = -1, val startedAtMillis: Long = 0,
        val stopping: Boolean = false,
    ) : DownloadState {
        /** The downloader is comparing files already on the device with the game's, and has fetched nothing yet: a bar at 0 % would look stuck. */
        val checking: Boolean get() = done == 0L && message.startsWith("Validating")
    }

    /** Stopped by the person, or left when the app went away: what was fetched is kept, and nothing goes on until they say so. */
    class Paused(val done: Long, val total: Long) : DownloadState

    /** Cancelled, and what was fetched is being deleted. */
    object Removing : DownloadState

    /** [note] is a sentence about what the provider did differently from what was asked (empty when nothing). */
    class Done(val elapsedSeconds: Long, val note: String = "") : DownloadState
    class Failed(val message: String) : DownloadState
    object Cancelled : DownloadState

    val finished: Boolean get() = this is Done || this is Failed || this === Cancelled

    /** It runs, waits its turn or is being removed: the app has to stay alive for it. A paused one is neither active nor finished. */
    val active: Boolean get() = this === Queued || this is Running || this === Removing
}

/**
 * One thing to download, from any provider (a store, a mod site, a runtime): the queue runs it and shows it, and knows nothing else about it.
 * A provider describes its items with this, and registers a [DownloadProvider] for their art and for opening them.
 */
interface DownloadTask {
    /** Unique among all downloads ("steam:203160"); queuing the same id again while it waits or runs does nothing. */
    val id: String

    /** The provider's name as the user reads it ("Steam"), and the key of its [DownloadProvider]. */
    val provider: String

    /** What the provider calls the item inside itself (an app id), given back to [DownloadProvider.cover] and [DownloadProvider.open]. */
    val itemKey: String
    val title: String

    /** Bytes to fetch when known, else 0. */
    val totalBytes: Long

    /** Whether the work can be stopped and go on later where it was. */
    val canPause: Boolean get() = false

    /** For something that is added to what the person has already: a sentence that says what a cancel leaves alone. */
    val keeps: String? get() = null

    /** Deletes what was fetched so far; called (off the main thread) once a cancelled download has stopped. What is complete and in use is not touched. */
    fun discard(context: Context) {}

    /** Starts the work (on any thread) and returns at once; progress and the end go to [listener], which may be called from any thread. */
    fun start(context: Context, listener: Listener): Handle

    interface Listener {
        fun onMessage(message: String)
        fun onBytes(done: Long, total: Long)

        /** A sentence for the user about the result, sent before [onFinished] (what was done differently from what was asked). */
        fun onNote(note: String) {}

        /** The end, once: [error] says why when [ok] is false. After [Handle.cancel] the task reports `false` as well. */
        fun onFinished(ok: Boolean, error: String?)
    }

    interface Handle {
        fun cancel()
    }
}

/** What the download screens need from a provider that the queue cannot know: the picture of an item, and where tapping it goes. */
interface DownloadProvider {
    val name: String

    /** The item's cover (may read a file or the network; called off the main thread), or null. */
    fun cover(context: Context, itemKey: String): Bitmap?

    /** An intent that opens the item inside the app, or null. */
    fun open(context: Context, itemKey: String): PendingIntent?
}

object DownloadProviders {
    private val providers = java.util.concurrent.ConcurrentHashMap<String, DownloadProvider>()

    @JvmStatic
    fun register(provider: DownloadProvider) {
        providers[provider.name] = provider
    }

    fun get(name: String): DownloadProvider? = providers[name]
}

/**
 * A line of the queue or of the history. [task] is null for an entry restored from the history (the work itself is gone). [fetched] is the most it had fetched, also while it
 * compares its files again after a pause.
 */
class DownloadEntry(
    val id: String, val provider: String, val itemKey: String, val title: String, val totalBytes: Long,
    val state: DownloadState, val enqueuedAt: Long, val finishedAt: Long = 0, val task: DownloadTask? = null,
    val fetched: Long = 0,
) {
    fun with(state: DownloadState, finishedAt: Long = this.finishedAt, fetched: Long = this.fetched) =
        DownloadEntry(id, provider, itemKey, title, totalBytes, state, enqueuedAt, finishedAt, task, fetched)

    /** It can be paused now. */
    val pausable: Boolean get() = task?.canPause == true && ((state is DownloadState.Running && !state.stopping) || state === DownloadState.Queued)

    /** It stopped and can go on where it was. */
    val resumable: Boolean get() = task != null && (state is DownloadState.Paused || state is DownloadState.Failed)
}
