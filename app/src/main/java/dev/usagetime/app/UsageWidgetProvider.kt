package dev.usagetime.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.UserManager
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.usagetime.app.data.CategoryPreferences
import dev.usagetime.core.Dates
import dev.usagetime.core.Grain
import dev.usagetime.core.UsageMetric
import dev.usagetime.core.Window
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId

enum class WidgetStyle(
    val label: String,
    val dimensions: String,
    val description: String,
    val provider: Class<out UsageWidgetProvider>,
    val layout: Int,
) {
    QUICK("用时速览", "2×1", "只看今日用时，适合紧凑桌面", QuickWidgetProvider::class.java, R.layout.usage_widget_quick),
    TODAY("今日概览", "3×3", "总用时、昨日同期、小时走势和前三应用", UsageWidgetProvider::class.java, R.layout.usage_widget),
    APPS("应用排行", "4×3", "前五应用的用时、占比和排行", AppsWidgetProvider::class.java, R.layout.usage_widget_apps),
    CATEGORIES("分类分布", "3×2", "分类占比环图与前三分类", CategoriesWidgetProvider::class.java, R.layout.usage_widget_categories),
    WEEK("七日趋势", "4×2", "近七天用时、每日数值和已记录日均", WeekWidgetProvider::class.java, R.layout.usage_widget_week),
}

open class UsageWidgetProvider : AppWidgetProvider() {
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, appWidgetId: Int, options: Bundle) {
        schedule(context)
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) = schedule(context)

    override fun onEnabled(context: Context) = schedule(context)

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) schedule(context, manual = true)
    }

    private fun schedule(context: Context, manual: Boolean = false) {
        val pending = goAsync()
        val appContext = context.applicationContext
        val scope = (appContext as UsageTimeApplication).observationScope
        scope.launch(Dispatchers.IO) {
            try {
                runCatching { enqueue(appContext, manual).result.get() }
            } finally {
                pending?.finish()
            }
        }
    }

    companion object {
        const val ACTION_REFRESH = "dev.usagetime.app.WIDGET_REFRESH"
        const val EXTRA_PAGE = "widget_page"
        const val EXTRA_APP = "widget_app"
        const val EXTRA_WEEK = "widget_week"

        fun installed(context: Context): Map<WidgetStyle, IntArray> {
            val manager = AppWidgetManager.getInstance(context)
            return WidgetStyle.entries.associateWith {
                manager.getAppWidgetIds(ComponentName(context, it.provider))
            }.filterValues { it.isNotEmpty() }
        }

        fun requestUpdate(context: Context) {
            val appContext = context.applicationContext
            val scope = (appContext as? UsageTimeApplication)?.observationScope ?: CoroutineScope(Dispatchers.IO)
            scope.launch {
                if (installed(appContext).isNotEmpty()) {
                    enqueue(appContext, manual = false)
                }
            }
        }

        internal const val MANUAL_REFRESH = "manual-refresh"
        private fun enqueue(context: Context, manual: Boolean) =
            WorkManager.getInstance(context).enqueueUniqueWork(
                if (manual) "usage-widget-manual" else "usage-widget",
                if (manual) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<UsageWidgetWorker>()
                    .setInputData(androidx.work.workDataOf(MANUAL_REFRESH to manual)).build()
            )

        fun refreshIntent(context: Context, style: WidgetStyle, id: Int): PendingIntent =
            PendingIntent.getBroadcast(
                context, id, Intent(context, style.provider).setAction(ACTION_REFRESH),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
    }
}

class QuickWidgetProvider : UsageWidgetProvider()
class AppsWidgetProvider : UsageWidgetProvider()
class CategoriesWidgetProvider : UsageWidgetProvider()
class WeekWidgetProvider : UsageWidgetProvider()

object WidgetUpdater {
    private val refreshMutex = Mutex()

    suspend fun refresh(context: Context, targetStyle: WidgetStyle? = null, targetIds: IntArray? = null, manual: Boolean = false) = refreshMutex.withLock {
        val manager = AppWidgetManager.getInstance(context)
        val targets: Map<WidgetStyle, IntArray> = if (targetStyle != null) {
            val ids = targetIds ?: manager.getAppWidgetIds(ComponentName(context, targetStyle.provider))
            if (ids.isEmpty()) emptyMap() else mapOf(targetStyle to ids)
        } else {
            UsageWidgetProvider.installed(context)
        }
        if (targets.isEmpty() || !context.getSystemService(UserManager::class.java).isUserUnlocked) return
        val preferences = context.getSharedPreferences("usage-settings", Context.MODE_PRIVATE)
        val renderer = WidgetRenderer(context)
        try {
            val store = (context as UsageTimeApplication).store
            if (manual && store.recording && store.permitted()) {
                val elapsed = android.os.SystemClock.elapsedRealtime()
                val last = store.lastCollectionElapsed
                if (last == null || elapsed - last >= 60_000) {
                    // A manual refresh should show the new report before background maintenance runs.
                    try {
                        store.collect(foreground = true)
                    } catch (_: dev.usagetime.app.data.SyncUnavailable) {
                        // Keep the last saved report visible while background collection retries.
                    }
                }
            }
            val now = System.currentTimeMillis()
            val zone = ZoneId.systemDefault()
            val day = Dates.date(now, zone)
            val start = Dates.midnight(day, zone)
            val localTime = Instant.ofEpochMilli(now).atZone(zone).toLocalTime()
            val yesterdayStart = Dates.midnight(day.minusDays(1), zone)
            val yesterdayEnd = day.minusDays(1).atTime(localTime).atZone(zone).toInstant().toEpochMilli()
            val metric = UsageMetric.entries.firstOrNull { it.name == preferences.getString("widget-metric", "") }
                ?: UsageMetric.PRIMARY
            val legacy = preferences.getBoolean("widget-legacy", false)
            val confirmed = preferences.getBoolean("show-confirmed", false)
            suspend fun report(window: Window, grain: Grain) =
                if (legacy) store.aggregateLegacy(window, zone, grain, null)
                else store.aggregate(window, zone, grain, metric, null, confirmed)
            val needsYesterday = targets.keys.any {
                it == WidgetStyle.TODAY || it == WidgetStyle.APPS || it == WidgetStyle.CATEGORIES
            }
            val needsWeek = WidgetStyle.WEEK in targets
            val needsCategories = WidgetStyle.CATEGORIES in targets
            val needsNames = targets.keys.any { it == WidgetStyle.TODAY || it == WidgetStyle.APPS }
            val todayReport = report(Window(start, now), Grain.HOUR)
            val yesterdayReport = if (needsYesterday) {
                report(Window(yesterdayStart, yesterdayEnd), Grain.HOUR)
            } else {
                dev.usagetime.core.UsageReport(Window(yesterdayStart, yesterdayEnd), emptyList(), emptyList(), 0L, false)
            }
            val snapshot = WidgetSnapshot(
                now = now, zone = zone,
                today = todayReport,
                yesterday = yesterdayReport,
                week = if (needsWeek) report(Window(Dates.midnight(day.minusDays(6), zone), now), Grain.DAY) else null,
                assignments = if (needsCategories) CategoryPreferences(context).read() else emptyMap(),
                metricLabel = if (legacy) "旧版用时" else "${metric.label} · ${if (confirmed) "精确记录＋估算" else "仅估算"}",
                lastCollected = store.last(), permitted = store.permitted()
            )
            if (needsNames) {
                store.warmLabels(snapshot.today.apps.map { it.app })
            }
            targets.forEach { (style, ids) ->
                ids.forEach { id ->
                    manager.updateAppWidget(id, renderer.render(style, id, manager.getAppWidgetOptions(id), snapshot, store::cachedLabel))
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            targets.forEach { (style, ids) ->
                ids.forEach { id -> manager.updateAppWidget(id, renderer.error(style, id)) }
            }
            throw error
        }
    }
}

class UsageWidgetWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val context = applicationContext
        if (UsageWidgetProvider.installed(context).isEmpty()) return Result.success()
        if (!context.getSystemService(UserManager::class.java).isUserUnlocked) {
            return if (runAttemptCount < 5) Result.retry() else Result.failure()
        }
        return try {
            WidgetUpdater.refresh(context, manual = inputData.getBoolean(UsageWidgetProvider.MANUAL_REFRESH, false))
            Result.success()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }
}
