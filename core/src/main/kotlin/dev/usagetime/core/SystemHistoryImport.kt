package dev.usagetime.core

import java.time.ZoneId

data class SystemUsageBucket(
    val app: String,
    val firstTimeStamp: Long,
    val lastTimeStamp: Long,
    val foregroundMillis: Long
)

data class ImportedSystemDay(
    val dayStart: Long,
    val dayEnd: Long,
    val primaryCells: List<MetricDayCell>,
    val visibleCells: List<MetricDayCell>
)

/**
 * Converts Android UsageStatsManager INTERVAL_DAILY records into durable dual-metric daily cells
 * strictly older than [cutoffDayStart], without fabricating hourly detail or overwriting local events.
 */
object SystemHistoryImport {
    const val MAX_LOOKBACK_DAYS = 35L
    const val MAX_BUCKET_SPAN_MS = 36L * 3_600_000L
    const val ORIGIN = "SYSTEM_STATS"

    fun buildDays(
        buckets: List<SystemUsageBucket>,
        cutoffDayStart: Long,
        zone: ZoneId,
        excluded: Set<String> = emptySet(),
        maxLookbackDays: Long = MAX_LOOKBACK_DAYS
    ): List<ImportedSystemDay> {
        if (buckets.isEmpty() || cutoffDayStart <= 0L || maxLookbackDays <= 0L) return emptyList()
        val cutoffDate = Dates.date(cutoffDayStart, zone)
        val earliestAllowed = Dates.midnight(cutoffDate.minusDays(maxLookbackDays), zone)
        val byDay = linkedMapOf<Long, Pair<Long, MutableMap<String, Long>>>()

        for (bucket in buckets) {
            val app = bucket.app.trim()
            if (app.isEmpty() || app in excluded || bucket.foregroundMillis <= 0L) continue
            if (bucket.lastTimeStamp <= bucket.firstTimeStamp) continue
            val span = bucket.lastTimeStamp - bucket.firstTimeStamp
            if (span > MAX_BUCKET_SPAN_MS) continue

            val mid = bucket.firstTimeStamp + span / 2L
            val date = Dates.date(mid, zone)
            val dayStart = Dates.midnight(date, zone)
            val dayEnd = Dates.midnight(date.plusDays(1), zone)
            val duration = dayEnd - dayStart
            if (duration <= 0L || dayStart < earliestAllowed || dayEnd > cutoffDayStart) continue

            val (_, apps) = byDay.getOrPut(dayStart) { dayEnd to linkedMapOf() }
            val merged = (apps[app] ?: 0L) + bucket.foregroundMillis
            apps[app] = merged.coerceAtMost(duration)
        }

        return byDay.entries
            .sortedBy { it.key }
            .mapNotNull { (dayStart, pair) ->
                val (dayEnd, apps) = pair
                val duration = dayEnd - dayStart
                val positiveApps = apps.entries.filter { it.value > 0L }.sortedByDescending { it.value }
                if (positiveApps.isEmpty()) return@mapNotNull null

                val rawSum = positiveApps.fold(0L) { acc, entry -> acc + entry.value }
                val primaryValues: List<Pair<String, Long>> = if (rawSum <= duration) {
                    positiveApps.map { it.key to it.value }
                } else {
                    var remaining = duration
                    positiveApps.mapIndexedNotNull { index, entry ->
                        val scaled = if (index == positiveApps.lastIndex) {
                            minOf(remaining, (entry.value.toDouble() * duration / rawSum).toLong())
                        } else {
                            (entry.value.toDouble() * duration / rawSum).toLong().coerceAtMost(remaining)
                        }
                        remaining -= scaled
                        if (scaled > 0L) entry.key to scaled else null
                    }
                }
                val primarySum = primaryValues.fold(0L) { acc, pairValue -> acc + pairValue.second }
                val primaryUnknown = (duration - primarySum).coerceAtLeast(0L)
                val primaryCells = buildList(primaryValues.size + 2) {
                    for ((app, millis) in primaryValues) {
                        add(MetricDayCell(dayStart, dayEnd, app, Evidence.INFERRED, millis, 0L))
                    }
                    add(MetricDayCell(dayStart, dayEnd, DailyMetrics.SUMMARY, Evidence.UNKNOWN, primaryUnknown, 0L))
                    add(MetricDayCell(dayStart, dayEnd, DailyMetrics.OBSERVED, Evidence.CONFIRMED, 0L, 0L))
                }

                val maxVisible = positiveApps.maxOf { it.value }.coerceAtMost(duration)
                val visibleUnknown = (duration - maxVisible).coerceAtLeast(0L)
                val visibleCells = buildList(positiveApps.size + 2) {
                    for ((app, millis) in positiveApps) {
                        add(MetricDayCell(dayStart, dayEnd, app, Evidence.INFERRED, millis.coerceAtMost(duration), 0L))
                    }
                    add(MetricDayCell(dayStart, dayEnd, DailyMetrics.SUMMARY, Evidence.UNKNOWN, visibleUnknown, 0L))
                    add(MetricDayCell(dayStart, dayEnd, DailyMetrics.OBSERVED, Evidence.CONFIRMED, 0L, 0L))
                }

                ImportedSystemDay(dayStart, dayEnd, primaryCells, visibleCells)
            }
    }
}
