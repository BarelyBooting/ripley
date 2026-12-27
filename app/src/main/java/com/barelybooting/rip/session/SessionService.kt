package com.barelybooting.rip.session

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.barelybooting.rip.R

/**
 * Keeps an open BBS session connected while RIPley is not on screen. Android 15 and later close the sockets of an app
 * a few seconds after it leaves the screen, and the system file picker counts: without this, choosing where to save a
 * download ended the session (seen on API 36, 2026-12-26).
 *
 * It holds no connection and does no work. It runs exactly while a session is open, started by Connect and stopped
 * when the session ends, is never restarted by Android, and its notification names no board.
 */
class SessionService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, TITLE, NotificationManager.IMPORTANCE_LOW))
        val back = PendingIntent.getActivity(this, 0, packageManager.getLaunchIntentForPackage(packageName), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(TITLE)
            .setContentText(TEXT)
            .setContentIntent(back)
            .setOngoing(true)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(ID, n)
        } catch (e: IllegalStateException) {
            // Android refuses it when the app has already left the screen. The session goes on without the protection.
            stopSelf()
        }
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL = "session"
        private const val ID = 1
        const val TITLE = "BBS session open"
        const val TEXT = "Tap to return to RIPley."

        fun start(context: Context) {
            try {
                context.startService(Intent(context, SessionService::class.java))
            } catch (e: IllegalStateException) {
                // Not on screen any more; see onStartCommand.
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SessionService::class.java))
        }
    }
}
