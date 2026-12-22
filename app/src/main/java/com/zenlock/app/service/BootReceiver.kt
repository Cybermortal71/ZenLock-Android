package com.zenlock.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 开机自启：开机后自动启动守护服务，恢复专注守护。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            "android.intent.action.QUICKBOOT_POWERON" -> {
                val serviceIntent = Intent(context, KeeperService::class.java).apply {
                    action = KeeperService.ACTION_START
                }
                try {
                    context.startForegroundService(serviceIntent)
                } catch (e: Exception) {
                    // Android 12+ 从后台启动前台服务可能受限，忽略
                }
            }
        }
    }
}
