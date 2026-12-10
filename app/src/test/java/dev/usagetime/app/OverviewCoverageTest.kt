package dev.usagetime.app

import dev.usagetime.core.*
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class OverviewCoverageTest {
    @Test fun decadeOfDemoHistoryOnlyAllocatesHoursInTheSampleAndPreservesPartialMonths() {
        val zone = ZoneId.of("UTC")
        fun midnight(date: String) = Dates.midnight(java.time.LocalDate.parse(date), zone)
        val hour = 3_600_000L
        val december = midnight("2026-12-01")
        val window = Window(midnight("2016-12-01"), december + 2 * hour)
        val coverage = listOf(Coverage(december - 3 * hour, window.end, true))
        val interval = Interval("sample", december - 2 * hour, december - hour)
        val metric = UsageMetric.PRIMARY
        val slices = listOf(UsageSlice(metric, interval.app, interval.start, interval.end,
            Evidence.INFERRED, "fixture", emptySet(), emptySet()))
        val points = sampleEvidence(window, zone, metric, slices, false, coverage, keepHourlyGrid = false)
        assertEquals(5, points.size)
        fun monthly(range: Window): OverviewInsights {
            val report = Reports.build(listOf(interval), coverage, range, zone, Grain.MONTH)
            return makeCoverage(report, points, Period.CUSTOM, zone, window.end)
        }
        val decade = monthly(window)
        assertEquals("2 / 121 段有记录", decade.counts)
        val trend = requireNotNull(decade.trend)
        assertEquals(121, trend.buckets.size)
        assertTrue(trend.buckets.dropLast(2).none { it.available })
        assertEquals(hour, trend.buckets[119].millis)
        assertEquals(true, trend.buckets.last().available)
        assertEquals(0L, trend.buckets.last().millis)
        val recent = monthly(Window(midnight("2026-11-01"), window.end))
        assertTrue(recent.cells.first().recorded && recent.cells.first().missing)
        assertTrue(recent.cells.last().recorded && !recent.cells.last().missing)
        val emptyDay = Window(december - 48 * hour, december - 24 * hour)
        val grid = sampleEvidence(emptyDay, zone, metric, slices, false, coverage, keepHourlyGrid = true)
        assertEquals(24, grid.size)
        assertTrue(grid.all { it.hasGap && !it.hasRecord })
    }

    @Test fun overviewTotalRequiresEvidenceForTheWholePeriodBeforeShowingZero() {
        val hour = 3_600_000L
        val scope = Window(0, hour)
        val zone = ZoneId.of("UTC")
        fun label(coveredUntil: Long): String? {
            val coverage = if (coveredUntil > 0) listOf(Coverage(0, coveredUntil, true)) else emptyList()
            val report = Reports.build(emptyList(), coverage, scope, zone, Grain.HOUR)
            val points = OverviewEvidence.hours(scope, zone, UsageMetric.PRIMARY, emptyList(), false, coverage)
            return overviewZeroLabel(report, makeCoverage(report, points, Period.TODAY, zone, hour))
        }
        assertEquals("未记录", label(0))
        assertEquals("用时待确认", label(1_000))
        assertNull(label(hour))
    }

    @Test fun reliableIdlePartialObservationGapAndUnavailableComparisonAreDistinct() {
        val hour=3_600_000L
        val window=Window(0,3*hour)
        val zone=ZoneId.of("UTC")
        val coverage=listOf(Coverage(0,hour,true))
        val report=Reports.build(emptyList(),coverage,window,zone,Grain.HOUR)
        val idle=UsageSlice(UsageMetric.PRIMARY,null,hour,hour+1000,Evidence.CONFIRMED,"fixture",emptySet(),emptySet())
        val points=OverviewEvidence.hours(window,zone,UsageMetric.PRIMARY,listOf(idle),false,coverage)
        val view=makeCoverage(report,points,Period.TODAY,zone,window.end+hour)
        val trend=requireNotNull(view.trend)
        assertEquals(listOf("0分钟","记录不完整","未记录"),trend.buckets.map{
            pointText(it,null,false,window.end+hour,trend.captions).second
        })
        assertEquals(listOf(
            CoverageCell(0,true,false,false),
            CoverageCell(OverviewEvidence.CONFIRMED,true,true,false),
            CoverageCell(0,false,true,false)
        ),view.cells)
        val absent=OverviewEvidence.Comparison(0,0,0,3,window,0)
        val explanation=comparisonExplanation(view.copy(comparison=absent,compareNote="两期暂无重叠观测时段"))
        assertTrue(explanation.contains("无法计算"))
        assertFalse(explanation.contains("0分钟"))
    }

    @Test fun storedHourlyBucketsAndUnsettledSamplesDoNotProduceSpuriousZeroReadings() {
        val hour=3_600_000L
        val window=Window(0,6*hour)
        val zone=ZoneId.of("UTC")
        val metric=UsageMetric.PRIMARY
        fun slice(start:Long,end:Long,grade:Evidence,app:String?,pending:Boolean=false)=
            UsageSlice(metric,app,start,end,grade,"fixture",emptySet(),emptySet(),pending)
        val slices=listOf(
            slice(0,1000,Evidence.CONFIRMED,null),
            slice(hour,2*hour,Evidence.UNKNOWN,null),
            slice(2*hour,3*hour,Evidence.UNKNOWN,"app",true),
            slice(3*hour,4*hour,Evidence.CONFIRMED,null),
            slice(5*hour,5*hour+60_000,Evidence.INFERRED,"app")
        )
        val slots=Reports.slots(window,zone,Grain.HOUR)
        val stored=DailyMetrics.hourReport(slots.map{it to DailyMetrics.cells(slices,metric,it)},window,zone,null,false)
        assertTrue(stored.buckets.first().available)
        val points=OverviewEvidence.hours(window,zone,metric,slices,false)
        val updated=requireNotNull(makeCoverage(stored,points,Period.TODAY,zone,window.end).trend)
        val labels=updated.buckets.take(7).map{pointText(it,null,false,window.end,updated.captions).second}
        assertEquals(listOf("记录不完整","用时待确认","进行中","0分钟","未记录","1分钟","尚未发生"),labels)
        assertEquals(listOf(false,false,false,true,false,true,false),updated.buckets.take(7).map{it.available})
        val loading=uncheckedOverviewTrend(stored.buckets,window.end)
        assertFalse(loading.buckets.first().available)
        assertEquals("记录不完整",pointText(loading.buckets.first(),null,false,window.end,loading.captions).second)
        assertEquals("0分钟",pointText(stored.buckets.first(),null,false,window.end).second)
    }
}
