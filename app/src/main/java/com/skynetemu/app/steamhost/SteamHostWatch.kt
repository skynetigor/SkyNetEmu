package com.skynetemu.app.steamhost

import com.skynetemu.app.session.OpenSession
import com.skynetemu.app.steam.SteamErrors
import com.winlator.cmod.telemetry.Telemetry
import java.io.File

/** Follows the Steam host of a starting game and reports why it did not sign in: the game then starts without Steam, and only the host's status file says why. */
object SteamHostWatch {
    private const val STEP_MILLIS = 250L
    private const val LIMIT_MILLIS = 240_000L

    /** How long the host may be at it before that counts as stuck. Its own limit is shorter. */
    private const val STUCK_MILLIS = 120_000L

    fun start(folder: File, offline: Boolean, platform: String, appId: Long) {
        if (!Telemetry.isEnabled()) return
        Thread({
            val watch = Progress(offline)
            val begun = System.nanoTime()
            while (true) {
                val elapsed = (System.nanoTime() - begun) / 1_000_000
                if (elapsed > LIMIT_MILLIS || !OpenSession.isOpen || File(folder, "stop.txt").exists()) break
                watch.next(SteamHostFiles.readState(folder), elapsed)?.let { SteamErrors.report(SteamErrors.HOST, it, "platform=$platform" + if (offline) " offline=1" else "", appId) }
                if (watch.over) break
                try { Thread.sleep(STEP_MILLIS) } catch (e: InterruptedException) { break }
            }
        }, "steam-host-watch").apply { isDaemon = true }.start()
    }

    /** The decision, apart from files and time: [next] gives a reason to report, or null. */
    internal class Progress(private val offline: Boolean) {
        var over = false
            private set
        private var startedAt = -1L
        private var last = ""

        fun next(state: HostState?, elapsed: Long): String? {
            if (state == null) return null
            if (startedAt < 0) startedAt = elapsed
            if (state.loggedOn) { over = true; return null }
            if (state.offline) {
                over = true
                return if (offline) null else "went_offline"
            }
            if (state.failed) {
                // Without a connection the batch file starts the host a second time, offline: that one's answer is waited for.
                val reason = state.detail.ifEmpty { "failed" }
                if (reason == last) return null
                last = reason
                startedAt = elapsed
                return reason
            }
            if (elapsed - startedAt < STUCK_MILLIS) return null
            over = true
            return if (last.isEmpty()) "stuck_" + state.state else null
        }
    }
}
