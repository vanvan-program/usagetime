package dev.usagetime.app

import androidx.test.platform.app.InstrumentationRegistry
import dev.usagetime.app.data.TodayPreviewCache
import dev.usagetime.core.AppTotal
import dev.usagetime.core.Dates
import dev.usagetime.core.UsageMetric
import dev.usagetime.core.UsageReport
import dev.usagetime.core.Window
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class TodayPreviewCacheTest {
    @Test fun coldReadRequiresMatchingDayAndMetricAndRejectsInvalidatedWrites() {
        val prefs = InstrumentationRegistry.getInstrumentation().context.getSharedPreferences("preview-test", 0)
        val cache = TodayPreviewCache(prefs)
        cache.clear()
        val generation = cache.generation
        val at = Instant.parse("2026-12-05T01:10:00Z").toEpochMilli()
        val zone = ZoneId.of("Asia/Shanghai")
        val metric = UsageMetric.PRIMARY
        val window = Window(Dates.midnight(Dates.date(at, zone), zone), at)
        val report = UsageReport(window, emptyList(), listOf(AppTotal("app", 60000)), 0, false)
        cache.save(report, zone, metric, false, false, generation)
        assertEquals(60000L, TodayPreviewCache(prefs).read(at, zone, metric, false, false)?.total)
        assertNull(cache.read(at - 1, zone, metric, false, false))
        assertNull(cache.read(at + 86400000, zone, metric, false, false))
        assertNull(cache.read(at, ZoneId.of("UTC"), metric, false, false))
        assertNull(cache.read(at, zone, UsageMetric.VISIBLE, false, false))
        assertNull(cache.read(at, zone, metric, true, false))
        assertNull(cache.read(at, zone, metric, false, true))
        cache.save(report.copy(apps = emptyList()), zone, metric, false, false, generation)
        assertNull(cache.read(at, zone, metric, false, false))
        cache.clear()
        cache.save(report, zone, metric, false, false, generation)
        assertNull(cache.read(at, zone, metric, false, false))
    }
}
