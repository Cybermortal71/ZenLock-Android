package com.zenlock.app.service

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.zenlock.app.AppRepository
import com.zenlock.app.R
import com.zenlock.app.Store
import com.zenlock.app.TimeUpActivity
import com.zenlock.app.ZenLockApp

/**
 * 闹钟接收器：处理「时间到」和「提前 2 分钟提醒」两个闹钟。
 *
 * 用 BroadcastReceiver 而不是直接 PendingIntent 拉 Activity 的原因：
 * Android 10+ 限制从后台启动 Activity，用广播先发通知更稳妥。
 */
class AlarmReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_EXPIRE = "com.zenlock.app.action.ALARM_EXPIRE"
        const val ACTION_WARNING = "com.zenlock.app.action.ALARM_WARNING"
        const val EXTRA_PACKAGE = "extra_package"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val pkg = intent.getStringExtra(EXTRA_PACKAGE) ?: return
        val label = AppRepository.getAppLabel(context, pkg)

        when (intent.action) {
            ACTION_WARNING -> showWarningNotification(context, label)
            ACTION_EXPIRE -> handleExpire(context, pkg, label)
        }
    }

    /** 提前 2 分钟：只发通知提醒，不打断用户 */
    private fun showWarningNotification(context: Context, label: String) {
        try {
            val nm = context.getSystemService(NotificationManager::class.java)
            val notification = NotificationCompat.Builder(context, ZenLockApp.CHANNEL_WARNING)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(R.string.notification_warn_title))
                .setContentText("$label · " + context.getString(R.string.notification_warn_text))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()
            nm.notify((label.hashCode() and 0x7FFFFFFF), notification)
        } catch (e: Exception) {
            // 忽略通知权限问题
        }
    }

    /**
     * 时间到：清除通行证，并尝试弹「时间到」页。
     * 后台弹 Activity 可能被系统限制，失败则由无障碍服务兜底
     * （用户再切换时会重新拦截）。
     */
    private fun handleExpire(context: Context, pkg: String, label: String) {
        // 清除该应用的通行证
        Store.clearPass(context, pkg)

        try {
            val intent = Intent(context, TimeUpActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(TimeUpActivity.EXTRA_PACKAGE, pkg)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            // 后台启动受限，忽略；用户下次切换应用时会再次被拦截
        }
    }
}
