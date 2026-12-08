package com.liaisonos.tnc25

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder

/**
 * Foreground service skeleton. Phase 3 moves the running modem + KISS/TCP
 * server in here so the TNC survives backgrounding, exactly like direwolf
 * keeps running on a LiaisonOS box when no terminal is attached.
 */
class TncService : Service() {

    companion object {
        private const val CHANNEL_ID = "tnc"
        private const val NOTIF_ID = 1

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, TncService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, TncService::class.java))
        }
    }

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "TNC running", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val n: Notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_tnc)
            .setContentTitle("TNC25")
            .setContentText("Soft TNC running")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, n)
        Tnc.start(this)
        return START_STICKY
    }

    override fun onDestroy() {
        Tnc.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
