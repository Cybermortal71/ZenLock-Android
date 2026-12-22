package com.zenlock.app.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.zenlock.app.MainActivity
import com.zenlock.app.R
import com.zenlock.app.ZenLockApp

/**
 * 前台守护服务：以常驻通知的方式保持进程存活，
 * 缓解华为/国产系统杀后台导致无障碍服务掉线的问题。
 */
class KeeperService : Service() {

    companion object {
        const val ACTION_START = "com.zenlock.app.action.START_KEEPER"
        const val ACTION_STOP = "com.zenlock.app.action.STOP_KEEPER"
        private const val NOTIFICATION_ID = 1001
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopSelf()
            else -> startAsForeground()
        }
        return START_STICKY
    }

    /**
     * 以前台服务方式启动。
     * Android 14+（API 34）要求显式指定 foregroundServiceType，
     * 否则会抛出 MissingForegroundServiceTypeException 崩溃。
     */
    private fun startAsForeground() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, buildNotification())
        }
    }

    private fun buildNotification(): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, ZenLockApp.CHANNEL_KEEPER)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notification_keeper_title))
            .setContentText(getString(R.string.notification_keeper_text))
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }
}
