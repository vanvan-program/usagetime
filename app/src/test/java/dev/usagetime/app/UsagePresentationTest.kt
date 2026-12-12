package dev.usagetime.app

import dev.usagetime.core.AppTotal
import dev.usagetime.core.Bucket
import dev.usagetime.core.Dates
import dev.usagetime.core.Period
import dev.usagetime.core.UsageReport
import dev.usagetime.core.Window
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class UsagePresentationTest {
    @Test fun detailSortKeepsMissingLastAndBreaksTiesWithTheLatestTime() {
        val buckets = listOf(
            Bucket(0, 100, "早", 50, true, true),
            Bucket(100, 200, "无记录", 0, false, false),
            Bucket(200, 300, "晚", 50, false, true),
            Bucket(300, 400, "零", 0, true, true),
            Bucket(400, 500, "最高", 60, true, true)
        )
        assertEquals(listOf("最高", "晚", "早", "零", "无记录"),
            UsagePresentation.detailBuckets(buckets, true).map { it.label })
        assertEquals(buckets.reversed(), UsagePresentation.detailBuckets(buckets, false))
        assertTrue(UsagePresentation.detailBuckets(emptyList(), true).isEmpty())
    }

    @Test fun detailRankMatchesTheUnfilteredTimeRankingEvenForTies() {
        val apps = listOf(AppTotal("second.name", 50L), AppTotal("first.name", 50L))
        assertEquals(2, UsagePresentation.detailRank(apps, "first.name"))
        assertNull(UsagePresentation.detailRank(apps, "missing"))
        assertNull(UsagePresentation.detailRank(emptyList(), null))
    }

    @Test fun chartSummarySkipsGapsAndFuturePointsAndPreservesTies() {
        val samples = listOf(
            Bucket(0, 100, "第一天", 40, true, true),
            Bucket(100, 200, "缺失", 80, false, false),
            Bucket(200, 230, "今天", 40, false, true),
            Bucket(300, 400, "明天", 90, false, true)
        )
        val stats = chartSeriesStats(samples, now = 250L, currentStart = 200L)
        assertEquals(0, stats.peakIndex)
        assertEquals(2, stats.activeIndex)
        assertEquals(90L, stats.maximum)
        assertEquals(-1, chartSeriesStats(samples, null, null).activeIndex)
        assertEquals(-1, chartSeriesStats(samples, 0L, 0L).peakIndex)
        assertEquals(-1, chartSeriesStats(listOf(samples.first().copy(millis = 0L)), null, null).peakIndex)
    }

    @Test fun chartTicksFitNarrowScreensAndPreserveTheActiveBucket() {
        for (count in listOf(1, 5, 7, 24, 30, 3650)) {
            for (width in listOf(220f, 272f, 364f, 624f)) {
                for (active in listOf(-1, 0, count / 3 + 1, count - 1).filter { it < count }) {
                    val ticks = chartTicks(count, active, -1, width, 5f,
                        { index -> 38f + (index + .5f) * (width - 50f) / count },
                        { index -> "12/${index + 5}" },
                        { label -> if (label == "进行中") 46f else label.length * 9f })
                    assertTrue(ticks.isNotEmpty())
                    assertEquals(active >= 0, ticks.any { it.label == "进行中" })
                    assertTrue(ticks.all { it.center >= it.halfWidth && it.center + it.halfWidth <= width })
                    assertTrue(ticks.zipWithNext().all { (first, second) ->
                        first.center + first.halfWidth + 5f <= second.center - second.halfWidth + .001f
                    })
                }
            }
        }
    }

    @Test fun chartTicksKeepAllWeekdaysWhenTheyFitAndLimitLongRanges() {
        var measured = 0
        fun ticks(count: Int) = chartTicks(count, -1, count - 1, 480f, 6f,
            { index -> 40f + (index + .5f) * 430f / count }, { it.toString() }, { measured++; 42f })
        assertEquals(7, ticks(7).size)
        measured = 0
        assertEquals("进行中", ticks(100_000).last().label)
        assertTrue(measured <= 6)
    }

    @Test fun chartTicksUseWholeStepsAndOneUnit() {
        for (peak in listOf(0L, 59_000L, 1_750_000L, 24_000_000L, 1_000_000_000_000L)) {
            val scale = chartScale(peak)
            assertTrue(scale.topMillis >= peak)
            assertTrue(scale.intervals in 2..4)
            val unit = scale.label(1).last()
            for (tick in 1..scale.intervals) {
                assertEquals(unit, scale.label(tick).last())
                assertEquals(tick * scale.stepMinutes, scale.label(tick).dropLast(1).toLong() * if (unit == '时') 60 else 1)
            }
        }
        assertEquals("8时", chartScale(24_000_000L).label(4))
    }

    private val zone = ZoneId.of("Asia/Shanghai")

    @Test fun compactDateRangeKeepsTheYearWhenNeeded() {
        val start = LocalDate.of(2026, 12, 6)
        fun range(days: Long) = Window(Dates.midnight(start, zone), Dates.midnight(start.plusDays(days), zone))
        assertEquals("12月6日", UsagePresentation.windowLabel(range(1), zone, 2026, compact = true))
        assertEquals("12/6 — 12/12", UsagePresentation.windowLabel(range(7), zone, 2026, compact = true))
        assertEquals("2026.12.6 — 2027.1.4", UsagePresentation.windowLabel(range(30), zone, 2026, compact = true))
    }

    @Test fun zeroTotalsInCategoriesAndComparisonRequireCoverageOfEveryBucket() {
        val idle = Bucket(0, 100, "1", 0, true, true)
        val gap = Bucket(100, 200, "2", 0, false, false)
        val partial = UsageReport(Window(0, 200), listOf(idle, gap), emptyList(), 100, false)
        assertEquals("用时待确认", partial.unavailableTotalLabel())
        assertEquals("暂无可用记录", UsageReport(Window(100, 200), listOf(gap), emptyList(), 0, false).unavailableTotalLabel())
        assertNull(UsageReport(Window(0, 100), listOf(idle), emptyList(), 100, true).unavailableTotalLabel())
        assertNull(partial.copy(apps = listOf(AppTotal("sample", 10))).unavailableTotalLabel())
    }

    @Test fun trendLeavesFutureHoursBlankAndKeepsRecordedZero() {
        val start = Dates.midnight(LocalDate.of(2026, 12, 1), zone)
        val now = start + 19 * 3_600_000 + 600_000
        val zero = Bucket(start, start + 3_600_000, "00:00", 0L, true, true)
        val report = UsageReport(Window(start, now), listOf(zero), emptyList(), 3_600_000, false)
        val shown = UsagePresentation.trendBuckets(report, Period.TODAY, now, zone)
        assertEquals(listOf("00:00", "20:00", "21:00", "22:00", "23:00"), shown.map { it.label })
        assertTrue(shown.first().available)
        assertTrue(shown.drop(1).all { !it.available && it.start >= now })
        assertEquals(report.buckets, UsagePresentation.trendBuckets(report, Period.DAYS7, now, zone))
        assertEquals(report.buckets, UsagePresentation.trendBuckets(report, Period.TODAY, now + 86_400_000, zone))
    }

    @Test fun latestUnavailableRangeExcludesUnrecordedEdgesAndObservedZero() {
        val buckets = (0L..6L).map { index ->
            val available = index == 4L
            Bucket(index * 100, (index + 1) * 100, "", 0, available, available)
        }
        val report = UsageReport(Window(0, 700), buckets, emptyList(), 100, false)
        assertEquals(Window(200, 400), UsagePresentation.lastUnavailableRange(report, 150, 475))
        assertEquals(Window(500, 600), UsagePresentation.lastUnavailableRange(report, 150, 625))
        assertNull(UsagePresentation.lastUnavailableRange(report, 400, 550))
        assertNull(UsagePresentation.lastUnavailableRange(report, null, 625))
    }

    @Test fun filterAndSortAppsMatchesLabelOrPackageAndRespectsSortOrder() {
        val labels = mapOf(
            "com.tencent.mm" to "微信",
            "tv.danmaku.bili" to "哔哩哔哩",
            "com.example.Alpha" to "阿尔法"
        )
        val apps = listOf(
            AppTotal("com.tencent.mm", 300_000L),
            AppTotal("tv.danmaku.bili", 200_000L),
            AppTotal("com.example.Alpha", 100_000L)
        )
        var reads = 0
        val byDuration = UsagePresentation.SearchableApps(apps, false) { reads++; labels.getValue(it) }
        val byName = UsagePresentation.SearchableApps(apps, true) { reads++; labels.getValue(it) }
        assertEquals(apps.map { it.app }, byDuration.matching("").map { it.app })
        assertEquals(
            listOf("tv.danmaku.bili", "com.tencent.mm", "com.example.Alpha"),
            byName.matching("").map { it.app }
        )
        assertEquals(
            listOf("com.example.Alpha"),
            byDuration.matching("alpha").map { it.app }
        )
        assertEquals(
            listOf("com.tencent.mm"),
            byDuration.matching("微信").map { it.app }
        )
        assertTrue(byName.matching("不存在").isEmpty())
        assertEquals(apps.size * 2, reads)
    }

    @Test fun compareAppDeltasIncludesAddedRemovedAndSortsByMagnitude() {
        val current = listOf(
            AppTotal("same", 100_000L),
            AppTotal("gained", 300_000L),
            AppTotal("smallIncrease", 150_000L)
        )
        val previous = listOf(
            AppTotal("same", 100_000L),
            AppTotal("dropped", 500_000L),
            AppTotal("smallIncrease", 100_000L)
        )
        assertEquals(
            listOf(
                "dropped" to -500_000L,
                "gained" to 300_000L,
                "smallIncrease" to 50_000L,
                "same" to 0L
            ),
            UsagePresentation.compareAppDeltas(current, previous)
        )
    }

    @Test fun comparisonHeadlineAndPercentHandleMissingZeroAndPartialCoverage() {
        assertEquals("记录不足，暂时无法比较", UsagePresentation.comparisonHeadline(0L, canCompare = false, partial = false))
        assertEquals("缺失不是零", UsagePresentation.comparisonDeltaPercent(0L, 100L, canCompare = false))

        assertEquals("使用时长相同", UsagePresentation.comparisonHeadline(0L, canCompare = true, partial = false))
        assertEquals("已统计用时相同", UsagePresentation.comparisonHeadline(0L, canCompare = true, partial = true))
        assertEquals("已统计用时多用了 2分钟", UsagePresentation.comparisonHeadline(120_000L, canCompare = true, partial = true))
        assertEquals("少用了 1分钟", UsagePresentation.comparisonHeadline(-60_000L, canCompare = true, partial = false))

        assertEquals("+100.0%", UsagePresentation.comparisonDeltaPercent(200L, 100L, canCompare = true))
        assertEquals("-50.0%", UsagePresentation.comparisonDeltaPercent(50L, 100L, canCompare = true))
        assertEquals("新增使用", UsagePresentation.comparisonDeltaPercent(50L, 0L, canCompare = true))
        assertEquals("均为零", UsagePresentation.comparisonDeltaPercent(0L, 0L, canCompare = true))
    }

    @Test fun periodLabelsWindowLabelsAndPercentagesFormatConsistently() {
        assertEquals("今天", UsagePresentation.periodTitle(Period.TODAY))
        assertEquals("全部记录", UsagePresentation.periodTitle(Period.ALL))
        assertEquals("自选日期", UsagePresentation.periodTitle(Period.CUSTOM))
        assertEquals("7天", UsagePresentation.periodShortLabel(Period.DAYS7))
        assertEquals("30天", UsagePresentation.periodShortLabel(Period.DAYS30))
        assertEquals("全部", UsagePresentation.periodShortLabel(Period.ALL))
        assertEquals("今天", UsagePresentation.periodShortLabel(Period.TODAY))

        val dayStart = Dates.midnight(LocalDate.of(2026, 11, 8), zone)
        assertEquals(
            "11月8日",
            UsagePresentation.windowLabel(Window(dayStart, dayStart + 3_600_000L), zone, referenceYear = 2026)
        )
        assertEquals(
            "11月8日 — 11月10日",
            UsagePresentation.windowLabel(Window(dayStart, dayStart + 3 * 86_400_000L), zone, referenceYear = 2026)
        )
        assertEquals(
            "2025.12.30 — 2026.1.2",
            UsagePresentation.windowLabel(
                Window(
                    Dates.midnight(LocalDate.of(2025, 12, 30), zone),
                    Dates.midnight(LocalDate.of(2026, 1, 3), zone)
                ),
                zone,
                referenceYear = 2026
            )
        )
        assertEquals("0%", UsagePresentation.percentOf(10L, 0L))
        assertEquals("25.0%", UsagePresentation.percentOf(25L, 100L))
    }

    @Test fun diagnosticsSummaryFormatsHitRateAndUnmeasuredDraw() {
        assertEquals(
            "查询 12.3 ms · CPU 首绘 待测量 ms\n缓存命中 0/0（0.0%）· 条目 0 · 约 0 KiB",
            UsagePresentation.diagnosticsSummary(12.34, null, 0, 0, 0, 0)
        )
        assertEquals(
            "查询 5.5 ms · CPU 首绘 8.2 ms\n缓存命中 3/4（75.0%）· 条目 4 · 约 3 KiB",
            UsagePresentation.diagnosticsSummary(5.5, 8.2, 3, 1, 4, 3584)
        )
    }
}
