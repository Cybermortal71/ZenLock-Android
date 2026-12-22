package com.zenlock.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import com.zenlock.app.service.AlarmReceiver

/**
 * 全屏悬浮窗拦截层。
 *
 * 为什么用悬浮窗而不是 Activity：
 * Android 10+ 限制「后台启动 Activity」，无障碍服务在后台调 startActivity 会被系统
 * 静默拦截或延迟，导致拦截页无法在目标 App 打开瞬间弹出（华为上尤其明显）。
 *
 * 悬浮窗（SYSTEM_ALERT_WINDOW / TYPE_APPLICATION_OVERLAY）不受该限制，只要用户
 * 已授予「悬浮窗」权限，就能实时、立即盖在任意 App 上方。这是所有「手机锁 App」
 * （番茄ToDo、不做手机控等）的通用做法。
 *
 * UI 复用 activity_intent_dialog.xml 布局。
 */
object BlockOverlay {

    private var overlayView: View? = null

    /**
     * 拦截层关闭时的回调（在 hide 时触发），用于让 AppWatcherService 立即解除 blocking 状态，
     * 避免「被动发现 isShowing()==false」带来的竞态导致重复弹窗。
     */
    var onDismiss: (() -> Unit)? = null

    // 时长档位（分钟）
    private val DURATIONS = intArrayOf(5, 15, 30)

    // 模糊目的关键词
    private val FUZZY_KEYWORDS = arrayOf(
        "随便", "不知道", "无聊", "打发时间", "没什么", "不想说", "看看", "逛逛", "刷刷"
    )
    private const val MAX_PROMPTS = 3

    /** 犹豫期时长（秒）：输入理由后，给用户 15 秒倒数思考 */
    private const val HESITATE_SECONDS = 15

    /** 是否正在显示拦截层 */
    fun isShowing(): Boolean = overlayView != null

    /**
     * 显示拦截层。
     * @param context 上下文
     * @param pkg 目标应用包名
     * @param label 目标应用显示名
     */
    fun show(context: Context, pkg: String, label: String) {
        if (overlayView != null) return

        val appContext = context.applicationContext

        val inflater = LayoutInflater.from(appContext)
        val view = inflater.inflate(R.layout.activity_intent_dialog, null, false)

        // 将目标包名存入根 view 的 tag，避免共享单例字段造成状态串扰
        view.setTag(R.id.tvAppName, pkg)

        // 填充应用名
        view.findViewById<TextView>(R.id.tvAppName).text = label

        // 构建时长档位
        buildDurationChips(appContext, view)

        // 预加载倒数视图（初始隐藏），点「开始使用」后切换到它
        val countdownView = inflater.inflate(R.layout.view_countdown, null, false)
        countdownView.visibility = View.GONE
        (view as android.widget.FrameLayout).addView(
            countdownView,
            android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        // 把倒数视图和包名存起来，供后续阶段切换使用
        view.setTag(R.id.tvCountdown, countdownView)

        // 绑定事件
        bindEvents(appContext, view, pkg)

        // 用应用上下文 + TYPE_APPLICATION_OVERLAY 添加悬浮窗
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            // 必须能接收触摸与键盘输入：不能用 FLAG_NOT_FOCUSABLE，否则 EditText 无法弹键盘
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START

        try {
            wm.addView(view, params)
            overlayView = view
        } catch (e: Exception) {
            // 无悬浮窗权限或其他异常，降级为弹 Toast 提示
            Toast.makeText(appContext, "未授予悬浮窗权限，无法拦截", Toast.LENGTH_LONG).show()
            overlayView = null
        }
    }

    /** 隐藏拦截层 */
    fun hide(context: Context) {
        val view = overlayView ?: return
        val wm = context.applicationContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        try {
            wm.removeView(view)
        } catch (e: Exception) {
            // ignore
        }
        overlayView = null
        // 通知服务拦截层已关闭，解除 blocking
        onDismiss?.invoke()
    }

    private fun buildDurationChips(context: Context, root: View) {
        val group = root.findViewById<android.widget.LinearLayout>(R.id.durationGroup)
        group.removeAllViews()

        var selectedChip: TextView? = null

        DURATIONS.forEachIndexed { index, minutes ->
            val chip = TextView(context).apply {
                text = context.getString(R.string.intent_min, minutes)
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding(0, dp(context, 11), 0, dp(context, 11))
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                ).apply {
                    marginEnd = if (index < DURATIONS.size - 1) dp(context, 8) else 0
                }
                tag = minutes
                setOnClickListener { selectDuration(context, root, minutes, this) }
            }
            if (minutes == 15) selectedChip = chip
            group.addView(chip)
        }

        // 自定义档位
        val customChip = TextView(context).apply {
            text = "自定义"
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, dp(context, 11), 0, dp(context, 11))
            layoutParams = android.widget.LinearLayout.LayoutParams(
                0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            )
            setOnClickListener {
                root.findViewById<View>(R.id.customDurationRow).visibility = View.VISIBLE
                root.findViewById<EditText>(R.id.etCustomMinutes).requestFocus()
            }
        }
        group.addView(customChip)

        // 默认选中 15 分钟
        if (selectedChip != null) selectDuration(context, root, 15, selectedChip!!)
    }

    private fun selectDuration(context: Context, root: View, minutes: Int, selectedChip: TextView) {
        root.findViewById<View>(R.id.customDurationRow).visibility = View.GONE
        val group = root.findViewById<android.widget.LinearLayout>(R.id.durationGroup)
        // 记录选中分钟数到 root 的 tag（用 key 区分，避免与包名 tag 冲突）
        root.setTag(R.id.btnStart, minutes)

        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (child is TextView) {
                val isSelected = child == selectedChip
                child.setBackgroundResource(
                    if (isSelected) R.drawable.bg_chip_selected else R.drawable.bg_chip
                )
                child.setTextColor(
                    context.getColor(
                        if (isSelected) R.color.zen_card else R.color.zen_text_secondary
                    )
                )
            }
        }
    }

    private fun bindEvents(context: Context, root: View, pkg: String) {
        val etPurpose = root.findViewById<EditText>(R.id.etPurpose)
        val tvPurposeHint = root.findViewById<TextView>(R.id.tvPurposeHint)
        val etCustomMinutes = root.findViewById<EditText>(R.id.etCustomMinutes)

        // 初始记录一次 promptCount 到 tag（用 key 区分）
        root.findViewById<View>(R.id.btnStart).setTag(R.id.tvPurposeHint, 0)

        root.findViewById<View>(R.id.btnStart).setOnClickListener {
            // 意图审核通过后，不立即解锁，而是进入 15 秒犹豫期倒数
            onSubmitPurpose(context, root, pkg, etPurpose, tvPurposeHint, etCustomMinutes)
        }

        root.findViewById<View>(R.id.btnBack).setOnClickListener {
            goHome(context, pkg)
        }
    }

    /**
     * 「开始使用」点击：先做意图审核。
     * 审核通过后，不写通行证，而是切换到 15 秒倒数视图，让用户再想一次。
     */
    private fun onSubmitPurpose(
        context: Context,
        root: View,
        pkg: String,
        etPurpose: EditText,
        tvPurposeHint: TextView,
        etCustomMinutes: EditText
    ) {
        val purpose = etPurpose.text.toString().trim()
        val promptCount = (root.findViewById<View>(R.id.btnStart).getTag(R.id.tvPurposeHint) as? Int) ?: 0

        if (purpose.isEmpty()) {
            Toast.makeText(context, R.string.intent_purpose_label, Toast.LENGTH_SHORT).show()
            etPurpose.requestFocus()
            return
        }

        var lowQuality = false
        if (isFuzzyPurpose(purpose)) {
            if (promptCount < MAX_PROMPTS) {
                root.findViewById<View>(R.id.btnStart).setTag(R.id.tvPurposeHint, promptCount + 1)
                val remaining = MAX_PROMPTS - (promptCount + 1)
                val suffix = if (remaining > 0) "（还可以追问 $remaining 次）" else "（最后一次提醒）"
                tvPurposeHint.text = context.getString(R.string.intent_purpose_fuzzy) + suffix
                tvPurposeHint.visibility = View.VISIBLE
                etPurpose.requestFocus()
                return
            }
            lowQuality = true
            tvPurposeHint.visibility = View.GONE
            root.findViewById<View>(R.id.btnStart).setTag(R.id.tvPurposeHint, 0)
        } else {
            tvPurposeHint.visibility = View.GONE
            root.findViewById<View>(R.id.btnStart).setTag(R.id.tvPurposeHint, 0)
        }

        // 解析最终时长（供「确认打开」时使用）
        val customVisible = root.findViewById<View>(R.id.customDurationRow).visibility == View.VISIBLE
        val minutes = if (customVisible) {
            etCustomMinutes.text.toString().toIntOrNull()?.coerceIn(1, 120) ?: 15
        } else {
            (root.getTag(R.id.btnStart) as? Int) ?: 15
        }
        // 把最终时长和低质量标记暂存到 root tag，供倒数结束「确认打开」时读取
        root.setTag(R.id.etPurpose, minutes)
        root.setTag(R.id.tvPurposeHint, if (lowQuality) 1 else 0)

        // 进入 15 秒犹豫期倒数
        startCountdown(context, root, pkg)
    }

    /**
     * 启动 15 秒犹豫期：隐藏表单卡片，显示唯美的倒数视图。
     * 倒数结束后显示「确认打开 / 暂时不用」两个按钮。
     */
    private fun startCountdown(context: Context, root: View, pkg: String) {
        // 隐藏表单卡片（ScrollView）
        hideFormCard(root)

        // 显示倒数视图
        val countdownView = root.getTag(R.id.tvCountdown) as View
        countdownView.visibility = View.VISIBLE

        // 启动呼吸动画
        startBreathAnimation(countdownView)

        // 启动倒数
        runCountdown(context, countdownView, root, pkg)
    }

    /** 隐藏表单卡片（ScrollView） */
    private fun hideFormCard(root: View) {
        root.findViewById<android.widget.ScrollView>(R.id.formScrollView).visibility = View.GONE
    }

    /** 启动呼吸动画（外层 + 内层圆环） */
    private fun startBreathAnimation(countdownView: View) {
        try {
            val outer = countdownView.findViewById<View>(R.id.breathRingOuter)
            val inner = countdownView.findViewById<View>(R.id.breathRingInner)
            outer.startAnimation(android.view.animation.AnimationUtils.loadAnimation(
                countdownView.context, R.anim.breath_scale
            ))
            inner.startAnimation(android.view.animation.AnimationUtils.loadAnimation(
                countdownView.context, R.anim.breath_scale_inner
            ))
        } catch (e: Exception) {
            // 动画加载失败不影响功能
        }
    }

    /**
     * 执行 15 秒倒数。
     * 每秒更新数字，倒数结束后隐藏数字、显示「确认打开/暂时不用」按钮。
     */
    private fun runCountdown(
        context: Context,
        countdownView: View,
        root: View,
        pkg: String
    ) {
        val tvCountdown = countdownView.findViewById<TextView>(R.id.tvCountdown)
        val tvHint = countdownView.findViewById<TextView>(R.id.tvCountdownHint)
        val tvPrompt = countdownView.findViewById<TextView>(R.id.tvCountdownPrompt)
        val btnConfirm = countdownView.findViewById<TextView>(R.id.btnConfirmOpen)
        val btnCancel = countdownView.findViewById<TextView>(R.id.btnCancelOpen)

        val handler = android.os.Handler(android.os.Looper.getMainLooper())

        object : Runnable {
            var remaining = HESITATE_SECONDS
            override fun run() {
                if (remaining > 0) {
                    tvCountdown.text = remaining.toString()
                    remaining--
                    handler.postDelayed(this, 1000)
                } else {
                    // 倒数结束：隐藏数字和提示，显示选择按钮
                    tvCountdown.text = "✓"
                    tvHint.text = context.getString(R.string.countdown_breath)
                    tvPrompt.text = context.getString(R.string.countdown_prompt)
                    handler.postDelayed({
                        tvCountdown.visibility = View.GONE
                        tvHint.visibility = View.GONE
                        btnConfirm.visibility = View.VISIBLE
                        btnCancel.visibility = View.VISIBLE
                    }, 600)
                }
            }
        }.run()

        // 确认打开：真正写通行证并放行
        btnConfirm.setOnClickListener {
            confirmOpen(context, root, pkg)
        }

        // 暂时不用：回桌面
        btnCancel.setOnClickListener {
            goHome(context, pkg)
        }
    }

    /** 「确认打开」：此时才真正写入通行证（缓冲期已通过犹豫期消耗），放行用户 */
    private fun confirmOpen(context: Context, root: View, pkg: String) {
        val minutes = (root.getTag(R.id.etPurpose) as? Int) ?: 15
        val lowQuality = (root.getTag(R.id.tvPurposeHint) as? Int ?: 0) == 1

        // 犹豫期已结束，直接进入规划时长，不再额外加缓冲
        val now = System.currentTimeMillis()
        val expireAt = now + minutes * 60_000L
        Store.setPass(context, pkg, expireAt)

        // 统计
        Store.incrementUnlockCount(context)
        if (lowQuality) Store.incrementLowQualityCount(context)
        Store.setLastUnlock(context, pkg)

        // 设置到期闹钟
        scheduleExpireAlarm(context, pkg, minutes)
        if (minutes > 2) scheduleWarningAlarm(context, pkg, minutes)

        // 收起拦截层，放行用户使用目标应用
        hide(context)
    }

    private fun isFuzzyPurpose(text: String): Boolean {
        val t = text.trim()
        if (t.length < 4) return true
        val lower = t.lowercase()
        return FUZZY_KEYWORDS.any { lower.contains(it) }
    }

    private fun scheduleExpireAlarm(context: Context, packageName: String, minutes: Int) {
        // 到期时间 = 规划时长（犹豫期已在前台消耗，无需再加缓冲）
        val triggerAt = System.currentTimeMillis() + minutes * 60_000L
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = buildAlarmIntent(context, packageName, AlarmReceiver.ACTION_EXPIRE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        } else {
            alarmManager.setExact(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }
    }

    private fun scheduleWarningAlarm(context: Context, packageName: String, minutes: Int) {
        // 提前 2 分钟提醒（在正式规划时长结束前）
        val triggerAt = System.currentTimeMillis() + (minutes - 2) * 60_000L
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = buildAlarmIntent(context, packageName, AlarmReceiver.ACTION_WARNING)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        } else {
            alarmManager.setExact(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }
    }

    private fun buildAlarmIntent(context: Context, packageName: String, action: String): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            this.action = action
            putExtra(AlarmReceiver.EXTRA_PACKAGE, packageName)
        }
        val requestCode = (packageName.hashCode() + action.hashCode()) and 0x7FFFFFFF
        return PendingIntent.getBroadcast(
            context, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun goHome(context: Context, pkg: String) {
        // 先设置 8 秒冷却通行证，防止回桌面瞬间轮询再次读到目标包名导致重复拦截
        Store.setPass(context, pkg, System.currentTimeMillis() + 8_000L)
        hide(context)
        try {
            val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(homeIntent)
        } catch (e: Exception) {
            // ignore
        }
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()
}
