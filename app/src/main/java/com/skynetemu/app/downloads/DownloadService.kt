package com.skynetemu.app.downloads

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.winlator.cmod.MainActivity
import com.winlator.cmod.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps the process alive while anything downloads or waits (the screen may be closed, the app in the background) and shows the running download as a notification with
 * Pause and Cancel; what finishes leaves its own notification. It ends itself when the queue is empty. It works for every provider: it only reads [DownloadCenter].
 */
class DownloadService : Service() {
    private var wake: PowerManager.WakeLock? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val startedAt = System.currentTimeMillis()
    private val announced = HashSet<String>()
    private var watching = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // The channel is made here, not assumed: a fresh install has none yet, and a foreground notification on a missing channel kills the app.
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(NotificationChannel(MainActivity.NOTIFICATION_CHANNEL_ID, "Winlator", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_PAUSE) {
            DownloadCenter.pauseRunning()
            return START_NOT_STICKY
        }
        val running = DownloadCenter.running()
        if (running == null && DownloadCenter.activeCount() == 0) {
            // Started by the system again after the process died: the downloads went with it.
            startForeground(NOTIFICATION_ID, notification("Downloads", "Nothing to download", null, 0))
            stopForeground(true)
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, notification(running?.title ?: "Downloads", "Starting…", null, DownloadCenter.activeCount() - 1))
        if (wake == null) {
            wake = (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SkyNetEmu::Download").apply { acquire(12 * 60 * 60 * 1000L) }
        }
        if (!watching) {
            watching = true
            scope.launch { DownloadCenter.entries.collect { onEntries(it) } }
        }
        return START_NOT_STICKY
    }

    private fun onEntries(entries: List<DownloadEntry>) {
        // What ended since the service started, once each.
        for (e in entries) {
            if (!e.state.finished || e.state === DownloadState.Cancelled || e.finishedAt < startedAt || !announced.add(e.id + "@" + e.finishedAt)) continue
            val text = when (val s = e.state) {
                is DownloadState.Done -> "Finished in ${DownloadFormat.duration(s.elapsedSeconds)}"
                is DownloadState.Failed -> s.message
                else -> continue
            }
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(
                RESULT_ID + (e.id.hashCode() and 0x3ff),
                NotificationCompat.Builder(this, MainActivity.NOTIFICATION_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_launcher_sky_monochrome).setContentTitle(e.title).setContentText(text).setAutoCancel(true)
                    .setContentIntent(DownloadNavigation.pendingIntent(this)).build())
        }
        val running = entries.firstOrNull { it.state is DownloadState.Running }
        val waiting = entries.count { it.state is DownloadState.Queued }
        if (entries.none { it.state.active }) {
            stopForeground(true)
            stopSelf()
            return
        }
        val state = running?.state as? DownloadState.Running
        val title = running?.title ?: "Downloads"
        val text = when {
            state == null -> if (waiting > 0) "Starting the next download…" else "Removing the files…"
            state.total > 0 && state.done > 0 -> "${DownloadFormat.size(state.done)} of ${DownloadFormat.size(state.total)} · ${DownloadFormat.speed(state.bytesPerSecond)} · " +
                (if (state.etaSeconds >= 0) "${DownloadFormat.duration(state.etaSeconds)} left" else "time left unknown")
            else -> state.message
        }
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIFICATION_ID, notification(title, text, state, waiting))
    }

    private fun notification(title: String, text: String, state: DownloadState.Running?, waiting: Int): Notification {
        val pause = PendingIntent.getService(this, 1, Intent(this, DownloadService::class.java).setAction(ACTION_PAUSE), PendingIntent.FLAG_IMMUTABLE)
        val running = DownloadCenter.running()
        val builder = NotificationCompat.Builder(this, MainActivity.NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_sky_monochrome)
            .setContentTitle("Downloading $title")
            .setContentText(text)
            .setSubText(if (waiting > 0) "$waiting more in the queue" else null)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(DownloadNavigation.pendingIntent(this))
        if (running?.pausable == true) builder.addAction(0, "Pause", pause)
        // Cancelling deletes gigabytes: the app asks first.
        if (running != null) builder.addAction(0, "Cancel", DownloadNavigation.cancelIntent(this, running.id))
        if (state != null && state.total > 0) builder.setProgress(1000, ((state.done.toDouble() / state.total) * 1000).toInt().coerceIn(0, 1000), false)
        else builder.setProgress(0, 0, true)
        return builder.build()
    }

    override fun onDestroy() {
        scope.cancel()
        wake?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 7421
        private const val RESULT_ID = 7500
        const val ACTION_PAUSE = "com.skynetemu.app.downloads.PAUSE"
    }
}

/** Opening the Downloads screen from outside the app (a notification). */
object DownloadNavigation {
    @JvmStatic
    fun pendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .putExtra("selected_menu_item_id", R.id.main_menu_downloads)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(context, 7421, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private const val EXTRA_CANCEL = "cancel_download_id"

    /** The download a notification's Cancel asked about; the Downloads screen shows the question and clears it. */
    val cancelAsked = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** Opens the Downloads screen with the question whether to cancel [id]. */
    fun cancelIntent(context: Context, id: String): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .putExtra("selected_menu_item_id", R.id.main_menu_downloads).putExtra(EXTRA_CANCEL, id)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(context, 7422, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** Called by the activity with each intent it gets. */
    @JvmStatic
    fun fromIntent(intent: Intent?) {
        intent?.getStringExtra(EXTRA_CANCEL)?.let { cancelAsked.value = it; intent.removeExtra(EXTRA_CANCEL) }
    }
}
