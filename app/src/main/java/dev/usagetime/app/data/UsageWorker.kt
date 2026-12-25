package dev.usagetime.app.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.os.UserManager
import android.util.Log
import androidx.core.content.edit
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.usagetime.app.UsageTimeApplication
import dev.usagetime.app.UsageWidgetProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

internal const val LAST_BACKGROUND_AT = "last-background-at"
internal const val LAST_BACKGROUND_TRIGGER = "last-background-trigger"

class UsageWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        if (!applicationContext.getSystemService(UserManager::class.java).isUserUnlocked) {
            throw SyncUnavailable("用户解锁后补记")
        }
        val app = applicationContext as UsageTimeApplication
        app.startupWorkGate.awaitReportIfLaunching()
        val source = inputData.getString(TRIGGER_KEY)
        val trigger = UsageTrigger.entries.firstOrNull { it.name == source } ?: UsageTrigger.PERIODIC
        collectionLock.withLock {
            val store = app.store
            if (!store.recording || !store.permitted()) return@withLock
            val now = SystemClock.elapsedRealtime()
            if (trigger == UsageTrigger.SCREEN_OFF && !screenOffDue(store.lastCollectionElapsed, now)) return@withLock
            // A rescheduled periodic job can start alongside the boot or upgrade request.
            val previous = if (trigger == UsageTrigger.AFTER_EXIT) store.lastCollectionElapsed else lastSaveElapsed
            if (previous != null && now - previous < 60_000L) return@withLock
            if (store.collect() == COLLECTION_SAVED) {
                lastSaveElapsed = SystemClock.elapsedRealtime()
                app.getSharedPreferences(WORK_PREFS, Context.MODE_PRIVATE).edit {
                    putLong(LAST_BACKGROUND_AT, System.currentTimeMillis())
                    putString(LAST_BACKGROUND_TRIGGER, trigger.name)
                }
                store.prepareTodayPreview()
                UsageWidgetProvider.requestUpdate(app)
            }
        }
        Result.success()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: SyncUnavailable) {
        if (runAttemptCount < 5) Result.retry() else Result.failure()
    } catch (_: SecurityException) {
        Result.success()
    } catch (_: Exception) {
        if (runAttemptCount < 3) Result.retry() else Result.failure()
    }

    private companion object {
        val collectionLock = Mutex()
        var lastSaveElapsed: Long? = null
    }
}

class RescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as UsageTimeApplication
        val pending = goAsync()
        app.observationScope.launch {
            try {
                // Keep the process eligible until WorkManager has persisted the requests.
                withTimeout(8_000) { app.usageScheduler.onBroadcast(intent.action) }
            } catch (e: Exception) {
                Log.w("UsageTimeSync", "Unable to reschedule background collection", e)
            } finally {
                pending.finish()
            }
        }
    }
}
