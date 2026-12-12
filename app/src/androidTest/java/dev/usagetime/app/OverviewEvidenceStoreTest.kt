package dev.usagetime.app

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.usagetime.app.data.DualCodec
import dev.usagetime.app.data.HistoryRetention
import dev.usagetime.app.data.RetentionState
import dev.usagetime.app.data.SyncUnavailable
import dev.usagetime.app.data.UsageDatabase
import dev.usagetime.app.data.UsageStore
import dev.usagetime.core.*
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OverviewEvidenceStoreTest {
    @Test fun failedHistoryQueryRemainsRetryableUntilASuccessfulRead(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "qa-history-${UUID.randomUUID()}.db"
        val store = UsageStore(context, name)
        try {
            org.junit.Assume.assumeTrue(store.permitted())
            val denied = runCatching { store.importSystemHistory { _, _ -> throw SecurityException() } }
            assertTrue(denied.exceptionOrNull() is SecurityException)
            val unavailable = runCatching { store.importSystemHistory { _, _ -> null } }
            assertTrue(unavailable.exceptionOrNull() is SyncUnavailable)
            var attempts = 0
            repeat(2) {
                val result = store.importSystemHistory { _, _ -> attempts++; emptyList() }
                assertEquals(0, result.importedDays)
            }
            assertEquals(1, attempts)
            store.importSystemHistory(manual = true) { _, _ -> attempts++; emptyList() }
            assertEquals(2, attempts)
        } finally {
            store.close()
            context.deleteDatabase(name)
            context.deleteSharedPreferences("usage-settings-$name")
        }
    }

    private val zone = ZoneId.of("UTC")
    private val start = Dates.midnight(LocalDate.of(2026, 11, 15), zone)
    private val hour = 3_600_000L
    private val day = 24 * hour
    private val metric = UsageMetric.PRIMARY

    private fun slice(hourOffset: Int, length: Long, app: String?, grade: Evidence, pending: Boolean = false) =
        UsageSlice(metric, app, start + hourOffset * hour, start + hourOffset * hour + length, grade,
            "FIXTURE", setOf(EvidenceSource.TEST), emptySet(), pending)

    @Test fun rawHoursDistinguishMissingZeroOpenAndUnknown(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "safety-test-overview-raw-${UUID.randomUUID()}.db"
        val db = Room.databaseBuilder(context, UsageDatabase::class.java, name).build()
        val records = listOf(
            slice(1, hour, null, Evidence.CONFIRMED),
            slice(2, hour / 3, "fixture.reader", Evidence.INFERRED),
            slice(3, hour, null, Evidence.UNKNOWN),
            slice(4, hour, "fixture.open", Evidence.UNKNOWN, pending = true),
            slice(5, hour, "fixture.open-import", Evidence.INFERRED, pending = true),
            slice(6, hour / 2, null, Evidence.CONFIRMED),
            slice(7, hour, "fixture.confirmed", Evidence.CONFIRMED)
        )
        try {
            db.dual().slices(records.map { DualCodec.stored(it) })
        } finally { db.close() }
        val store = UsageStore(context, name)
        try {
            val window = Window(start, start + 8 * hour)
            val hours = store.overviewEvidence(window, zone, metric, includeConfirmed = false, hourly = true)
            assertTrue(hours.all { it.hourly })
            assertEquals(listOf(null, 0L, hour / 3, null, null, null, null, 0L), hours.map { it.value })
            assertEquals(0, hours[0].flags)
            assertEquals(OverviewEvidence.CONFIRMED, hours[1].flags)
            assertEquals(OverviewEvidence.INFERRED or OverviewEvidence.UNKNOWN, hours[2].flags)
            assertEquals(OverviewEvidence.UNKNOWN, hours[3].flags)
            assertEquals(OverviewEvidence.UNKNOWN or OverviewEvidence.OPEN, hours[4].flags)
            assertTrue(hours[5].flags and OverviewEvidence.OPEN != 0)
            assertTrue(hours[6].hasGap)
            assertFalse(hours[1].hasGap)
            assertEquals(hour / 2,hours[6].spans.sumOf { it.endOffset-it.startOffset })
            val trendReport=store.aggregate(window,zone,Grain.HOUR,metric,null,false)
            val trend=requireNotNull(makeCoverage(trendReport,hours,Period.TODAY,zone,window.end).trend)
            fun textAt(index:Int)=pointText(trend.buckets[index],null,false,window.end,trend.captions).second
            assertEquals("未记录",textAt(0))
            assertEquals("0分钟",textAt(1))
            assertEquals("用时待确认",textAt(3))
            assertEquals("进行中",textAt(5))
            assertEquals("记录不完整",textAt(6))
            assertFalse(trend.buckets[6].available)
            assertEquals(hour, store.overviewEvidence(window, zone, metric, includeConfirmed = true, hourly = true).last().value)
            val daily = store.overviewEvidence(Window(start, start + day), zone, metric, false, false).single()
            val cached = store.overviewEvidence(Window(start, start + day), zone, metric, false, false).single()
            assertEquals(daily, cached)
            assertEquals(15, cached.flags)
            val emptyDay = Window(start + day, start + 2 * day)
            repeat(2) {
                val gap = store.overviewEvidence(emptyDay, zone, metric, false, false).single()
                assertEquals(0, gap.flags)
                assertNull(gap.value)
            }
        } finally {
            store.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun retainedDaysPreserveEvidenceWithoutInventingMatchingHours(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "safety-test-overview-history-${UUID.randomUUID()}.db"
        val db = Room.databaseBuilder(context, UsageDatabase::class.java, name).build()
        val window = Window(start, start + 2 * day)
        val days = Reports.slots(window, zone, Grain.DAY)
        try {
            db.withTransaction {
                val first = DailyMetrics.cells(listOf(slice(1, hour, "fixture.reader", Evidence.INFERRED)), metric, days.first())
                val second = DailyMetrics.cells(emptyList(), metric, days.last())
                for (cells in listOf(first, second)) HistoryRetention.save(db, HistoryRetention.rows(cells, metric, zone))
                db.history().state(RetentionState(floor = window.end, zone = zone.id))
            }
        } finally { db.close() }
        val store = UsageStore(context, name)
        try {
            val result = store.overviewEvidence(window, zone, metric, false, hourly = true)
            assertEquals(days, result.map { it.window })
            assertTrue(result.all { !it.hourly && it.value == null })
            assertEquals(OverviewEvidence.INFERRED or OverviewEvidence.UNKNOWN, result.first().flags)
            assertEquals(0, result.last().flags)
            assertEquals(0, OverviewEvidence.compare(window, window, zone, result, result).matched)
        } finally {
            store.close()
            context.deleteDatabase(name)
        }
    }
}
