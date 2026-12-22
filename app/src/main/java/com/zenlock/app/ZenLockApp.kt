package com.zenlock.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build

class ZenLockApp : Application() {

    companion object {
        const val CHANNEL_KEEPER = "zenlock_keeper"
        const val CHANNEL_WARNING = "zenlock_warning"
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)

            val keeper = NotificationChannel(
                CHANNEL_KEEPER,
                getString(R.string.notification_channel_keeper),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "保持守护服务运行"
                setShowBadge(false)
            }

            val warning = NotificationChannel(
                CHANNEL_WARNING,
                getString(R.string.notification_warn_title),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "专注时间提醒"
            }

            nm.createNotificationChannel(keeper)
            nm.createNotificationChannel(warning)
        }
    }
}
