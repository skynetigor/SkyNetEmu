package com.skynetemu.app.launch.linux

import android.os.SystemClock
import android.util.Log
import com.winlator.cmod.core.ContainerProcess
import com.winlator.cmod.xenvironment.EnvironmentComponent
import com.winlator.cmod.xenvironment.XEnvironment
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.ArrayDeque
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * The sidecar program could not be started (or did not start listening); the message is for the user and ends the launch before the game starts.
 * [title] and [lead] are the failure dialog's title and its first sentence (BeamMP's wording unless the labels say otherwise).
 */
class SidecarStartException(
    message: String,
    val title: String = "BeamMP did not start",
    val lead: String = "The game was not started because the BeamMP launcher could not be started.",
) : RuntimeException(message)

/** What a sidecar's messages say and how long it may take: the part of a [SidecarPlan] that is about the program, not the process. */
data class SidecarLabels(
    /** How the program is named in a message ("BeamMP launcher": "The BeamMP launcher stopped right after it started"). */
    val name: String,
    /** The log tag, and the supervisor thread's name. */
    val tag: String,
    /** How long the program may take to listen on its port. */
    val startTimeoutMs: Long,
    /** What the message says when the program did not listen in time (a sentence about what it needs). */
    val noListenHint: String,
    /** What the message says after "Port N is already in use by another program, so the <name> cannot start." */
    val portBusyHint: String,
    /** The message for a file the program must have written once it listens but did not (one `%s`: the file). */
    val missingFileMessage: String,
    /** A line the program's own log shows when it is stuck, or null; see [Sidecar]. */
    val stuckSignature: String? = null,
    /** The failure dialog's title and first sentence when the program cannot be started. */
    val failureTitle: String = "BeamMP did not start",
    val failureLead: String = "The game was not started because the BeamMP launcher could not be started.",
)

/** The sidecar program's command, environment and folders, and the local ports it listens on. */
data class SidecarPlan(
    val command: List<String>,
    val environment: Map<String, String>,
    val workingDirectory: String,
    /** Folders to create before the program starts. */
    val directories: List<String>,
    /** The ports that must be free before the program starts; the first one is where it must listen. */
    val ports: List<Int>,
    /** Files that must exist once the program listens. */
    val expectedFiles: List<String> = emptyList(),
    val labels: SidecarLabels,
)

/**
 * A program that runs beside a game session (BeamMP's launcher, BeamNG.Earth's world server). [start] runs it under the session's process
 * supervisor (so it is stopped with the session and no process is left behind), waits until it listens on its local port and throws
 * [SidecarStartException] when it cannot. After that the sidecar keeps it alive: a program that exits is started again (after three short
 * lives in a row it gives up), and its own log is watched for a stuck signature when the labels name one (see [RESTART_ON_STUCK_SIGNATURE]).
 * [stop] ends it for good.
 */
class Sidecar(
    private val environment: XEnvironment,
    private val plan: SidecarPlan,
    /** The program's own log: read for the reason of a failure and for the stuck state. */
    private val launcherLog: File,
) {
    private val lock = Any()
    private val labels = plan.labels

    private fun fail(message: String) = SidecarStartException(message, labels.failureTitle, labels.failureLead)
    private val TAG = labels.tag
    private val executor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, plan.labels.tag.lowercase() + "-supervisor").apply { isDaemon = true }
    }
    private val recentOutput = ArrayDeque<String>()

    @Volatile private var stopping = false
    @Volatile private var starting = true
    @Volatile private var generation = 0
    @Volatile private var exitStatus: Int? = null
    private var process: ContainerProcess? = null
    private var startedAt = 0L
    private var quickFailures = 0
    private var logPosition = 0L

    /** A short line about the launcher for a status display: "starting", "running", "restarting" or what stopped it. */
    @Volatile var status: String = "starting"
        private set

    /** Starts the launcher and returns once it listens; throws [SidecarStartException] otherwise. Blocks: not for the main thread. */
    fun start() {
        try {
            for (dir in plan.directories) File(dir).mkdirs()
            for (port in plan.ports) waitForFreePort(port, PORT_FREE_WAIT_MS)
            launcherLog.delete()
            logPosition = 0L
            launch()
            waitUntilListening(labels.startTimeoutMs)
            checkModInstalled()
        } catch (e: SidecarStartException) {
            shutdown()
            throw e
        } catch (e: RuntimeException) {
            shutdown()
            throw fail("The ${labels.name} could not be started: " + e)
        }
        starting = false
        status = "running"
        executor.scheduleWithFixedDelay({ watchLog() }, LOG_POLL_MS, LOG_POLL_MS, TimeUnit.MILLISECONDS)
    }

    /** Ends the launcher and the supervisor; no restart follows. The session's teardown waits for the process to be gone. */
    fun stop() {
        shutdown()
    }

    private fun shutdown() {
        stopping = true
        status = "stopped"
        executor.shutdownNow()
        synchronized(lock) { process?.requestStop() }
    }

    // ---- one launcher process -------------------------------------------------------------------------------------------------

    private fun launch() {
        val mine: Int
        synchronized(lock) {
            if (stopping) throw fail("The session is ending.")
            mine = ++generation
            exitStatus = null
            val env = plan.environment.map { it.key + "=" + it.value }.toTypedArray()
            process = try {
                environment.startProcess(plan.command.toTypedArray(), env, File(plan.workingDirectory),
                    { status -> onExit(mine, status) }, { line -> onOutput(line) })
            } catch (e: IllegalStateException) {
                throw fail("The ${labels.name} could not be started: " + e.message)
            }
            startedAt = SystemClock.elapsedRealtime()
        }
        Log.i(TAG, "launcher started: " + plan.command.joinToString(" "))
    }

    private fun onOutput(line: String?) {
        if (line.isNullOrEmpty()) return
        Log.i(TAG, line)
        synchronized(recentOutput) {
            recentOutput.addLast(line)
            while (recentOutput.size > RECENT_LINES) recentOutput.removeFirst()
        }
    }

    private fun onExit(mine: Int, code: Int) {
        if (stopping || mine != generation) return
        Log.w(TAG, "launcher exited with status $code")
        exitStatus = code
        if (starting) return   // start() is waiting and reports it
        status = "restarting"
        schedule { restart("the launcher exited with status $code", counted = true) }
    }

    private fun schedule(task: () -> Unit) {
        try {
            executor.schedule({ try { task() } catch (e: RuntimeException) { Log.e(TAG, "supervisor task failed", e) } }, RESTART_DELAY_MS, TimeUnit.MILLISECONDS)
        } catch (e: java.util.concurrent.RejectedExecutionException) {
            // stopping: nothing to restart
        }
    }

    /**
     * Starts the launcher again. A launcher that exited by itself ([counted]) is a failure when it lived less than [QUICK_FAILURE_MS]; after
     * three short lives in a row the sidecar gives up. One that was stopped on purpose does not count.
     */
    private fun restart(reason: String, counted: Boolean) {
        if (stopping) return
        if (counted) {
            val lived = SystemClock.elapsedRealtime() - startedAt
            quickFailures = if (lived < QUICK_FAILURE_MS) quickFailures + 1 else 0
        } else {
            quickFailures = 0
        }
        if (quickFailures >= MAX_QUICK_FAILURES) {
            status = "stopped: the launcher keeps failing"
            Log.e(TAG, "giving up on the launcher: $reason, ${describeFailure()}")
            return
        }
        Log.w(TAG, "restarting the launcher: $reason")
        try {
            for (port in plan.ports) waitForFreePort(port, PORT_FREE_WAIT_MS)
            launcherLog.delete()
            logPosition = 0L
            launch()
            waitUntilListening(labels.startTimeoutMs)
            status = "running"
        } catch (e: SidecarStartException) {
            if (!stopping) {
                status = "stopped: " + e.message
                Log.e(TAG, "the launcher did not come back: " + e.message)
            }
        }
    }

    /** Stops the running launcher on purpose and starts a fresh one. */
    private fun restartNow(reason: String) {
        if (stopping) return
        status = "restarting"
        val old: ContainerProcess?
        synchronized(lock) {
            generation++   // the old process's exit is not a failure
            old = process
        }
        old?.requestStop()
        try {
            old?.awaitStop(STOP_WAIT_MS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            return
        }
        restart(reason, counted = false)
    }

    // ---- readiness, ports and the launcher's own log --------------------------------------------------------------------------

    private fun waitUntilListening(timeoutMs: Long) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (stopping) throw fail("The session is ending.")
            val code = exitStatus
            if (code != null)
                throw fail("The ${labels.name} stopped right after it started (exit status $code).\n\n" + describeFailure())
            if (!portAvailable(plan.ports[0])) return   // something listens: the launcher (the port was free before it started)
            try {
                Thread.sleep(POLL_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw fail("The ${labels.name} start was interrupted.")
            }
        }
        throw fail(
            "The ${labels.name} did not start listening on port ${plan.ports[0]} within ${timeoutMs / 1000} s. " +
                labels.noListenHint + "\n\n" + describeFailure())
    }

    /** Files the program must have written once it listens (BeamMP's launcher puts its mod into the game's mods folder first). */
    private fun checkModInstalled() {
        val missing = plan.expectedFiles.firstOrNull { !File(it).isFile } ?: return
        throw fail(String.format(labels.missingFileMessage, missing) + "\n\n" + describeFailure())
    }

    private fun waitForFreePort(port: Int, waitMs: Long) {
        val deadline = SystemClock.elapsedRealtime() + waitMs
        while (!portAvailable(port)) {
            if (stopping) throw fail("The session is ending.")
            if (SystemClock.elapsedRealtime() >= deadline)
                throw fail(
                    "Port $port is already in use by another program, so the ${labels.name} cannot start. " + labels.portBusyHint)
            try {
                Thread.sleep(POLL_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw fail("The ${labels.name} start was interrupted.")
            }
        }
    }

    /**
     * Whether a program could listen on [port] of the loopback now: tried the way the patched launcher binds (with address reuse). Closed
     * connections that linger in TIME_WAIT after a finished session do not count; a live listener does (Linux refuses the bind then).
     */
    private fun portAvailable(port: Int): Boolean =
        try {
            ServerSocket().use {
                it.reuseAddress = true
                it.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port))
                true
            }
        } catch (e: IOException) {
            false
        }

    /** The last lines of the launcher's output and of its own log, for a message. */
    private fun describeFailure(): String {
        val lines = ArrayList<String>()
        synchronized(recentOutput) { lines.addAll(recentOutput) }
        val file = tail(launcherLog, 12)
        if (file.isNotEmpty()) { lines.clear(); lines.addAll(file) }
        return lines.takeLast(12).joinToString("\n")
    }

    private fun tail(file: File, count: Int): List<String> =
        try {
            if (!file.isFile) emptyList()
            else RandomAccessFile(file, "r").use { f ->
                val length = f.length()
                val size = minOf(length, 8192L).toInt()
                val bytes = ByteArray(size)
                f.seek(length - size)
                f.readFully(bytes)
                String(bytes, Charsets.UTF_8).lines().filter { it.isNotBlank() }.takeLast(count)
            }
        } catch (e: IOException) {
            emptyList()
        }

    /** Reads what the launcher added to its log since the last look; restarts it on the state of the one-connection bug. */
    private fun watchLog() {
        if (stopping || starting) return
        try {
            if (!launcherLog.isFile) return
            RandomAccessFile(launcherLog, "r").use { f ->
                val length = f.length()
                if (length < logPosition) logPosition = 0L   // a new launcher truncated it
                if (length == logPosition) return
                val size = minOf(length - logPosition, MAX_LOG_READ).toInt()
                val bytes = ByteArray(size)
                f.seek(logPosition)
                f.readFully(bytes)
                logPosition += size
                val text = String(bytes, Charsets.UTF_8)
                val signature = labels.stuckSignature
                if (signature != null && signature in text) {
                    if (!RESTART_ON_STUCK_SIGNATURE) {
                        Log.w(TAG, "the launcher reports a connection that is still alive (not restarted: the mod does not log in again after a restart)")
                        return
                    }
                    Log.w(TAG, "the launcher reports a connection that is still alive: restarting it")
                    status = "restarting"
                    executor.submit { restartNow("the launcher was stuck on an old connection") }
                }
            }
        } catch (e: IOException) {
            // the log is a convenience
        } catch (e: java.util.concurrent.RejectedExecutionException) {
            // stopping
        }
    }

    companion object {
        private const val PORT_FREE_WAIT_MS = 10_000L
        private const val POLL_MS = 250L
        private const val LOG_POLL_MS = 2_000L
        private const val RESTART_DELAY_MS = 3_000L
        private const val STOP_WAIT_MS = 4_000L
        private const val QUICK_FAILURE_MS = 20_000L
        private const val MAX_QUICK_FAILURES = 3
        private const val RECENT_LINES = 40
        private const val MAX_LOG_READ = 262_144L


        /**
         * Restart a launcher that logs [STUCK_SIGNATURE]. Off: on the device the Release launcher took three joins and two leaves in one life
         * without the bug, and a launcher restarted under a running game gets its connection back from the mod, but the mod then never
         * completes a login (checked twice), so a restart is not the cure the bug's note suggests. A launcher that exits is still restarted.
         */
        private const val RESTART_ON_STUCK_SIGNATURE = false
    }
}

/**
 * The session part of [Sidecar]: starts the program when the session's components start (before the game's own component, which
 * is added after it) and stops it with them. A program that does not start throws [SidecarStartException], so the game is not started.
 */
class SidecarComponent(
    private val plan: SidecarPlan,
    private val launcherLog: File,
    /** A step that runs before the program starts and returns how to undo it when the component stops (BeamNG.Earth's FEX server). */
    private val prelude: ((XEnvironment) -> (() -> Unit))? = null,
) : EnvironmentComponent() {
    @Volatile private var sidecar: Sidecar? = null
    @Volatile private var undoPrelude: (() -> Unit)? = null

    /** The program's state for a status line; empty before it starts. */
    val status: String get() = sidecar?.status.orEmpty()

    override fun start() {
        undoPrelude = prelude?.invoke(environment)
        val started = Sidecar(environment, plan, launcherLog)
        sidecar = started
        try {
            started.start()
        } catch (e: SidecarStartException) {
            undoPrelude?.invoke()
            throw e
        }
    }

    override fun stop() {
        sidecar?.stop()
        undoPrelude?.invoke()
        undoPrelude = null
    }
}
