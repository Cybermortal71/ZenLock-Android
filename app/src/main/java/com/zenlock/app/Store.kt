package com.zenlock.app

import android.content.Context
import android.content.SharedPreferences

/**
 * 数据存储管理：黑名单、通行证、使用时长统计。
 * 全部本地存储（SharedPreferences），完全离线，不上传任何数据。
 */
object Store {

    private const val PREFS = "zenlock_prefs"
    private const val KEY_BLACKLIST = "blacklist"            // 要限制的应用包名集合
    private const val KEY_PASSES = "passes"                  // 通行证：包名 -> 过期时间戳(ms)
    private const val KEY_LAST_UNLOCK = "last_unlock"        // 最近一次解锁的应用包名（跨进程传递用）
    private const val KEY_USAGE_TOTAL = "usage_total"        // 各应用累计使用秒数
    private const val KEY_UNLOCK_COUNT = "unlock_count"      // 累计解锁次数
    private const val KEY_LOW_QUALITY_COUNT = "low_quality_count" // 低质量目的计数

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---- 黑名单 ----

    fun getBlacklist(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_BLACKLIST, emptySet()) ?: emptySet()

    fun addToBlacklist(context: Context, packageName: String) {
        val cur = getBlacklist(context).toMutableSet()
        cur.add(packageName)
        prefs(context).edit().putStringSet(KEY_BLACKLIST, cur).apply()
    }

    fun removeFromBlacklist(context: Context, packageName: String) {
        val cur = getBlacklist(context).toMutableSet()
        cur.remove(packageName)
        prefs(context).edit().putStringSet(KEY_BLACKLIST, cur).apply()
    }

    // ---- 通行证 ----

    /**
     * 写入通行证：规划时间内放行该应用。
     * 用 commit() 同步落盘：通行证是关键数据，若进程被系统杀死后重启，
     * apply() 的异步落盘可能丢失，导致「退出重进仍需重新验证」。
     * @param packageName 应用包名
     * @param expireAt 过期时间戳(ms)
     */
    fun setPass(context: Context, packageName: String, expireAt: Long) {
        val cur = getPasses(context).toMutableMap()
        cur[packageName] = expireAt
        prefs(context).edit().putString(KEY_PASSES, encodeMap(cur)).commit()
    }

    fun getPasses(context: Context): Map<String, Long> =
        decodeMap(prefs(context).getString(KEY_PASSES, "") ?: "")

    /** 判断某应用是否持有有效通行证；过期则顺带清理 */
    fun hasValidPass(context: Context, packageName: String): Boolean {
        val passes = getPasses(context)
        val expireAt = passes[packageName] ?: return false
        return if (System.currentTimeMillis() < expireAt) {
            true
        } else {
            val cur = passes.toMutableMap()
            cur.remove(packageName)
            prefs(context).edit().putString(KEY_PASSES, encodeMap(cur)).commit()
            false
        }
    }

    fun clearPass(context: Context, packageName: String) {
        val cur = getPasses(context).toMutableMap()
        cur.remove(packageName)
        prefs(context).edit().putString(KEY_PASSES, encodeMap(cur)).commit()
    }

    // ---- 跨进程传递最近一次解锁的应用 ----

    fun setLastUnlock(context: Context, packageName: String) {
        prefs(context).edit().putString(KEY_LAST_UNLOCK, packageName).apply()
    }

    fun getLastUnlock(context: Context): String? =
        prefs(context).getString(KEY_LAST_UNLOCK, null)

    // ---- 使用时长统计 ----

    /** 累加某应用的今日使用秒数 */
    fun addUsageSeconds(context: Context, packageName: String, seconds: Long) {
        if (seconds <= 0) return
        val todayKey = todayKey()
        val prefs = prefs(context)
        val cur = prefs.getString(KEY_USAGE_TOTAL, "") ?: ""
        val map = decodeUsageMap(cur)
        val today = map[todayKey]?.toMutableMap() ?: mutableMapOf()
        today[packageName] = (today[packageName] ?: 0L) + seconds
        map[todayKey] = today
        prefs.edit().putString(KEY_USAGE_TOTAL, encodeUsageMap(map)).apply()
    }

    /** 获取某应用今日使用秒数 */
    fun getTodayUsageSeconds(context: Context, packageName: String): Long {
        val cur = prefs(context).getString(KEY_USAGE_TOTAL, "") ?: ""
        val map = decodeUsageMap(cur)
        return map[todayKey()]?.get(packageName) ?: 0L
    }

    // ---- 计数 ----

    fun incrementUnlockCount(context: Context) {
        prefs(context).edit().putInt(KEY_UNLOCK_COUNT, getUnlockCount(context) + 1).apply()
    }

    fun getUnlockCount(context: Context): Int =
        prefs(context).getInt(KEY_UNLOCK_COUNT, 0)

    fun incrementLowQualityCount(context: Context) {
        prefs(context).edit().putInt(KEY_LOW_QUALITY_COUNT, getLowQualityCount(context) + 1).apply()
    }

    fun getLowQualityCount(context: Context): Int =
        prefs(context).getInt(KEY_LOW_QUALITY_COUNT, 0)

    // ---- 工具 ----

    private fun todayKey(): String {
        val cal = java.util.Calendar.getInstance()
        return "%04d-%02d-%02d".format(
            cal.get(java.util.Calendar.YEAR),
            cal.get(java.util.Calendar.MONTH) + 1,
            cal.get(java.util.Calendar.DAY_OF_MONTH)
        )
    }

    // 简单序列化：包名=时间戳 用分号分隔
    private fun encodeMap(map: Map<String, Long>): String =
        map.entries.joinToString(";") { "${it.key}=${it.value}" }

    private fun decodeMap(raw: String): Map<String, Long> {
        if (raw.isBlank()) return emptyMap()
        val result = mutableMapOf<String, Long>()
        raw.split(";").forEach { part ->
            val idx = part.lastIndexOf('=')
            if (idx > 0) {
                val key = part.substring(0, idx)
                val value = part.substring(idx + 1).toLongOrNull()
                if (value != null) result[key] = value
            }
        }
        return result
    }

    // 使用时长序列化：日期#包名=秒数 用分号分隔
    private fun encodeUsageMap(map: Map<String, Map<String, Long>>): String =
        map.entries.joinToString(";") { entry ->
            val inner = entry.value.entries.joinToString(",") { "${it.key}=${it.value}" }
            "${entry.key}#$inner"
        }

    private fun decodeUsageMap(raw: String): MutableMap<String, Map<String, Long>> {
        val result = mutableMapOf<String, Map<String, Long>>()
        if (raw.isBlank()) return result
        raw.split(";").forEach { part ->
            val hashIdx = part.indexOf('#')
            if (hashIdx <= 0) return@forEach
            val dateKey = part.substring(0, hashIdx)
            val inner = part.substring(hashIdx + 1)
            val innerMap = mutableMapOf<String, Long>()
            inner.split(",").forEach { kv ->
                val idx = kv.lastIndexOf('=')
                if (idx > 0) {
                    val k = kv.substring(0, idx)
                    val v = kv.substring(idx + 1).toLongOrNull()
                    if (v != null) innerMap[k] = v
                }
            }
            result[dateKey] = innerMap
        }
        return result
    }
}
