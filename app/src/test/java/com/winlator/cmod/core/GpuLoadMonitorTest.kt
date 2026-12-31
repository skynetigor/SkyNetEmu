package com.winlator.cmod.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GpuLoadMonitorTest {
    /** The Adreno driver's timestamps: every call to [GpuLoadMonitor.read] sees another 750 samples at [load] percent. */
    private class FakeCounter(var load: Int = 0, var exists: Boolean = true, var moves: Boolean = true) : GpuLoadMonitor.Counter {
        val sums = LongArray(3)
        var running = false
        override fun start(): Boolean { running = exists; return exists }
        override fun totals(): LongArray {
            sums[0] += 75L * load / 10; sums[1] += 750L; if (moves) sums[2] += 1L
            return sums.clone()
        }
        override fun stop() { running = false }
    }

    private var file = -1
    private var now = 0L
    private fun monitor(counter: FakeCounter) = GpuLoadMonitor({ file }, counter, { now })
    private fun GpuLoadMonitor.next(): Int { now += 1500; return read() }

    @Test
    fun `the system's file is used while it answers, and nothing is counted`() {
        val counter = FakeCounter(load = 90)
        val gpu = monitor(counter)
        file = 42
        repeat(5) { assertEquals(42, gpu.next()) }
        assertFalse(counter.running)
    }

    @Test
    fun `a phone that blocks the file gets the driver's load`() {
        val counter = FakeCounter(load = 73)
        val gpu = monitor(counter)
        assertEquals(-1, gpu.next())
        assertEquals(73, gpu.next())
        counter.load = 20
        assertEquals(20, gpu.next())
    }

    @Test
    fun `a file stuck at zero is replaced for good`() {
        val counter = FakeCounter(load = 95)
        val gpu = monitor(counter)
        file = 0
        val shown = List(8) { gpu.next() }
        assertEquals(95, shown.last())
        file = 3
        assertEquals(95, gpu.next())
    }

    @Test
    fun `an idle GPU stays at zero and the file is trusted again when it moves`() {
        val counter = FakeCounter(load = 0)
        val gpu = monitor(counter)
        file = 0
        repeat(10) { assertEquals(0, gpu.next()) }
        file = 60
        assertEquals(60, gpu.next())
        assertFalse(counter.running)
    }

    @Test
    fun `timestamps that never move are dropped and tried again later`() {
        val counter = FakeCounter(load = 100, moves = false)
        val gpu = monitor(counter)
        repeat(6) { assertEquals(-1, gpu.next()) }
        assertFalse(counter.running)
        counter.moves = true
        now += 30_000
        gpu.next()
        assertTrue(counter.running)
        assertEquals(100, gpu.next())
    }

    @Test
    fun `without any source the load is unknown`() {
        val gpu = monitor(FakeCounter(exists = false))
        repeat(5) { assertEquals(-1, gpu.next()) }
    }

    @Test
    fun `an idle window of kgsl is no failure`() {
        val load = GpuLoad()
        assertEquals(0, load.busyShare(0, 0, 1_000))
        assertEquals(50, load.busyShare(500, 1000, 2_000))
        assertEquals(50, load.busyShare(0, 0, 6_000))
        assertEquals(0, load.busyShare(0, 0, 9_000))
    }

    @Test
    fun `the load is the first number of the line`() {
        assertEquals(37, GpuLoad.firstPercent("37 %"))
        assertEquals(37, GpuLoad.firstPercent("37@897000000Hz"))
        assertEquals(35, GpuLoad.firstPercent("35 0 65"))
        assertEquals(-1, GpuLoad.firstPercent("n/a"))
        assertEquals(-1, GpuLoad.firstPercent(null))
    }
}
