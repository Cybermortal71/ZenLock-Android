package com.zenlock.app

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable

/**
 * 已安装应用信息：包名、显示名称、图标。
 * 用于主界面展示可选应用列表。
 */
data class AppInfo(
    val packageName: String,
    val label: String,
    val icon: Drawable?
)

object AppRepository {

    /**
     * 获取可启动的应用列表（排除系统核心应用，按名称排序）。
     */
    fun getLaunchableApps(context: Context): List<AppInfo> {
        val pm = context.packageManager
        val intent = android.content.Intent(android.content.Intent.ACTION_MAIN).apply {
            addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        }
        val resolveInfos = try {
            pm.queryIntentActivities(intent, 0)
        } catch (e: Exception) {
            emptyList()
        }

        return resolveInfos.mapNotNull { ri ->
            val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
            // 排除自身
            if (pkg == context.packageName) return@mapNotNull null
            val label = try {
                ri.loadLabel(pm).toString()
            } catch (e: Exception) {
                pkg
            }
            val icon = try {
                ri.loadIcon(pm)
            } catch (e: Exception) {
                null
            }
            AppInfo(pkg, label, icon)
        }.distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    /** 根据包名获取应用显示名称 */
    fun getAppLabel(context: Context, packageName: String): String {
        return try {
            val pm = context.packageManager
            val appInfo = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(appInfo).toString()
        } catch (e: Exception) {
            packageName
        }
    }

    /** 根据包名获取应用图标 */
    fun getAppIcon(context: Context, packageName: String): Drawable? {
        return try {
            context.packageManager.getApplicationIcon(packageName)
        } catch (e: Exception) {
            null
        }
    }

    /** 判断是否为系统应用（用于可选地过滤） */
    fun isSystemApp(context: Context, packageName: String): Boolean {
        return try {
            val ai = context.packageManager.getApplicationInfo(packageName, 0)
            (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        } catch (e: Exception) {
            false
        }
    }
}
