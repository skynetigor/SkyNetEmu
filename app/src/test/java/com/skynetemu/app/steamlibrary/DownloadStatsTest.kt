package com.skynetemu.app.steamlibrary

import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadStatsTest {
    private val mb = 1024L * 1024

    @Test fun speedAndEstimateAreUnknownUntilTwoSecondsOfSamples() {
        val s = DownloadStats(0)
        s.update(1000, 0, 100 * mb)
        s.update(2000, 5 * mb, 100 * mb)
        assertEquals(0, s.bytesPerSecond)
        assertEquals(-1, s.etaSeconds)
    }

    @Test fun speedIsTheAverageOfTheLastTenSecondsAndTheEstimateIsWhatIsLeftOverIt() {
        val s = DownloadStats(0)
        for (t in 0..4) s.update(t * 1000L, t * 10 * mb, 100 * mb)         // 10 MB/s
        assertEquals(10 * mb, s.bytesPerSecond)
        assertEquals(6, s.etaSeconds)                                      // 60 MB left
        // it slows to 1 MB/s: after 10 s the old fast samples have left the window
        var done = 40 * mb
        for (t in 5..20) { done += mb; s.update(t * 1000L, done, 100 * mb) }
        assertEquals(mb, s.bytesPerSecond)
        assertEquals(44, s.etaSeconds)
    }

    @Test fun aFinishedDownloadHasNoTimeLeftAndTheElapsedTimeCounts() {
        val s = DownloadStats(5_000)
        s.update(5_000, 0, 10 * mb); s.update(8_000, 10 * mb, 10 * mb)
        assertEquals(0, s.etaSeconds)
        assertEquals(12, s.elapsedSeconds(17_900))
    }

    @Test fun speedsAreInBytesWithKbMbAndGb() {
        assertEquals("-", DownloadFormat.speed(0))
        assertEquals("512 KB/s", DownloadFormat.speed(512 * 1024))
        assertEquals("8.4 MB/s", DownloadFormat.speed((8.4 * mb).toLong()))
        assertEquals("120 MB/s", DownloadFormat.speed(120 * mb))
        assertEquals("1.5 GB/s", DownloadFormat.speed((1.5 * 1024 * mb).toLong()))
    }

    @Test fun durationsReadInSecondsMinutesAndHours() {
        assertEquals("-", DownloadFormat.duration(-1))
        assertEquals("45 s", DownloadFormat.duration(45))
        assertEquals("3 min 05 s", DownloadFormat.duration(185))
        assertEquals("1 h 02 min", DownloadFormat.duration(3720))
    }

    @Test fun sizesUseTheSameUnits() {
        assertEquals("212 MB", DownloadFormat.size(212 * mb))
        assertEquals("20.4 GB", DownloadFormat.size((20.4 * 1024 * mb).toLong()))
    }

    @Test fun reportsFromSeveralThreadsAtOnceDoNotBreakIt() {
        val s = DownloadStats(0)
        val clock = java.util.concurrent.atomic.AtomicLong(0)
        val threads = (1..6).map {
            Thread { repeat(20_000) { val t = clock.incrementAndGet(); s.update(t, t * 1000, 1L shl 40) } }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        assertEquals(true, s.bytesPerSecond >= 0)
    }
}
