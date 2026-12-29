package com.skynetemu.app.downloads

/**
 * Speed and time of one download. Speed is the average over the last [WINDOW_MILLIS] (not the instant rate, which jumps with every chunk); the estimate is what is left
 * divided by that speed. Both are unknown (0 and -1) until the samples span [MIN_SPAN_MILLIS].
 */
class DownloadStats(private val startedAtMillis: Long) {
    private class Sample(val at: Long, val done: Long)

    private val samples = ArrayDeque<Sample>()

    /** Bytes per second, 0 while unknown. */
    @Volatile var bytesPerSecond: Long = 0
        private set

    /** Seconds left, -1 while unknown (no speed yet, or the total is not known). */
    @Volatile var etaSeconds: Long = -1
        private set

    /** The download reports from several threads at once, so the samples are guarded. */
    @Synchronized
    fun update(nowMillis: Long, done: Long, total: Long) {
        samples.addLast(Sample(nowMillis, done))
        while (samples.size > 1 && nowMillis - samples.first().at > WINDOW_MILLIS) samples.removeFirst()
        val first = samples.first()
        val span = nowMillis - first.at
        if (span < MIN_SPAN_MILLIS || done < first.done) {
            bytesPerSecond = 0
            etaSeconds = -1
            return
        }
        bytesPerSecond = (done - first.done) * 1000 / span
        etaSeconds = if (bytesPerSecond > 0 && total > done) (total - done + bytesPerSecond - 1) / bytesPerSecond else if (total in 1..done) 0 else -1
    }

    fun elapsedSeconds(nowMillis: Long): Long = ((nowMillis - startedAtMillis) / 1000).coerceAtLeast(0)

    companion object {
        const val WINDOW_MILLIS = 10_000L
        const val MIN_SPAN_MILLIS = 2_000L
    }
}

/** The words for sizes, speeds and durations the download shows. */
object DownloadFormat {
    /** How far a stopped download got: " · 43 % (5.2 GB of 12.1 GB)", or nothing when it had fetched nothing. */
    fun part(entry: DownloadEntry): String {
        val total = (entry.state as? DownloadState.Paused)?.total?.takeIf { it > 0 } ?: entry.totalBytes
        return if (entry.fetched <= 0) "" else if (total <= 0) " · ${size(entry.fetched)}"
        else " · ${(entry.fetched * 100 / total).coerceIn(0, 100)} % (${size(entry.fetched)} of ${size(total)})"
    }

    private fun amount(value: Double, unit: String) = (if (value >= 100) "%.0f" else "%.1f").format(java.util.Locale.US, value) + " " + unit

    /** Bytes per second as KB/s, MB/s or GB/s (bytes, not bits); "-" when unknown. */
    @JvmStatic
    fun speed(bytesPerSecond: Long): String = when {
        bytesPerSecond <= 0 -> "-"
        bytesPerSecond >= 1L shl 30 -> amount(bytesPerSecond / (1024.0 * 1024 * 1024), "GB/s")
        bytesPerSecond >= 1L shl 20 -> amount(bytesPerSecond / (1024.0 * 1024), "MB/s")
        else -> amount(maxOf(bytesPerSecond, 1) / 1024.0, "KB/s")
    }

    /** "45 s", "3 min 05 s", "1 h 02 min"; "-" when [seconds] is negative (unknown). */
    @JvmStatic
    fun duration(seconds: Long): String = when {
        seconds < 0 -> "-"
        seconds < 60 -> "$seconds s"
        seconds < 3600 -> "${seconds / 60} min %02d s".format(seconds % 60)
        else -> "${seconds / 3600} h %02d min".format((seconds % 3600) / 60)
    }

    @JvmStatic
    fun size(bytes: Long): String = when {
        bytes >= 1L shl 30 -> amount(bytes / (1024.0 * 1024 * 1024), "GB")
        bytes >= 1L shl 20 -> amount(bytes / (1024.0 * 1024), "MB")
        else -> amount(bytes / 1024.0, "KB")
    }
}
