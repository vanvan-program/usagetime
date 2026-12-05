package dev.usagetime.app.data

import android.content.SharedPreferences
import androidx.core.content.edit
import dev.usagetime.core.Dates
import dev.usagetime.core.UsageMetric
import dev.usagetime.core.UsageReport
import java.time.ZoneId

internal data class TodayPreview(val at: Long, val total: Long)

/** A small saved total for the first frame while the full report loads. */
internal class TodayPreviewCache(private val prefs: SharedPreferences) {
    @Volatile var generation = 0L
        private set
    private fun key(zone: ZoneId, metric: UsageMetric, legacy: Boolean, confirmed: Boolean) =
        "${zone.id}|${metric.name}|$legacy|$confirmed"

    @Synchronized
    fun read(now: Long, zone: ZoneId, metric: UsageMetric, legacy: Boolean, confirmed: Boolean): TodayPreview? {
        if (prefs.getString("today-preview-key", null) != key(zone, metric, legacy, confirmed)) return null
        val at = prefs.getLong("today-preview-at", 0)
        if (at > now || Dates.date(at, zone) != Dates.date(now, zone)) return null
        val total = prefs.getLong("today-preview-total", 0)
        return if (total > 0) TodayPreview(at, total) else null
    }

    @Synchronized
    fun save(report: UsageReport, zone: ZoneId, metric: UsageMetric, legacy: Boolean, confirmed: Boolean,
             expectedGeneration: Long) {
        if (expectedGeneration != generation) return
        val at = report.window.end
        if (report.window.start != Dates.midnight(Dates.date(at, zone), zone)) return
        prefs.edit {
            putString("today-preview-key", key(zone, metric, legacy, confirmed))
            putLong("today-preview-at", at)
            putLong("today-preview-total", report.total)
        }
    }

    @Synchronized
    fun clear() {
        generation++
        prefs.edit { remove("today-preview-key"); remove("today-preview-at"); remove("today-preview-total") }
    }
}
