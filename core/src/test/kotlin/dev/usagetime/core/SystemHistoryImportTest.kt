package dev.usagetime.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class SystemHistoryImportTest {
    private val zone = ZoneId.of("Asia/Shanghai")

    @Test
    fun importsOnlyCompleteDaysBeforeCutoffAndFiltersNoise() {
        val cutoffDate = LocalDate.of(2026, 12, 5)
        val cutoff = Dates.midnight(cutoffDate, zone)
        val day1Start = Dates.midnight(cutoffDate.minusDays(2), zone)
        val day1End = Dates.midnight(cutoffDate.minusDays(1), zone)
        val day2Start = Dates.midnight(cutoffDate.minusDays(1), zone)
        val day2End = cutoff

        val buckets = listOf(
            // Valid day 1 (two shards for same app)
            SystemUsageBucket("com.example.reader", day1Start + 3_600_000L, day1Start + 10 * 3_600_000L, 1_200_000L),
            SystemUsageBucket("com.example.reader", day1Start + 12 * 3_600_000L, day1End - 1_000L, 600_000L),
            // Excluded launcher
            SystemUsageBucket("com.android.launcher", day1Start + 1_000L, day1End - 1_000L, 500_000L),
            // Multi-day malformed span (> 36h) must be dropped
            SystemUsageBucket("com.example.badspan", day1Start, day2End + 20 * 3_600_000L, 3_600_000L),
            // On or after cutoff must be dropped
            SystemUsageBucket("com.example.today", cutoff + 1_000L, cutoff + 7_200_000L, 1_800_000L),
            // Too old (> 35 days) must be dropped
            SystemUsageBucket(
                "com.example.ancient",
                Dates.midnight(cutoffDate.minusDays(40), zone),
                Dates.midnight(cutoffDate.minusDays(39), zone),
                900_000L
            ),
            // Valid day 2
            SystemUsageBucket("com.example.video", day2Start + 60_000L, day2End - 60_000L, 2_400_000L)
        )

        val days = SystemHistoryImport.buildDays(
            buckets = buckets,
            cutoffDayStart = cutoff,
            zone = zone,
            excluded = setOf("com.android.launcher")
        )

        assertEquals(2, days.size)
        assertEquals(day1Start, days[0].dayStart)
        assertEquals(day1End, days[0].dayEnd)
        val readerPrimary = days[0].primaryCells.first { it.app == "com.example.reader" }
        assertEquals(1_800_000L, readerPrimary.millis)
        assertEquals(Evidence.INFERRED, readerPrimary.evidence)
        assertEquals(1, days[0].primaryCells.count { it.app == DailyMetrics.SUMMARY && it.evidence == Evidence.UNKNOWN })
        assertEquals(1, days[0].primaryCells.count { it.app == DailyMetrics.OBSERVED && it.evidence == Evidence.CONFIRMED })
        assertEquals(day2Start, days[1].dayStart)
        assertEquals(2_400_000L, days[1].visibleCells.first { it.app == "com.example.video" }.millis)
    }

    @Test
    fun clampsPrimarySumWhenOverlappingAppsExceedDayDuration() {
        val cutoffDate = LocalDate.of(2026, 12, 10)
        val cutoff = Dates.midnight(cutoffDate, zone)
        val dayStart = Dates.midnight(cutoffDate.minusDays(1), zone)
        val dayEnd = cutoff
        val dayDuration = dayEnd - dayStart

        val buckets = listOf(
            SystemUsageBucket("com.example.a", dayStart, dayEnd, 18 * 3_600_000L),
            SystemUsageBucket("com.example.b", dayStart, dayEnd, 18 * 3_600_000L)
        )

        val days = SystemHistoryImport.buildDays(buckets, cutoff, zone)
        assertEquals(1, days.size)
        val primaryApps = days[0].primaryCells.filter { it.app != DailyMetrics.SUMMARY && it.app != DailyMetrics.OBSERVED }
        val primaryTotal = primaryApps.sumOf { it.millis }
        assertTrue(primaryTotal <= dayDuration)
        assertEquals(dayDuration, primaryTotal)
        val visibleApps = days[0].visibleCells.filter { it.app != DailyMetrics.SUMMARY && it.app != DailyMetrics.OBSERVED }
        assertEquals(36 * 3_600_000L, visibleApps.sumOf { it.millis })
    }
}
