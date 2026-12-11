package dev.usagetime.app

import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect

@Composable
internal fun BackgroundSettingsRows(onError: () -> Unit) {
    val context = LocalContext.current
    var batteryStatus by remember { mutableStateOf("") }
    LifecycleResumeEffect(context) {
        val power = context.getSystemService(PowerManager::class.java)
        batteryStatus = when {
            context.getSystemService(ActivityManager::class.java).isBackgroundRestricted -> "后台活动受限"
            power.isIgnoringBatteryOptimizations(context.packageName) -> "已豁免电池优化"
            else -> "受系统电池优化管理"
        }
        onPauseOrDispose { }
    }
    val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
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
