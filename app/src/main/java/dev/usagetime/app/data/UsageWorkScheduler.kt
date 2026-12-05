package dev.usagetime.app.data

import android.content.Context
import android.content.Intent
import androidx.work.BackoffPolicy
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

private const val COLLECTION_INTERVAL_MINUTES = 30L

internal class UsageWorkScheduler(
    private val enqueuePeriodic: () -> Unit,
    private val enqueueCatchUp: () -> Unit,
) {
    fun schedule() = enqueuePeriodic()
    fun catchUp() = enqueueCatchUp()

    fun onBroadcast(action: String?) {
        if (action in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_USER_UNLOCKED)) {
            schedule()
            catchUp()
        }
    }
}

// Keep Android construction outside the coordinator so routing can run on a plain JVM.
internal fun usageWorkScheduler(context: Context) = UsageWorkScheduler(
    enqueuePeriodic = {
        val prefs = context.getSharedPreferences("usage-work", Context.MODE_PRIVATE)
        val migrate = prefs.getLong("period-minutes", 0) != COLLECTION_INTERVAL_MINUTES
        val policy = if (migrate) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP
        val result = WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork("save-usage", policy, periodicUsageRequest()).result
        if (migrate) result.addListener({
            // Keep the original cadence on later launches. Retry a failed migration on the next one.
            if (runCatching { result.get() }.isSuccess) {
                prefs.edit().putLong("period-minutes", COLLECTION_INTERVAL_MINUTES).apply()
            }
        }, context.mainExecutor)
    },
    enqueueCatchUp = {
        // KEEP coalesces broadcasts without replacing a running collection.
        WorkManager.getInstance(context).enqueueUniqueWork(
            "catch-up-usage", ExistingWorkPolicy.KEEP, catchUpUsageRequest(),
        )
    },
)

internal fun periodicUsageRequest() =
    PeriodicWorkRequestBuilder<UsageWorker>(COLLECTION_INTERVAL_MINUTES, TimeUnit.MINUTES)
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES).build()

internal fun catchUpUsageRequest() =
    OneTimeWorkRequestBuilder<UsageWorker>()
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
