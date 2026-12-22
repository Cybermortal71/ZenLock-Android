package com.zenlock.app.service

import android.accessibilityservice.AccessibilityService
import android.app.usage.UsageStatsManager
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.zenlock.app.BlockOverlay
import com.zenlock.app.Store

/**
 * 前台应用检测服务（核心拦截引擎）。
 *
 * 原理：
 * - 监听 TYPE_WINDOW_STATE_CHANGED / TYPE_WINDOWS_CHANGED 事件，读 event.packageName。
 * - 若该包名在黑名单中、且没有有效通行证，则弹全屏悬浮窗拦截层（BlockOverlay）。
 * - 有有效通行证时放行，并持续累计使用时长。
 *
 * 华为兼容性处理（关键）：
 * 华为 EMUI/HarmonyOS 对后台无障碍服务的事件投递做节流，导致「打开目标 App 瞬间
 * 收不到事件，切回本 App 才补投递」。为对抗此问题：
 * 1. 服务连接后添加一个 1×1 透明的 TYPE_ACCESSIBILITY_OVERLAY 保持服务「活跃」；
 * 2. 启动一个低频轮询线程，用 UsageStatsManager 兜底读取当前前台应用。
 *
 * 只读取包名，不读取屏幕内容（canRetrieveWindowContent = false），隐私最小化。
 */
class AppWatcherService : AccessibilityService() {

    private var lastForegroundPackage: String? = null
    private var usageStartTime: Long = 0L
    private val handler = Handler(Looper.getMainLooper())

    /** 避免在拦截页停留期间反复触发（唯一去重判据） */
    private var blocking = false

    /** 保持服务活跃的 1×1 透明 overlay */
    private var keepAliveView: View? = null

    /** 轮询兜底线程 */
    private var pollThread: Thread? = null
    @Volatile
    private var pollRunning = false

    /** 轮询间隔：从 500ms 缩短到 300ms，更快捕获前台切换（华为事件节流下的关键兜底） */
    private val POLL_INTERVAL_MS = 300L

    /** 轮询时间窗：查询最近 N 毫秒的使用记录 */
    private val POLL_WINDOW_MS = 6_000L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val type = event.eventType
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) return

        val pkg = event.packageName?.toString() ?: return
        onForegroundPackageChanged(pkg)
    }

    private fun onForegroundPackageChanged(pkg: String) {
        // 忽略自身应用（拦截页、主界面等）
        if (pkg == packageName) {
            // 回到自身应用时，结束上一个应用的使用计时
            endUsageSegment()
            lastForegroundPackage = pkg
            return
        }

        // 拦截层正在显示期间，直接忽略所有前台切换上报（事件 + 轮询都可能重复）
        // 这是防止「同一软件弹两次」的核心：拦截期间冻结一切去重状态变更。
        if (blocking) return

        // 包名未变化则跳过
        if (pkg == lastForegroundPackage) return

        // 切换应用：结束上一段计时，开始新一段
        endUsageSegment()
        lastForegroundPackage = pkg
        usageStartTime = System.currentTimeMillis()

        handleForegroundApp(pkg)
    }

    private fun handleForegroundApp(pkg: String) {
        val blacklist = Store.getBlacklist(this)
        if (pkg !in blacklist) return

        // 有有效通行证 → 放行，继续计时（最高优先级，缓冲期/规划期内均放行）
        if (Store.hasValidPass(this, pkg)) return

        // 需要拦截：blocking 期间不再重复弹
        if (blocking) return
        blocking = true
        launchBlockDialog(pkg)
    }

    private fun launchBlockDialog(pkg: String) {
        // 用悬浮窗拦截层，而非 startActivity（后者在 Android 10+ 后台会被限制/延迟）
        BlockOverlay.show(this, pkg, resolveLabel(pkg))
    }

    /** 结束当前使用计时片段，写入时长统计 */
    private fun endUsageSegment() {
        val pkg = lastForegroundPackage
        if (pkg != null && pkg != packageName && usageStartTime > 0) {
            val seconds = (System.currentTimeMillis() - usageStartTime) / 1000
            if (seconds > 0) {
                Store.addUsageSeconds(this, pkg, seconds)
            }
        }
        usageStartTime = 0L
    }

    private fun resolveLabel(pkg: String): String {
        return try {
            val pm = packageManager
            val appInfo = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(appInfo).toString()
        } catch (e: Exception) {
            pkg
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        blocking = false
        lastForegroundPackage = null
        usageStartTime = 0L
        // 注册拦截层关闭回调：拦截层 hide 时立即解除 blocking，避免重复弹窗竞态
        BlockOverlay.onDismiss = {
            blocking = false
        }
        // 清理可能残留的拦截悬浮窗
        if (BlockOverlay.isShowing()) BlockOverlay.hide(this)
        // 添加保持活跃的透明 overlay，对抗华为事件节流
        addKeepAliveOverlay()
        // 启动轮询兜底
        startPolling()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        endUsageSegment()
        return super.onUnbind(intent)
    }

    override fun onInterrupt() {
        // 无需处理
    }

    override fun onDestroy() {
        endUsageSegment()
        stopPolling()
        removeKeepAliveOverlay()
        if (BlockOverlay.isShowing()) BlockOverlay.hide(this)
        // 清理回调，避免泄漏到已销毁的服务实例
        BlockOverlay.onDismiss = null
        super.onDestroy()
    }

    // ---- 保持活跃 overlay ----

    /** 添加 1×1 透明 TYPE_ACCESSIBILITY_OVERLAY，让系统视本服务为「活跃」，减少事件节流 */
    private fun addKeepAliveOverlay() {
        if (keepAliveView != null) return
        try {
            val view = View(this).apply {
                setBackgroundColor(Color.TRANSPARENT)
            }
            val params = WindowManager.LayoutParams(
                1, 1,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
            params.gravity = Gravity.TOP or Gravity.START
            val wm = getSystemService(WINDOW_SERVICE) as WindowManager
            wm.addView(view, params)
            keepAliveView = view
        } catch (e: Exception) {
            // 某些机型不支持 TYPE_ACCESSIBILITY_OVERLAY，忽略
            keepAliveView = null
        }
    }

    private fun removeKeepAliveOverlay() {
        val view = keepAliveView ?: return
        try {
            val wm = getSystemService(WINDOW_SERVICE) as WindowManager
            wm.removeView(view)
        } catch (e: Exception) {
            // ignore
        }
        keepAliveView = null
    }

    // ---- 轮询兜底 ----

    private fun startPolling() {
        if (pollRunning) return
        pollRunning = true
        pollThread = Thread {
            while (pollRunning) {
                try {
                    pollForegroundPackage()
                } catch (e: Exception) {
                    // ignore
                }
                try {
                    Thread.sleep(POLL_INTERVAL_MS)
                } catch (e: InterruptedException) {
                    break
                }
            }
        }.apply {
            name = "ZenLock-ForegroundPoller"
            isDaemon = true
            start()
        }
    }

    private fun stopPolling() {
        pollRunning = false
        pollThread?.interrupt()
        pollThread = null
    }

    /** 用 UsageStatsManager 兜底读取当前前台应用（部分机型需要 PACKAGE_USAGE_STATS 权限） */
    private fun pollForegroundPackage() {
        val pkg = try {
            val usm = getSystemService(USAGE_STATS_SERVICE) as? UsageStatsManager ?: return
            val now = System.currentTimeMillis()
            val stats = usm.queryUsageStats(
                UsageStatsManager.INTERVAL_DAILY, now - POLL_WINDOW_MS, now
            ) ?: return
            if (stats.isEmpty()) return
            var recent: android.app.usage.UsageStats? = null
            for (s in stats) {
                if (recent == null || s.lastTimeUsed > recent.lastTimeUsed) {
                    recent = s
                }
            }
            recent?.packageName
        } catch (e: Exception) {
            null
        }
        if (pkg != null) {
            handler.post { onForegroundPackageChanged(pkg) }
        }
    }
}
