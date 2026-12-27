package com.skynetemu.app.downloads

import android.app.PendingIntent
import android.content.Context
import android.graphics.Bitmap

/** Where one download is. [Queued] waits for the one before it; the other three after [Running] are final. */
sealed interface DownloadState {
    object Queued : DownloadState

    /** [bytesPerSecond] 0 and [etaSeconds] -1 while unknown; the time taken is [startedAtMillis] to now (screens tick it). */
    class Running(
        val message: String, val done: Long, val total: Long,
        val bytesPerSecond: Long = 0, val etaSeconds: Long = -1, val startedAtMillis: Long = 0,
    ) : DownloadState {
        /** The downloader is comparing files already on the device with the game's, and has fetched nothing yet: a bar at 0 % would look stuck. */
        val checking: Boolean get() = done == 0L && message.startsWith("Validating")
    }

    /** [note] is a sentence about what the provider did differently from what was asked (empty when nothing). */
    class Done(val elapsedSeconds: Long, val note: String = "") : DownloadState
    class Failed(val message: String) : DownloadState
    object Cancelled : DownloadState

    val finished: Boolean get() = this is Done || this is Failed || this === Cancelled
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

/** A line of the queue or of the history. [task] is null for an entry restored from the history (the work itself is gone). */
class DownloadEntry(
    val id: String, val provider: String, val itemKey: String, val title: String, val totalBytes: Long,
    val state: DownloadState, val enqueuedAt: Long, val finishedAt: Long = 0, val task: DownloadTask? = null,
) {
    fun with(state: DownloadState, finishedAt: Long = this.finishedAt) = DownloadEntry(id, provider, itemKey, title, totalBytes, state, enqueuedAt, finishedAt, task)
}
