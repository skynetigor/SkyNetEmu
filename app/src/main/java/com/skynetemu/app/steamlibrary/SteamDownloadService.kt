package com.skynetemu.app.steamlibrary

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.winlator.cmod.MainActivity
import com.winlator.cmod.R

/**
 * Keeps the process alive while a game downloads (the library screen may be closed, the screen may go off) and shows the progress as a notification with a
 * Cancel action. It ends itself when the download has ended.
 */
class SteamDownloadService : Service() {
    private var wake: PowerManager.WakeLock? = null
    private val watcher: (Long, InstallState) -> Unit = { _, state -> onState(state) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // The channel is made here, not assumed: a fresh install has none yet (the activity makes it only at some points), and a foreground notification on a missing
        // channel kills the app ("Bad notification for startForeground").
        val manager = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
        manager.createNotificationChannel(android.app.NotificationChannel(MainActivity.NOTIFICATION_CHANNEL_ID, "Winlator", android.app.NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            SteamDownloads.cancel()
            return START_NOT_STICKY
        }
        if (!SteamDownloads.isRunning()) {
            // Started by the system again after the process died: the download is gone with it.
            startForeground(NOTIFICATION_ID, notification("Steam download", "Stopped", 0, 0))
            stopForeground(true)
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, notification(SteamDownloads.activeName, "Starting…", 0, 0))
        if (wake == null) {
            wake = (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SkyNetEmu::SteamDownload").apply { acquire(6 * 60 * 60 * 1000L) }
            SteamDownloads.watch(watcher)
        }
        return START_NOT_STICKY
    }

    private fun onState(state: InstallState) {
        val name = SteamDownloads.activeName
        when (state) {
            is InstallState.Running -> {
                val text = if (state.total > 0) {
                    "${DownloadFormat.size(state.done)} of ${DownloadFormat.size(state.total)} · ${DownloadFormat.speed(state.bytesPerSecond)} · " +
                        (if (state.etaSeconds >= 0) "${DownloadFormat.duration(state.etaSeconds)} left" else "time left unknown")
                } else state.message
                notify(notification(name, text, state.done, state.total))
            }
            is InstallState.Done -> finish(name, "Installed in ${DownloadFormat.duration(state.elapsedSeconds)}")
            is InstallState.Failed -> finish(name, state.message)
            InstallState.Idle -> Unit
        }
    }

    private fun finish(name: String, text: String) {
        stopForeground(true)
        // A result that stays after the service is gone.
        val manager = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
        manager.notify(NOTIFICATION_ID + 1, NotificationCompat.Builder(this, MainActivity.NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_sky_monochrome).setContentTitle(name).setContentText(text).setAutoCancel(true)
            .setContentIntent(SteamNavigation.pendingIntent(this, SteamDownloads.activeAppId)).build())
        stopSelf()
    }

    private fun notify(notification: Notification) {
        (getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager).notify(NOTIFICATION_ID, notification)
    }

    private fun notification(title: String, text: String, done: Long, total: Long): Notification {
        val open = SteamNavigation.pendingIntent(this, SteamDownloads.activeAppId)
        val cancel = PendingIntent.getService(this, 1, Intent(this, SteamDownloadService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE)
        val builder = NotificationCompat.Builder(this, MainActivity.NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_sky_monochrome)
            .setContentTitle("Downloading $title")
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Cancel", cancel)
        if (total > 0) builder.setProgress(1000, ((done.toDouble() / total) * 1000).toInt().coerceIn(0, 1000), false) else builder.setProgress(0, 0, true)
        return builder.build()
    }

    override fun onDestroy() {
        SteamDownloads.unwatch(watcher)
        wake?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 7421
        const val ACTION_CANCEL = "com.skynetemu.app.steamlibrary.CANCEL"
    }
}
