package dev.usagetime.app

import androidx.work.BackoffPolicy
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dev.usagetime.app.data.LAST_BACKGROUND_AT
import dev.usagetime.app.data.LAST_BACKGROUND_TRIGGER
import dev.usagetime.app.data.TRIGGER_KEY
import dev.usagetime.app.data.UsageTrigger
import dev.usagetime.app.data.UsageWorker
import dev.usagetime.app.data.WORK_PREFS
import dev.usagetime.app.data.catchUpUsageRequest
import dev.usagetime.app.data.periodicUsageRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Assume.assumeTrue
import java.util.concurrent.TimeUnit

class UsageWorkRequestTest {
    @Test fun periodicWorkerSavesTodayAndSchedulesTheNextRunWithNoActivity() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = (context.applicationContext as UsageTimeApplication).store
        assumeTrue(store.permitted() && store.recording)
        val started = System.currentTimeMillis()
        val manager = WorkManager.getInstance(context)
        val request = periodicUsageRequest()
        manager.enqueue(request).result.get(10, TimeUnit.SECONDS)
        try {
            val deadline = android.os.SystemClock.elapsedRealtime() + 60000
            while (android.os.SystemClock.elapsedRealtime() < deadline) {
                val info = manager.getWorkInfoById(request.id).get(5, TimeUnit.SECONDS)
                if (info?.state == WorkInfo.State.ENQUEUED &&
                    info.nextScheduleTimeMillis >= started + TimeUnit.MINUTES.toMillis(15)) {
                    val prefs = context.getSharedPreferences("usage-settings", 0)
                    assertTrue(prefs.getLong("today-preview-at", 0) >= started)
                    val work = context.getSharedPreferences(WORK_PREFS, 0)
                    assertTrue(work.getLong(LAST_BACKGROUND_AT, 0) >= started)
                    assertEquals(UsageTrigger.PERIODIC.name, work.getString(LAST_BACKGROUND_TRIGGER, null))
                    assertTrue(store.lastCollectionElapsed != null)
                    return
                }
                Thread.sleep(150)
            }
            throw AssertionError("Periodic collection did not finish and schedule its next run")
        } finally {
            manager.cancelWorkById(request.id).result.get(10, TimeUnit.SECONDS)
        }
    }

    @Test fun periodicRequestRetainsCollectionAndBackoffContract() {
        val spec = periodicUsageRequest().workSpec
        assertEquals(UsageWorker::class.java.name, spec.workerClassName)
        assertTrue(spec.isPeriodic)
        assertEquals(TimeUnit.MINUTES.toMillis(15), spec.intervalDuration)
        assertEquals(BackoffPolicy.EXPONENTIAL, spec.backoffPolicy)
        assertEquals(TimeUnit.MINUTES.toMillis(1), spec.backoffDelayDuration)
        assertEquals(0L, spec.initialDelay)
    }

    @Test fun catchUpRequestRetainsCollectionAndBackoffContract() {
        val spec = catchUpUsageRequest().workSpec
        assertEquals(UsageWorker::class.java.name, spec.workerClassName)
        assertFalse(spec.isPeriodic)
        assertEquals(BackoffPolicy.EXPONENTIAL, spec.backoffPolicy)
        assertEquals(TimeUnit.SECONDS.toMillis(30), spec.backoffDelayDuration)
        assertEquals(0L, spec.initialDelay)
    }

    @Test fun onlyBootAndUpdateAskForExpeditedExecutionOnAndroid12OrLater() {
        for (trigger in listOf(UsageTrigger.BOOT, UsageTrigger.UPDATE, UsageTrigger.SCREEN_OFF, UsageTrigger.AFTER_EXIT)) {
            val spec = catchUpUsageRequest(trigger).workSpec
            assertEquals(trigger.name, spec.input.getString(TRIGGER_KEY))
            val highPriority = trigger == UsageTrigger.BOOT || trigger == UsageTrigger.UPDATE
            assertEquals(android.os.Build.VERSION.SDK_INT >= 31 && highPriority, spec.expedited)
            assertEquals(if (trigger == UsageTrigger.AFTER_EXIT) 120_000L else 0L, spec.initialDelay)
            assertEquals(androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST, spec.outOfQuotaPolicy)
        }
    }
}
