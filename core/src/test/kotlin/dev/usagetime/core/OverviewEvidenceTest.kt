package dev.usagetime.core

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class OverviewEvidenceTest {
    private val zone=ZoneId.of("UTC")
    private val hour=3_600_000L
    private fun time(local:String, timezone:ZoneId=zone)=LocalDateTime.parse(local).atZone(timezone).toInstant().toEpochMilli()
    private fun slice(start:Long,end:Long,evidence:Evidence,app:String?,pending:Boolean=false)=
        UsageSlice(UsageMetric.PRIMARY,app,start,end,evidence,"test",emptySet(),emptySet(),pending)

    @Test fun distinguishesMissingKnownZeroAndUnknownOnly(){
        val rows=OverviewEvidence.hours(Window(0,4*hour),zone,UsageMetric.PRIMARY,listOf(
            slice(hour,2*hour,Evidence.CONFIRMED,null),
            slice(2*hour,2*hour+10_000,Evidence.INFERRED,"reader"),
            slice(2*hour+10_000,3*hour,Evidence.UNKNOWN,"reader",true),
            slice(3*hour,4*hour,Evidence.UNKNOWN,null)
        ),false)
        assertEquals(listOf(null,0L,10_000L,null),rows.map{it.value})
        assertEquals(listOf(0,OverviewEvidence.CONFIRMED,OverviewEvidence.INFERRED or OverviewEvidence.UNKNOWN or OverviewEvidence.OPEN,OverviewEvidence.UNKNOWN),rows.map{it.flags})
        assertEquals(0,OverviewEvidence.flags(MetricDayCell(0,hour,DailyMetrics.SUMMARY,Evidence.UNKNOWN,hour,0)))
    }

    @Test fun sameClockComparesOnlyJointlyKnownSlots(){
        val current=Window(time("2026-12-01T00:00"),time("2026-12-01T02:12"))
        val previous=OverviewEvidence.previous(current,Period.TODAY,zone)!!
        fun readings(window:Window,extra:Long,tail:Long):List<EvidencePoint>{
            val start=window.start
            val slices=buildList {
                add(slice(start,start+hour,Evidence.CONFIRMED,null))
                if(extra>0)add(slice(start+hour,start+hour+extra,Evidence.INFERRED,"reader"))
                add(slice(start+2*hour,start+2*hour+tail,Evidence.INFERRED,"reader"))
            }
            return OverviewEvidence.hours(window,zone,UsageMetric.PRIMARY,slices,false,
                listOf(Coverage(start+2*hour,window.end,true)))
        }
        val present=readings(current,0,300)
        val earlier=readings(previous,200,240)
        val result=OverviewEvidence.compare(current,previous,zone,present,earlier)
        assertEquals(2,result.matched)
        assertEquals(3,result.possible)
        assertEquals(300L,result.current)
        assertEquals(240L,result.previous)
        assertEquals(0,OverviewEvidence.compare(current,previous,zone,present,earlier.map{it.copy(hourly=false)}).matched)
    }

    private fun continuousUsage(window: Window, timezone: ZoneId): List<EvidencePoint> {
        val usage = slice(window.start, window.end, Evidence.CONFIRMED, "reader")
        return OverviewEvidence.hours(window, timezone, UsageMetric.PRIMARY, listOf(usage), true)
    }

    @Test fun reportChartAndEvidenceUseTheSamePartialAndDstSlotBoundaries() {
        val island = ZoneId.of("Australia/Lord_Howe")
        for (date in listOf("2026-04-05", "2026-10-04")) {
            val range = Window(time(date + "T01:12", island), time(date + "T04:23", island))
            val reportSlots = Reports.slots(range, island, Grain.HOUR)
            val report = Reports.build(emptyList(), emptyList(), range, island, Grain.HOUR)
            assertEquals(reportSlots, report.buckets.map { Window(it.start, it.end) })
            assertEquals(reportSlots, continuousUsage(range, island).map { it.window })
            assertEquals(range.start, reportSlots.first().start)
            assertEquals(range.end, reportSlots.last().end)
            assertEquals(range.duration, reportSlots.sumOf { it.duration })
        }
    }

    @Test fun halfHourSpringChangeRealignsTheFollowingDays() {
        val island = ZoneId.of("Australia/Lord_Howe")
        val current = Window(time("2026-10-04T00:00", island), time("2026-10-08T00:00", island))
        val previous = requireNotNull(OverviewEvidence.previous(current, Period.CUSTOM, island))
        val points = continuousUsage(current, island)
        assertTrue(points.any { it.window == Window(time("2026-10-04T02:30", island), time("2026-10-04T03:00", island)) })
        val midnight = time("2026-10-05T00:00", island)
        assertTrue(points.any { it.window == Window(midnight, midnight + hour) })
        assertEquals(current.duration, points.sumOf { it.window.duration })
        val result = OverviewEvidence.compare(current, previous, island, points, continuousUsage(previous, island))
        assertEquals(96, result.possible)
        assertEquals(95, result.matched)
        assertEquals(95 * hour, result.current)
        assertEquals(result.current, result.previous)
    }

    @Test fun halfHourRollbackKeepsTheRepeatedHalfAndPartialFinalHourSeparate() {
        val island = ZoneId.of("Australia/Lord_Howe")
        val current = Window(time("2026-04-05T00:00", island), time("2026-04-05T02:15", island))
        val previous = requireNotNull(OverviewEvidence.previous(current, Period.TODAY, island))
        val points = continuousUsage(current, island)
        assertEquals(listOf(hour, hour, hour / 2, hour / 4), points.map { it.window.duration })
        assertTrue(points.zipWithNext().all { (first, second) -> first.window.end == second.window.start })
        val result = OverviewEvidence.compare(current, previous, island, points, continuousUsage(previous, island))
        assertEquals(4, result.possible)
        assertEquals(3, result.matched)
        assertEquals(2 * hour + hour / 4, result.previous)
        assertEquals(result.previous, result.current)
    }

    @Test fun calendarMonthsAndDstDoNotPairDifferentHours(){
        val march=Window(time("2026-03-01T00:00"),time("2026-04-01T00:00"))
        assertEquals(Window(time("2026-02-01T00:00"),march.start),OverviewEvidence.previous(march,Period.MONTH,zone))
        assertNull(OverviewEvidence.previous(march,Period.ALL,zone))
        val ny=ZoneId.of("America/New_York")
        val autumn=Window(time("2026-11-01T00:00",ny),time("2026-11-02T00:00",ny))
        val prior=OverviewEvidence.previous(autumn,Period.TODAY,ny)!!
        val result=OverviewEvidence.compare(autumn,prior,ny,continuousUsage(autumn,ny),continuousUsage(prior,ny))
        assertEquals(25,result.possible)
        assertEquals(23,result.matched)
    }

    @Test fun oneSecondOfIdleDoesNotEstablishAWholeHourOrAZeroAgainstDisjointUsage(){
        val current=Window(24*hour,25*hour)
        val previous=Window(0,hour)
        val idle=OverviewEvidence.hours(current,zone,UsageMetric.PRIMARY,listOf(slice(current.start,current.start+1000,Evidence.CONFIRMED,null)),false)
        val active=OverviewEvidence.hours(previous,zone,UsageMetric.PRIMARY,listOf(slice(1000,2000,Evidence.INFERRED,"a")),false)
        assertNull(idle.single().value)
        assertTrue(idle.single().hasGap)
        val comparison=OverviewEvidence.compare(current,previous,zone,idle,active)
        assertEquals(0,comparison.matched)
        assertEquals(0L,comparison.sharedMillis)
    }

    @Test fun countsOnlyTheOverlapAndUnionsDuplicateSessionsInVisibleMode(){
        val current=Window(24*hour,25*hour)
        val previous=Window(0,hour)
        fun visible(window:Window,start:Long,end:Long,app:String)=slice(window.start+start,window.start+end,Evidence.INFERRED,app).copy(metric=UsageMetric.VISIBLE)
        val now=OverviewEvidence.hours(current,zone,UsageMetric.VISIBLE,listOf(visible(current,20,60,"a"),visible(current,35,50,"a"),visible(current,38,58,"b")),false)
        val prior=OverviewEvidence.hours(previous,zone,UsageMetric.VISIBLE,listOf(visible(previous,50,75,"c")),false)
        val result=OverviewEvidence.compare(current,previous,zone,now,prior)
        assertEquals(1,result.matched)
        assertEquals(10L,result.sharedMillis)
        assertEquals(18L,result.current)
        assertEquals(10L,result.previous)
    }

    @Test fun reliableDemoCoverageMakesARealZeroWithoutClaimingConfirmedUse(){
        val window=Window(0,2*hour)
        val rows=OverviewEvidence.hours(window,zone,UsageMetric.PRIMARY,emptyList(),false,listOf(Coverage(0,hour,true)))
        assertEquals(0L,rows[0].value)
        assertEquals(0,rows[0].flags)
        assertTrue(rows[0].hasRecord)
        assertFalse(rows[0].hasGap)
        assertNull(rows[1].value)
        assertFalse(rows[1].hasRecord)
        assertTrue(rows[1].hasGap)
    }

    @Test fun orderedDetailMatchesShuffledImportsForClippedAndAdjacentEvidence() {
        val window = Window(100, 2 * hour + 100)
        val rows = listOf(
            slice(0, hour - 50, Evidence.CONFIRMED, "a"),
            slice(hour - 50, hour + 100, Evidence.INFERRED, "b"),
            slice(hour + 100, hour + 150, Evidence.INFERRED, "c"),
            slice(hour + 150, hour + 160, Evidence.UNKNOWN, null, true),
            slice(2 * hour, 2 * hour + 200, Evidence.CONFIRMED, null)
        )
        for (mode in UsageMetric.entries) {
            val input = rows.map { it.copy(metric = mode) }
            for (includeConfirmed in listOf(false, true)) {
                val sorted = OverviewEvidence.hours(window, zone, mode, input, includeConfirmed)
                val shuffled = OverviewEvidence.hours(window, zone, mode, input.reversed(), includeConfirmed)
                assertEquals(shuffled, sorted)
                assertEquals(listOf(if (includeConfirmed) hour - 100 else 50L, 150L, 0L), sorted.map { it.value })
                assertEquals(listOf(ObservedSpan(0, 150, 1)), sorted[1].spans)
                assertTrue(sorted[1].hasGap)
                assertFalse(sorted[2].hasGap)
            }
        }
    }
}
