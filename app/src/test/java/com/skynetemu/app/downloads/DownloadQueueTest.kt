package com.skynetemu.app.downloads

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadQueueTest {
    private class FakeTask(override val id: String, override val totalBytes: Long = 1000) : DownloadTask {
        override val provider = "Test"
        override val itemKey = id
        override val title = "Game $id"
        var listener: DownloadTask.Listener? = null
        var started = 0
        var cancelled = false
        override val canPause = true
        override fun start(context: Context, listener: DownloadTask.Listener): DownloadTask.Handle = error("started through the queue's starter in tests")
    }

    private var clock = 1_000L
    // The test starter has no Android context: tasks are started by this adapter instead.
    private fun newQueue(): DownloadQueue = DownloadQueue({ clock }, { task, listener ->
        val fake = task as FakeTask
        fake.started++
        fake.listener = listener
        object : DownloadTask.Handle { override fun cancel() { fake.cancelled = true } }
    })

    private fun DownloadQueue.state(id: String) = entry(id)?.state

    @Test fun firstRunsAndOthersWaitInOrder() {
        val q = newQueue()
        val a = FakeTask("a"); val b = FakeTask("b"); val c = FakeTask("c")
        assertTrue(q.enqueue(a)); assertTrue(q.enqueue(b)); assertTrue(q.enqueue(c))
        assertTrue(q.state("a") is DownloadState.Running)
        assertTrue(q.state("b") is DownloadState.Queued)
        assertEquals(1, a.started); assertEquals(0, b.started)
        assertEquals(3, q.activeCount())
    }

    @Test fun theNextStartsWhenOneFinishesAndOnlyOneRunsAtATime() {
        val q = newQueue()
        val a = FakeTask("a"); val b = FakeTask("b")
        q.enqueue(a); q.enqueue(b)
        clock = 11_000
        a.listener!!.onFinished(true, null)
        assertEquals(10L, (q.state("a") as DownloadState.Done).elapsedSeconds)
        assertTrue(q.state("b") is DownloadState.Running)
        assertEquals(1, b.started)
        assertEquals(listOf("b"), q.entries.value.filter { it.state is DownloadState.Running }.map { it.id })
    }

    @Test fun sameDownloadIsNotQueuedTwiceButAFinishedOneIsReplaced() {
        val q = newQueue()
        val a = FakeTask("a")
        assertTrue(q.enqueue(a)); assertFalse(q.enqueue(FakeTask("a")))
        a.listener!!.onFinished(false, "no space")
        assertEquals("no space", (q.state("a") as DownloadState.Failed).message)
        assertTrue(q.enqueue(FakeTask("a")))
        assertEquals(1, q.entries.value.count { it.id == "a" })
    }

    @Test fun progressIsShownWithSpeedAndTime() {
        val q = newQueue()
        val a = FakeTask("a", 10_000)
        q.enqueue(a)
        clock = 1_000; a.listener!!.onBytes(0, 10_000)
        clock = 5_000; a.listener!!.onBytes(4_000, 10_000)
        val s = q.state("a") as DownloadState.Running
        assertEquals(4_000L, s.done); assertEquals(10_000L, s.total)
        assertEquals(1_000L, s.bytesPerSecond); assertEquals(6L, s.etaSeconds)
    }

    @Test fun cancellingTheRunningOneEndsItAsCancelledAndStartsTheNext() {
        val q = newQueue()
        val a = FakeTask("a"); val b = FakeTask("b")
        q.enqueue(a); q.enqueue(b)
        q.cancel("a")
        assertTrue(a.cancelled)
        a.listener!!.onFinished(false, "Cancelled.")
        assertTrue(q.state("a") === DownloadState.Cancelled)
        assertTrue(q.state("b") is DownloadState.Running)
    }

    @Test fun cancellingAWaitingOneNeverStartsIt() {
        val q = newQueue()
        val a = FakeTask("a"); val b = FakeTask("b")
        q.enqueue(a); q.enqueue(b)
        q.cancel("b")
        assertTrue(q.state("b") === DownloadState.Cancelled)
        a.listener!!.onFinished(true, null)
        assertEquals(0, b.started)
    }

    @Test fun moveToFrontMakesItTheNextToRun() {
        val q = newQueue()
        val a = FakeTask("a"); val b = FakeTask("b"); val c = FakeTask("c")
        q.enqueue(a); q.enqueue(b); q.enqueue(c)
        q.moveToFront("c")
        a.listener!!.onFinished(true, null)
        assertTrue(q.state("c") is DownloadState.Running)
        assertTrue(q.state("b") is DownloadState.Queued)
    }

    @Test fun lateReportsFromAFinishedRunAreIgnored() {
        val q = newQueue()
        val a = FakeTask("a"); val b = FakeTask("b")
        q.enqueue(a); q.enqueue(b)
        val old = a.listener!!
        old.onFinished(true, null)
        old.onBytes(999, 1000); old.onFinished(false, "late")
        assertTrue(q.state("a") is DownloadState.Done)
        assertTrue(q.state("b") is DownloadState.Running)
    }

    @Test fun retryQueuesAFailedOneAgain() {
        val q = newQueue()
        val a = FakeTask("a")
        q.enqueue(a); a.listener!!.onFinished(false, "x")
        assertTrue(q.retry("a"))
        assertTrue(q.state("a") is DownloadState.Running)
        assertEquals(2, a.started)
        assertFalse(q.retry("nothing"))
    }

    @Test fun historyIsKeptShortAndRemovable() {
        val q = DownloadQueue({ clock }, { task, listener -> (task as FakeTask).listener = listener; object : DownloadTask.Handle { override fun cancel() {} } }, historyLimit = 2)
        for (i in 1..4) { val t = FakeTask("t$i"); q.enqueue(t); clock += 1000; t.listener!!.onFinished(true, null) }
        assertEquals(listOf("t3", "t4"), q.entries.value.map { it.id }.sorted())
        q.remove("t3")
        assertEquals(listOf("t4"), q.entries.value.map { it.id })
        q.clearFinished()
        assertTrue(q.entries.value.isEmpty())
    }

    @Test fun historyRoundTripsThroughTheFileFormat() {
        val q = newQueue()
        val a = FakeTask("a"); val b = FakeTask("b")
        q.enqueue(a); q.enqueue(b)
        clock = 5_000
        a.listener!!.onFinished(true, null)
        b.listener!!.onFinished(false, "Disk full")
        val text = DownloadHistory.write(q.entries.value)
        val back = DownloadHistory.parse(text)
        assertEquals(2, back.size)
        assertEquals("Disk full", (back.first { it.id == "b" }.state as DownloadState.Failed).message)
        assertTrue(back.first { it.id == "a" }.state is DownloadState.Done)
        assertNull(back.first().task)
    }

    @Test fun aNoteFromTheTaskEndsUpOnTheFinishedEntryAndInTheHistory() {
        val q = newQueue()
        val a = FakeTask("a")
        q.enqueue(a)
        a.listener!!.onNote("Steam sent Windows files.")
        a.listener!!.onFinished(true, null)
        assertEquals("Steam sent Windows files.", (q.state("a") as DownloadState.Done).note)
        val back = DownloadHistory.parse(DownloadHistory.write(q.entries.value))
        assertEquals("Steam sent Windows files.", (back.single().state as DownloadState.Done).note)
        // A note belongs to its own run only.
        val b = FakeTask("b")
        q.enqueue(b); b.listener!!.onFinished(true, null)
        assertEquals("", (q.state("b") as DownloadState.Done).note)
    }

    @Test fun aPausedDownloadKeepsItsProgressLetsTheNextRunAndGoesOnFirst() {
        val q = newQueue()
        val a = FakeTask("a"); val b = FakeTask("b"); val c = FakeTask("c")
        q.enqueue(a); q.enqueue(b); q.enqueue(c)
        a.listener!!.onBytes(400, 1000)
        assertTrue(q.pause("a"))
        assertTrue(a.cancelled)
        a.listener!!.onMessage("still writing")
        assertEquals("Pausing…", (q.state("a") as DownloadState.Running).message)
        assertFalse(q.entry("a")!!.pausable)
        a.listener!!.onFinished(false, "Cancelled.")
        val paused = q.state("a") as DownloadState.Paused
        assertEquals(400L, paused.done); assertEquals(1000L, paused.total)
        assertTrue(q.state("b") is DownloadState.Running)
        assertEquals("a paused one does not count", 2, q.activeCount())
        assertFalse("it is not queued twice", q.enqueue(FakeTask("a")))
        assertTrue(q.resume("a"))
        b.listener!!.onFinished(true, null)
        assertTrue("before c, which waited longer", q.state("a") is DownloadState.Running)
        assertEquals("what it had counts while it checks its files", 400L, q.entry("a")!!.fetched)
        assertEquals(2, a.started)
    }

    @Test fun aWaitingDownloadCanBePausedAndIsSkipped() {
        val q = newQueue()
        val a = FakeTask("a"); val b = FakeTask("b"); val c = FakeTask("c")
        q.enqueue(a); q.enqueue(b); q.enqueue(c)
        assertTrue(q.pause("b"))
        a.listener!!.onFinished(true, null)
        assertTrue(q.state("c") is DownloadState.Running)
        c.listener!!.onFinished(true, null)
        assertTrue("nothing goes on by itself", q.state("b") is DownloadState.Paused)
        q.resume("b")
        assertTrue(q.state("b") is DownloadState.Running)
    }

    @Test fun aCancelledDownloadIsRemovedOnlyAfterItStoppedAndAlsoWhenPausedOrFailed() {
        val discarded = ArrayList<String>()
        var finish: (() -> Unit)? = null
        val q = DownloadQueue({ clock }, { task, listener -> (task as FakeTask).listener = listener; object : DownloadTask.Handle { override fun cancel() { task.cancelled = true } } },
            discarder = { task, done -> discarded.add(task.id); finish = done })
        val a = FakeTask("a"); val b = FakeTask("b")
        q.enqueue(a); q.enqueue(b)
        q.pause("a"); q.cancel("a")
        assertEquals("its files are still being written", emptyList<String>(), discarded)
        a.listener!!.onFinished(false, "Cancelled.")
        assertEquals("cancel wins over pause", listOf("a"), discarded)
        assertTrue(q.state("a") === DownloadState.Removing)
        assertFalse(q.resume("a"))
        finish!!()
        assertTrue(q.state("a") === DownloadState.Cancelled)
        b.listener!!.onFinished(false, "Network")
        assertTrue(q.entry("b")!!.resumable)
        q.cancel("b"); finish!!()
        assertEquals(listOf("a", "b"), discarded)
        assertTrue(q.state("b") === DownloadState.Cancelled)
    }

    @Test fun aDownloadThatCompletesWhileItIsPausedIsDone() {
        val q = newQueue()
        val a = FakeTask("a")
        q.enqueue(a); q.pause("a")
        a.listener!!.onFinished(true, null)
        assertTrue(q.state("a") is DownloadState.Done)
    }

    @Test fun stoppedDownloadsOfAnEarlierRunComeBackPausedAndReplaceOnlyTheirHistory() {
        val q = newQueue()
        val running = FakeTask("r")
        q.restore(listOf(DownloadEntry("a", "Test", "a", "Game a", 1000, DownloadState.Failed("old"), 0, 5)))
        q.enqueue(running)
        fun stopped(id: String) = DownloadEntry(id, "Test", id, "Game $id", 1000, DownloadState.Paused(300, 1000), 0, 0, FakeTask(id), 300)
        q.restoreStopped(listOf(stopped("a"), stopped("r")))
        assertTrue(q.state("a") is DownloadState.Paused)
        assertTrue(q.state("r") is DownloadState.Running)
        assertEquals(2, q.entries.value.size)
    }
}
