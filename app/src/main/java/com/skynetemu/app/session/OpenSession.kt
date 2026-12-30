package com.skynetemu.app.session

import android.content.Context
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Whether a session (a game, a desktop, an environment) is on screen or in the background. Its programs may use the files of any installed game. */
object OpenSession {
    private val open = AtomicInteger()
    private val timer by lazy { Executors.newSingleThreadScheduledExecutor { Thread(it, "after-session").apply { isDaemon = true } } }

    /** The session's programs are stopped with it; this leaves them the time for that. */
    private const val SETTLE_SECONDS = 8L

    @JvmStatic val isOpen: Boolean get() = open.get() > 0

    @JvmStatic fun opened() { open.incrementAndGet() }

    @JvmStatic
    fun closed(context: Context) {
        val app = context.applicationContext
        timer.schedule({
            if (open.decrementAndGet() == 0) try {
                com.skynetemu.app.steamlibrary.SteamUpdates.swapWaiting(app)
            } catch (e: RuntimeException) {
                android.util.Log.w("OpenSession", "After the session", e)
            }
        }, SETTLE_SECONDS, TimeUnit.SECONDS)
    }
}
