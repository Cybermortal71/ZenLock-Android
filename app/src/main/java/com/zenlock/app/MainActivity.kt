package com.zenlock.app

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.zenlock.app.databinding.ActivityMainBinding
import com.zenlock.app.service.KeeperService

/**
 * 主界面：管理要限制的应用、权限引导、使用时长概览。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var adapter: LockedAppAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupRecyclerView()
        bindEvents()
        requestNotificationPermission()
        startKeeperService()
    }

    override fun onResume() {
        super.onResume()
        refreshAll()
    }

    private fun setupRecyclerView() {
        adapter = LockedAppAdapter(emptyList()) { pkg ->
            Store.removeFromBlacklist(this, pkg)
            refreshAll()
        }
        binding.rvLockedApps.layoutManager = LinearLayoutManager(this)
        binding.rvLockedApps.adapter = adapter
    }

    private fun bindEvents() {
        binding.btnAdd.setOnClickListener { showAppPicker() }
        binding.btnAccessibility.setOnClickListener {
            PermissionHelper.openAccessibilitySettings(this)
        }
        binding.btnOverlay.setOnClickListener {
            PermissionHelper.openOverlaySettings(this)
        }
        binding.btnBattery.setOnClickListener {
            showBatteryGuide()
        }
        binding.btnUsage.setOnClickListener {
            PermissionHelper.openUsageAccessSettings(this)
        }
    }

    private fun startKeeperService() {
        val intent = Intent(this, KeeperService::class.java).apply {
            action = KeeperService.ACTION_START
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    /** Android 13+ 需要动态申请通知权限，否则前台服务通知被静默屏蔽 */
    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (!PermissionHelper.hasNotificationPermission(this)) {
                requestPermissions(
                    arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
                    100
                )
            }
        }
    }

    /** 刷新黑名单列表 + 权限状态 */
    private fun refreshAll() {
        val blacklist = Store.getBlacklist(this).toList()
        binding.tvLockedCount.text = getString(R.string.main_locked_count, blacklist.size)

        adapter = LockedAppAdapter(blacklist) { pkg ->
            Store.removeFromBlacklist(this, pkg)
            refreshAll()
        }
        binding.rvLockedApps.adapter = adapter

        refreshPermissionStatus()
    }

    private fun refreshPermissionStatus() {
        // 无障碍
        val accEnabled = PermissionHelper.isAccessibilityEnabled(this)
        binding.btnAccessibility.text =
            getString(if (accEnabled) R.string.perm_granted else R.string.perm_go_set)
        binding.btnAccessibility.setTextColor(
            getColor(if (accEnabled) R.color.zen_success else R.color.zen_green)
        )

        // 悬浮窗
        val overlayEnabled = PermissionHelper.canDrawOverlays(this)
        binding.btnOverlay.text =
            getString(if (overlayEnabled) R.string.perm_granted else R.string.perm_go_set)
        binding.btnOverlay.setTextColor(
            getColor(if (overlayEnabled) R.color.zen_success else R.color.zen_green)
        )

        // 使用情况访问
        val usageEnabled = PermissionHelper.hasUsageStatsPermission(this)
        binding.btnUsage.text =
            getString(if (usageEnabled) R.string.perm_granted else R.string.perm_go_set)
        binding.btnUsage.setTextColor(
            getColor(if (usageEnabled) R.color.zen_success else R.color.zen_green)
        )

        // 电池优化
        val batteryEnabled = PermissionHelper.isIgnoringBatteryOptimizations(this)
        binding.btnBattery.text =
            getString(if (batteryEnabled) R.string.perm_granted else R.string.perm_battery_guide)
        binding.btnBattery.setTextColor(
            getColor(if (batteryEnabled) R.color.zen_success else R.color.zen_green)
        )
    }

    /** 弹出「关闭电池优化」图文引导（华为机型跳转不稳定，改为手动引导） */
    private fun showBatteryGuide() {
        val dialogView = LayoutInflater.from(this)
            .inflate(R.layout.dialog_battery_guide, null, false)

        val dialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.perm_battery_title))
            .setView(dialogView)
            .setPositiveButton("知道了", null)
            .setNegativeButton("跳转到应用设置") { _, _ ->
                PermissionHelper.openAppSettingsPublic(this)
            }
            .create()
        dialog.show()
    }

    /** 弹出应用选择器 */
    private fun showAppPicker() {
        val apps = AppRepository.getLaunchableApps(this)
        if (apps.isEmpty()) {
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setMessage("未能获取应用列表，请确认已授予「查询应用」权限")
                .setPositiveButton("好", null)
                .show()
            return
        }

        // 用带搜索框的对话框展示
        val dialogView = LayoutInflater.from(this)
            .inflate(R.layout.dialog_app_picker, null, false)
        val searchInput = dialogView.findViewById<EditText>(R.id.etSearch)
        val recycler = dialogView.findViewById<RecyclerView>(R.id.rvApps)
        val emptyHint = dialogView.findViewById<TextView>(R.id.tvEmpty)

        val adapter = AppSelectAdapter(apps) { app ->
            Store.addToBlacklist(this, app.packageName)
            refreshAll()
            // 关闭对话框
            (recycler.tag as? AlertDialog)?.dismiss()
        }
        recycler.layoutManager = LinearLayoutManager(this)
        recycler.adapter = adapter

        // 搜索过滤
        searchInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                val query = s?.toString()?.trim()?.lowercase() ?: ""
                val filtered = apps.filter { it.label.lowercase().contains(query) }
                recycler.adapter = AppSelectAdapter(filtered) { app ->
                    Store.addToBlacklist(this@MainActivity, app.packageName)
                    refreshAll()
                    (recycler.tag as? AlertDialog)?.dismiss()
                }
                emptyHint.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })

        val dialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.main_add_app))
            .setView(dialogView)
            .setNegativeButton("取消", null)
            .create()

        recycler.tag = dialog
        dialog.show()
    }
}
