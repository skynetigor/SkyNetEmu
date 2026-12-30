package com.skynetemu.app.downloads

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * The app's one download queue, for every provider: a provider [enqueue]s a [DownloadTask]; the Downloads screen, the tiles and the notification watch [entries].
 * Waiting and running downloads live only in this process (a download dies with it); what ended is kept as a history in the preferences. A provider whose downloads can go on
 * later gives the stopped ones of an earlier run back with [restoreStopped].
 */
object DownloadCenter {
    private const val PREFS = "downloads"
    private const val KEY_HISTORY = "history"

    @Volatile private var appContext: Context? = null

    private val queue = DownloadQueue(
        now = System::currentTimeMillis,
        starter = { task, listener -> task.start(requireNotNull(appContext), listener) },
        discarder = { task, done ->
            Thread({ try { task.discard(requireNotNull(appContext)) } finally { done() } }, "download-discard").start()
        },
    )

    val entries: StateFlow<List<DownloadEntry>> get() = queue.entries

    private val endedListeners = java.util.concurrent.CopyOnWriteArraySet<(DownloadEntry) -> Unit>()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    /** [listener] is called on the main thread whenever a download ends (finished, failed or cancelled), until [unwatchEnded]. */
    @JvmStatic fun watchEnded(listener: (DownloadEntry) -> Unit) { endedListeners.add(listener) }
    @JvmStatic fun unwatchEnded(listener: (DownloadEntry) -> Unit) { endedListeners.remove(listener) }

    /** Called once from the application class: loads the history and saves it from now on. */
    @JvmStatic
    @Synchronized
    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        try {
            prefs.getString(KEY_HISTORY, null)?.let { queue.restore(DownloadHistory.parse(it)) }
        } catch (e: org.json.JSONException) {
            // A damaged history is only a history.
        }
        queue.onEnded = { entry -> main.post { for (l in endedListeners) l(entry) } }
        queue.onHistoryChanged = { finished -> prefs.edit().putString(KEY_HISTORY, DownloadHistory.write(finished)).apply() }
    }

    /** Adds the task to the line (false when the same one already waits or runs) and makes sure the service that keeps the process alive is on. */
    fun enqueue(context: Context, task: DownloadTask): Boolean {
        init(context)
        val app = requireNotNull(appContext)
        keepAlive(app)
        return queue.enqueue(task)
    }

    private fun keepAlive(app: Context) {
        if (queue.activeCount() == 0) ContextCompat.startForegroundService(app, Intent(app, DownloadService::class.java))
    }

    /** Cancels a download and deletes what it had fetched. Ask the person first ([CancelDownloadDialog]). */
    fun cancel(id: String) = queue.cancel(id)

    fun pause(id: String): Boolean = queue.pause(id)

    fun pauseRunning() {
        queue.running()?.let { queue.pause(it.id) }
    }

    /** Lets a paused or failed download go on. */
    fun resume(id: String): Boolean {
        appContext?.let { keepAlive(it) }
        return queue.resume(id)
    }

    fun restoreStopped(entries: List<DownloadEntry>) = queue.restoreStopped(entries)

    fun moveToFront(id: String) = queue.moveToFront(id)
    fun retry(id: String): Boolean {
        appContext?.let { keepAlive(it) }
        return queue.retry(id)
    }
    fun remove(id: String) = queue.remove(id)

    /** Takes a stopped download out of the list; its provider sees to its files. */
    fun forget(id: String) = queue.forget(id)
    fun clearFinished() = queue.clearFinished()
    fun entry(id: String): DownloadEntry? = queue.entry(id)
    fun running(): DownloadEntry? = queue.running()
    fun activeCount(): Int = queue.activeCount()
    fun isActive(id: String): Boolean = queue.entry(id)?.state?.active ?: false
}

/** The history as the preferences keep it. */
object DownloadHistory {
    fun write(entries: List<DownloadEntry>): String {
        val array = JSONArray()
        for (e in entries) {
            val state = e.state
            val json = JSONObject()
                .put("id", e.id).put("provider", e.provider).put("itemKey", e.itemKey).put("title", e.title)
                .put("totalBytes", e.totalBytes).put("enqueuedAt", e.enqueuedAt).put("finishedAt", e.finishedAt)
            when (state) {
                is DownloadState.Done -> json.put("state", "done").put("elapsed", state.elapsedSeconds).put("note", state.note)
                is DownloadState.Failed -> json.put("state", "failed").put("message", state.message)
                DownloadState.Cancelled -> json.put("state", "cancelled")
                else -> continue
            }
            array.put(json)
        }
        return array.toString()
    }

    fun parse(text: String): List<DownloadEntry> {
        val array = JSONArray(text)
        val result = ArrayList<DownloadEntry>()
        for (i in 0 until array.length()) {
            val j = array.optJSONObject(i) ?: continue
            val state: DownloadState = when (j.optString("state")) {
                "done" -> DownloadState.Done(j.optLong("elapsed"), j.optString("note"))
                "failed" -> DownloadState.Failed(j.optString("message"))
                "cancelled" -> DownloadState.Cancelled
                else -> continue
            }
            result.add(DownloadEntry(
                j.optString("id"), j.optString("provider"), j.optString("itemKey"), j.optString("title"), j.optLong("totalBytes"),
                state, j.optLong("enqueuedAt"), j.optLong("finishedAt"),
            ))
        }
        return result
    }
}
