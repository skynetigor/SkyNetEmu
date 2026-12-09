package com.skynetemu.app.session

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.winlator.cmod.R
import com.winlator.cmod.XServerDisplayActivity

/** What [SessionNotification] reads from the session. The two ids are static, non-final fields of the activity: read at the moment of the call. */
interface SessionNotificationHost {
    val activity: AppCompatActivity
    val notificationChannelId: String
    val notificationId: Int
}

/** The "Winlator is running" notification and its channel. Moved out of XServerDisplayActivity as it was (the same calls in the same order). */
class SessionNotification(private val host: SessionNotificationHost) {
    private fun createChannel() {
        val name = "Winlator"
        val description = "Winlator XServer Messages"
        val importance = NotificationManager.IMPORTANCE_HIGH
        val channel = NotificationChannel(host.notificationChannelId, name, importance)
        channel.description = description
        val notificationManager = host.activity.getSystemService(NotificationManager::class.java)
        notificationManager.createNotificationChannel(channel)
    }

    /** Creates the channel and posts the notification (the block that was inline in `onCreate`). */
    fun post() {
        val activity = host.activity
        createChannel()

        val notificationIntent = Intent(activity, XServerDisplayActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(activity, 0, notificationIntent, PendingIntent.FLAG_IMMUTABLE)
        val builder = NotificationCompat.Builder(activity, host.notificationChannelId)
            .setSmallIcon(R.drawable.ic_stat_ab_gear_0011)
            .setContentTitle("Winlator")
            .setContentText("Winlator is running, do not kill or swipe this notification")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pendingIntent)
            .setAutoCancel(false)

        NotificationManagerCompat.from(activity).notify(host.notificationId, builder.build())
    }
}
