package com.zenlock.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.zenlock.app.databinding.ActivityTimeupBinding
import com.zenlock.app.service.AlarmReceiver

/**
 * 时间到页：规划时间用完时弹出，可选「延长 5 分钟」或「就此停手」。
 */
class TimeUpActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_PACKAGE = "extra_package"
        private const val EXTEND_MINUTES = 5
    }

    private lateinit var binding: ActivityTimeupBinding
    private var targetPackage: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTimeupBinding.inflate(layoutInflater)
        setContentView(binding.root)

        targetPackage = intent.getStringExtra(EXTRA_PACKAGE) ?: ""

        val label = if (targetPackage.isNotEmpty()) {
            AppRepository.getAppLabel(this, targetPackage)
        } else {
            getString(R.string.app_name)
        }
        binding.tvTimeUpTitle.text = getString(R.string.timeup_title, label)

        bindEvents()
    }

    private fun bindEvents() {
        binding.btnExtend.setOnClickListener { extendFiveMinutes() }
        binding.btnClose.setOnClickListener { stopNow() }
    }

    /** 延长 5 分钟 */
    private fun extendFiveMinutes() {
        val now = System.currentTimeMillis()
        // 「延长」发生在时间到之后，用户已在应用中，无需再犹豫，直接进入延长时长
        val expireAt = now + EXTEND_MINUTES * 60_000L
        Store.setPass(this, targetPackage, expireAt)

        // 重新设置到期闹钟
        scheduleExpireAlarm(targetPackage, EXTEND_MINUTES)

        // 结束本页，回到目标应用
        finish()
    }

    /** 就此停手：清除通行证，回到桌面 */
    private fun stopNow() {
        Store.clearPass(this, targetPackage)
        finish()
        goHome()
    }

    private fun scheduleExpireAlarm(packageName: String, minutes: Int) {
        // 到期时间 = 延长时长
        val triggerAt = System.currentTimeMillis() + minutes * 60_000L
        val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(this, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_EXPIRE
            putExtra(AlarmReceiver.EXTRA_PACKAGE, packageName)
        }
        // 与 BlockOverlay.buildAlarmIntent 保持一致的 requestCode 计算方式（含 action），
        // 确保同一包名的 PendingIntent 能正确覆盖更新
        val requestCode = (packageName.hashCode() + AlarmReceiver.ACTION_EXPIRE.hashCode()) and 0x7FFFFFFF
        val pi = PendingIntent.getBroadcast(
            this, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        } else {
            alarmManager.setExact(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }
    }

    private fun goHome() {
        try {
            val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(homeIntent)
        } catch (e: Exception) {
            // ignore
        }
    }

    override fun onBackPressed() {
        // 时间到页不允许用返回键绕过
        // 直接停手回到桌面
        stopNow()
    }
}
