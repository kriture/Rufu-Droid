package com.rufusandroid.writer

import android.app.*
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.rufusandroid.R

/**
 * A USB sector write of several GB can take minutes; Android will suspend background
 * work (and the USB connection with it) without a foreground service + notification.
 */
class FlashForegroundService : Service() {

    companion object {
        const val CHANNEL_ID = "flash_progress"
        const val NOTIF_ID = 1001
        const val ACTION_UPDATE = "com.rufusandroid.UPDATE_PROGRESS"
        const val EXTRA_PERCENT = "percent"
        const val EXTRA_SPEED = "speed_mbps"
    }

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Flash progress", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val percent = intent?.getIntExtra(EXTRA_PERCENT, 0) ?: 0
        val speed = intent?.getDoubleExtra(EXTRA_SPEED, 0.0) ?: 0.0
        startForeground(NOTIF_ID, buildNotification(percent, speed))
        return START_NOT_STICKY
    }

    private fun buildNotification(percent: Int, speedMbps: Double): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Writing image to USB drive")
            .setContentText("$percent%% complete".replace("%%", "%") + "  ·  " + "%.1f MB/s".format(speedMbps))
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .setProgress(100, percent, false)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
