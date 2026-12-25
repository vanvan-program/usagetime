package dev.usagetime.app

import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.usagetime.app.data.LAST_BACKGROUND_AT
import dev.usagetime.app.data.LAST_BACKGROUND_TRIGGER
import dev.usagetime.app.data.UsageTrigger
import dev.usagetime.app.data.WORK_PREFS
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val backgroundTime = DateTimeFormatter.ofPattern("M月d日 HH:mm:ss")

private fun lastBackgroundSave(prefs: SharedPreferences): String? {
    val at = prefs.getLong(LAST_BACKGROUND_AT, 0L)
    if (at <= 0L) return null
    val trigger = prefs.getString(LAST_BACKGROUND_TRIGGER, null)
    val source = when (UsageTrigger.entries.firstOrNull { it.name == trigger }) {
        UsageTrigger.BOOT -> "开机解锁"
        UsageTrigger.UPDATE -> "应用更新"
        UsageTrigger.SCREEN_OFF -> "熄屏"
        UsageTrigger.AFTER_EXIT -> "离开应用"
        UsageTrigger.PERIODIC -> "定时任务"
        else -> "后台任务"
    }
    val time = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(backgroundTime)
    return "$time · $source"
}

@Composable
internal fun BackgroundSettingsRows(recording: Boolean, permitted: Boolean, onError: () -> Unit) {
    val context = LocalContext.current
    var batteryStatus by remember { mutableStateOf("") }
    var lastSave by remember { mutableStateOf<String?>(null) }
    LifecycleResumeEffect(context) {
        val prefs = context.getSharedPreferences(WORK_PREFS, Context.MODE_PRIVATE)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == LAST_BACKGROUND_AT) lastSave = lastBackgroundSave(prefs)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        lastSave = lastBackgroundSave(prefs)
        val power = context.getSystemService(PowerManager::class.java)
        batteryStatus = when {
            context.getSystemService(ActivityManager::class.java).isBackgroundRestricted -> "后台活动受限"
            power.isIgnoringBatteryOptimizations(context.packageName) -> "已豁免电池优化"
            else -> "受系统电池优化管理"
        }
        onPauseOrDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri())
    fun open(vararg targets: Intent) {
        for (intent in targets) {
            try {
                context.startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
                // Some manufacturers remove or rename their settings activities.
            } catch (_: SecurityException) {
                // A vendor activity can be present but restricted to system callers.
            }
        }
        onError()
    }
    SettingRow("最近后台保存", lastSave ?: when {
        !recording -> "自动补记已暂停"
        !permitted -> "请先允许使用情况访问"
        else -> "等待首次后台补记"
    })
    HindsightDivider()
    SettingRow("后台电池设置", "$batteryStatus · 点此调整", onClick = {
        open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), details)
    })
    HindsightDivider()
    SettingRow("自启动设置", "在系统中允许用时记自启动；部分机型在应用信息或手机管家中设置", onClick = {
        val vendorPage = when (Build.MANUFACTURER.lowercase(java.util.Locale.ROOT)) {
            "xiaomi", "redmi", "blackshark" -> Intent().setClassName(
                "com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
            "vivo", "iqoo" -> Intent().setClassName(
                "com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")
            "huawei", "honor" -> Intent().setClassName(
                "com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity")
            "oppo", "oneplus", "realme" -> Intent().setClassName(
                "com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity")
            "samsung" -> Intent().setClassName(
                "com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity")
            else -> null
        }
        open(*listOfNotNull(vendorPage, details).toTypedArray())
    })
}
