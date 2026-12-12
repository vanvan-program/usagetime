package dev.usagetime.app

import dev.usagetime.core.AppTotal
import dev.usagetime.core.Bucket
import dev.usagetime.core.Dates
import dev.usagetime.core.Grain
import dev.usagetime.core.Period
import dev.usagetime.core.Reports
import dev.usagetime.core.UsageReport
import dev.usagetime.core.Window
import dev.usagetime.core.durationText
import java.time.LocalDate
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/** Read a zero total only when every elapsed bucket is known; a positive total is still useful with gaps. */
internal fun UsageReport.unavailableTotalLabel(): String? {
    if (total > 0 || (buckets.isNotEmpty() && buckets.all { it.complete })) return null
    val observed = coveredMillis > 0 || buckets.any { it.available } || (quality?.provisional ?: 0L) > 0
    return if (observed) "用时待确认" else "暂无可用记录"
}

/** Pure presentation helpers shared across overview, apps, compare, and settings screens. */
internal val dev.usagetime.core.UsageMetric.displayLabel: String
    get() = if (this == dev.usagetime.core.UsageMetric.PRIMARY) "屏幕使用时长" else "前台显示时长"

internal object UsagePresentation {
    const val precise = "精确记录"
    const val estimated = "估算"
    const val unassigned = "无法归属"
    const val ongoing = "进行中"

    private val sameYearDateFormatter = DateTimeFormatter.ofPattern("M月d日")
    private val crossYearDateFormatter = DateTimeFormatter.ofPattern("yyyy.M.d")
    private val hourTick = DateTimeFormatter.ofPattern("HH:mm")
    private val dayTick = DateTimeFormatter.ofPattern("M/d")

    fun detailBuckets(buckets: List<Bucket>, byDuration: Boolean): List<Bucket> {
        val newestFirst = buckets.asReversed()
        if (!byDuration) return newestFirst
        return newestFirst.sortedByDescending { if (it.available) it.millis else Long.MIN_VALUE }
    }

    fun detailRank(apps: List<AppTotal>, pkg: String?): Int? {
        val index = apps.indexOfFirst { it.app == pkg }
        return if (index >= 0) index + 1 else null
    }

    fun trendBuckets(report: UsageReport, period: Period, now: Long, zone: ZoneId): List<Bucket> {
        if (report.window.end != now) return report.buckets
        val today = Dates.date(now, zone)
        val end = when (period) {
            Period.TODAY -> Dates.midnight(today.plusDays(1), zone)
            Period.WEEK -> Dates.fullWeek(today, zone).end
            Period.MONTH -> Dates.fullMonth(today, zone).end
            else -> return report.buckets
        }
        val hourly = period == Period.TODAY
        val future = Reports.slots(Window(Dates.midnight(today, zone), end), zone, if (hourly) Grain.HOUR else Grain.DAY)
            .filter { it.start >= now }
        if (future.isEmpty()) return report.buckets
        return report.buckets + future.map {
            val label = Instant.ofEpochMilli(it.start).atZone(zone).format(if (hourly) hourTick else dayTick)
            Bucket(it.start, it.end, label, 0L, complete = false, available = false)
        }
    }

    class SearchableApps(apps: List<AppTotal>, sortByName: Boolean, label: (String) -> String) {
        private val names = apps.associate { it.app to label(it.app) }
        private val ordered = if (sortByName) apps.sortedBy { names.getValue(it.app) } else apps

        fun matching(query: String): List<AppTotal> {
            if (query.isEmpty()) return ordered
            return ordered.filter {
                names.getValue(it.app).contains(query, ignoreCase = true) || it.app.contains(query, ignoreCase = true)
            }
        }
    }

    fun compareAppDeltas(
        current: List<AppTotal>,
        previous: List<AppTotal>
    ): List<Pair<String, Long>> {
        val currentMap = current.associate { it.app to it.millis }
        val previousMap = previous.associate { it.app to it.millis }
        return (currentMap.keys + previousMap.keys)
            .map { pkg -> pkg to ((currentMap[pkg] ?: 0L) - (previousMap[pkg] ?: 0L)) }
            .sortedByDescending { abs(it.second) }
    }

    fun comparisonHeadline(diffMillis: Long, canCompare: Boolean, partial: Boolean): String = when {
        !canCompare -> "记录不足，暂时无法比较"
        diffMillis == 0L -> "${if (partial) "已统计用时" else "使用时长"}相同"
        diffMillis < 0 -> "${if (partial) "已统计用时" else ""}少用了 ${durationText(abs(diffMillis))}"
        else -> "${if (partial) "已统计用时" else ""}多用了 ${durationText(diffMillis)}"
    }

    fun comparisonDeltaPercent(currentTotal: Long, previousTotal: Long, canCompare: Boolean): String {
        val diff = currentTotal - previousTotal
        return when {
            !canCompare -> "缺失不是零"
            previousTotal > 0 -> "%+.1f%%".format(Locale.CHINA, diff.toDouble() / previousTotal * 100)
            currentTotal > 0 -> "新增使用"
            else -> "均为零"
        }
    }

    fun periodTitle(period: Period): String = when (period) {
        Period.TODAY -> "今天"
        Period.WEEK -> "本周"
        Period.DAYS7 -> "最近 7 天"
        Period.MONTH -> "本月"
        Period.DAYS30 -> "最近 30 天"
        Period.ALL -> "全部记录"
        Period.CUSTOM -> "自选日期"
    }

    fun periodShortLabel(period: Period): String = when (period) {
        Period.DAYS7 -> "7天"
        Period.DAYS30 -> "30天"
        Period.ALL -> "全部"
        else -> period.label
    }

    fun windowLabel(
        window: Window,
        zone: ZoneId,
        referenceYear: Int = LocalDate.now(zone).year,
        compact: Boolean = false
    ): String {
        val start = Dates.date(window.start, zone)
        val end = Dates.date((window.end - 1).coerceAtLeast(window.start), zone)
        val format = when {
            start.year != referenceYear || start.year != end.year -> crossYearDateFormatter
            compact && start != end -> dayTick
            else -> sameYearDateFormatter
        }
        return if (start == end) start.format(format) else "${start.format(format)} — ${end.format(format)}"
    }

    fun lastUnavailableRange(report: UsageReport, firstSaved: Long?, lastSaved: Long?): Window? {
        if (firstSaved == null || lastSaved == null) return null
        fun isUnavailable(index: Int): Boolean = report.buckets[index].let { bucket ->
            !bucket.available && bucket.start >= firstSaved && bucket.end <= lastSaved
        }
        val endIndex = report.buckets.indices.lastOrNull(::isUnavailable) ?: return null
        var firstIndex = endIndex
        while (firstIndex > 0 && isUnavailable(firstIndex - 1) &&
            report.buckets[firstIndex - 1].end == report.buckets[firstIndex].start
        ) {
            firstIndex--
        }
        return Window(report.buckets[firstIndex].start, report.buckets[endIndex].end)
    }

    fun percentOf(value: Long, total: Long): String =
        if (total > 0) "%.1f%%".format(Locale.CHINA, value.toDouble() / total * 100) else "0%"

    fun diagnosticsSummary(
        lastLoadMillis: Double,
        lastCpuDrawMillis: Double?,
        hits: Long,
        misses: Long,
        entries: Int,
        estimatedBytes: Long
    ): String {
        val timing = "查询 ${"%.1f".format(Locale.CHINA, lastLoadMillis)} ms · CPU 首绘 ${
            lastCpuDrawMillis?.let { "%.1f".format(Locale.CHINA, it) } ?: "待测量"
        } ms"
        val totalQueries = hits + misses
        val hitRate = if (totalQueries > 0) "%.1f".format(Locale.CHINA, hits * 100.0 / totalQueries) else "0.0"
        return "$timing\n缓存命中 $hits/$totalQueries（$hitRate%）· 条目 $entries · 约 ${estimatedBytes / 1024} KiB"
    }
}
