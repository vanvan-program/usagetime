package dev.usagetime.app.data

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import androidx.core.content.edit
import androidx.work.BackoffPolicy
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.workDataOf
import dev.usagetime.app.UsageTimeApplication
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

internal const val COLLECTION_INTERVAL_MINUTES = 15L
internal const val EXIT_DELAY_MINUTES = 2L
internal const val WORK_PREFS = "usage-work"
internal const val TRIGGER_KEY = "trigger"
private const val PERIODIC_WORK = "save-usage"
private const val CATCH_UP_WORK = "catch-up-usage"
private const val AFTER_EXIT_WORK = "after-exit-usage"

internal enum class UsageTrigger { PERIODIC, BOOT, UPDATE, SCREEN_OFF, AFTER_EXIT, CATCH_UP }

internal fun screenOffDue(lastElapsed: Long?, now: Long): Boolean =
    lastElapsed == null || now - lastElapsed >= TimeUnit.MINUTES.toMillis(EXIT_DELAY_MINUTES)

internal class UsageWorkScheduler(
    private val enqueuePeriodic: suspend () -> Unit,
    private val enqueueCatchUp: suspend (UsageTrigger) -> Unit,
    private val recording: () -> Boolean,
    private val cancel: suspend () -> Unit,
) {
    // Recheck the switch inside the lock so delayed broadcasts cannot undo a pause.
    private val changes = Mutex()

    suspend fun schedule() = changes.withLock {
        if (recording()) enqueuePeriodic() else cancel()
    }

    suspend fun catchUp(trigger: UsageTrigger = UsageTrigger.CATCH_UP) = changes.withLock {
        if (recording()) enqueueCatchUp(trigger)
    }

    suspend fun onBroadcast(action: String?) {
        val trigger = when (action) {
            Intent.ACTION_BOOT_COMPLETED -> UsageTrigger.BOOT
            Intent.ACTION_MY_PACKAGE_REPLACED -> UsageTrigger.UPDATE
            Intent.ACTION_SCREEN_OFF -> UsageTrigger.SCREEN_OFF
            else -> return
        }
        if (trigger != UsageTrigger.SCREEN_OFF) schedule()
        catchUp(trigger)
    }
}

// Keep Android construction outside the coordinator so routing can run on a plain JVM.
internal fun usageWorkScheduler(app: UsageTimeApplication): UsageWorkScheduler {
    val manager = WorkManager.getInstance(app)
    val prefs = app.getSharedPreferences(WORK_PREFS, Context.MODE_PRIVATE)
    return UsageWorkScheduler(
        enqueuePeriodic = {
            val migrate = prefs.getLong("period-minutes", 0) != COLLECTION_INTERVAL_MINUTES
            val policy = if (migrate) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP
            manager.enqueueUniquePeriodicWork(PERIODIC_WORK, policy, periodicUsageRequest()).await()
            if (migrate) prefs.edit { putLong("period-minutes", COLLECTION_INTERVAL_MINUTES) }
        },
        enqueueCatchUp = { trigger ->
            val due = trigger != UsageTrigger.SCREEN_OFF ||
                screenOffDue(app.store.lastCollectionElapsed, SystemClock.elapsedRealtime())
            if (due && app.store.permitted()) {
                // A delayed exit job must never hold up boot or update broadcasts.
                val name = if (trigger == UsageTrigger.AFTER_EXIT) AFTER_EXIT_WORK else CATCH_UP_WORK
                manager.enqueueUniqueWork(name, ExistingWorkPolicy.KEEP, catchUpUsageRequest(trigger)).await()
            }
        },
        recording = { app.store.recording },
        cancel = {
            manager.cancelUniqueWork(PERIODIC_WORK).await()
            manager.cancelUniqueWork(CATCH_UP_WORK).await()
            manager.cancelUniqueWork(AFTER_EXIT_WORK).await()
        },
    )
}

internal fun periodicUsageRequest() =
    PeriodicWorkRequestBuilder<UsageWorker>(COLLECTION_INTERVAL_MINUTES, TimeUnit.MINUTES)
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES).build()

internal fun catchUpUsageRequest(trigger: UsageTrigger = UsageTrigger.CATCH_UP) =
    OneTimeWorkRequestBuilder<UsageWorker>()
        .setInputData(workDataOf(TRIGGER_KEY to trigger.name))
        .apply {
            if (trigger == UsageTrigger.AFTER_EXIT) setInitialDelay(EXIT_DELAY_MINUTES, TimeUnit.MINUTES)
            // Before Android 12 expedited work requires a foreground service and notification.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                (trigger == UsageTrigger.BOOT || trigger == UsageTrigger.UPDATE)) {
                setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            }
        }
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
