package com.winlator.cmod.xserver.extensions;

import android.os.Process;

import java.util.PriorityQueue;
import java.util.concurrent.locks.LockSupport;

/**
 * Runs tasks at a time given in System.nanoTime terms, to within a few tens of microseconds: a thread at display priority
 * sleeps until half a millisecond before the next deadline and spins the rest. A ScheduledThreadPoolExecutor on a
 * normal-priority thread woke up 4 to 13 ms late with the CPU busy, which turned an even frame limit into frames
 * landing one display refresh early or late (28 % of the frames at a 30 FPS limit, 2026-12-20).
 */
final class PrecisionTimer {
    private static final long SPIN_NS = 500_000L;

    private static final class Task implements Comparable<Task> {
        final long deadlineNs;
        final long sequence;
        final Runnable run;

        Task(long deadlineNs, long sequence, Runnable run) {
            this.deadlineNs = deadlineNs;
            this.sequence = sequence;
            this.run = run;
        }

        @Override
        public int compareTo(Task other) {
            int byTime = Long.compare(deadlineNs, other.deadlineNs);
            return byTime != 0 ? byTime : Long.compare(sequence, other.sequence);
        }
    }

    private final Object lock = new Object();
    private final PriorityQueue<Task> queue = new PriorityQueue<>();
    private final Thread thread;
    private long sequence;

    PrecisionTimer(String name) {
        thread = new Thread(this::loop, name);
        thread.setDaemon(true);
        thread.start();
    }

    void schedule(Runnable run, long deadlineNs) {
        synchronized (lock) {
            queue.add(new Task(deadlineNs, sequence++, run));
            lock.notify();
        }
        LockSupport.unpark(thread);
    }

    private void loop() {
        try { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY); } catch (RuntimeException ignored) { }
        while (true) {
            Task task;
            synchronized (lock) {
                while (queue.isEmpty()) {
                    try { lock.wait(); } catch (InterruptedException e) { return; }
                }
                task = queue.peek();
            }
            long remaining = task.deadlineNs - System.nanoTime();
            if (remaining > SPIN_NS) {
                LockSupport.parkNanos(remaining - SPIN_NS);
                continue;   // a task with an earlier deadline may have been added meanwhile
            }
            while (System.nanoTime() < task.deadlineNs) Thread.onSpinWait();
            synchronized (lock) {
                if (queue.peek() != task) continue;   // an earlier one arrived while spinning
                queue.poll();
            }
            try { task.run.run(); } catch (RuntimeException e) { android.util.Log.w("Present", "Timed task failed", e); }
        }
    }
}
