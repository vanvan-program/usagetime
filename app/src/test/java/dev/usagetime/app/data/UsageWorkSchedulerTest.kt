package dev.usagetime.app.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageWorkSchedulerTest {
    private val calls = mutableListOf<String>()
    private var recording = true
    private val scheduler = UsageWorkScheduler(
        enqueuePeriodic = { calls += "periodic" },
        enqueueCatchUp = { calls += it.name },
        recording = { recording },
        cancel = { calls += "cancel" },
    )

    @Test fun startupSchedulesOnlyPeriodicWork() = runBlocking {
        scheduler.schedule()
        assertEquals(listOf("periodic"), calls)
    }

    @Test fun explicitCatchUpDoesNotReschedulePeriodicWork() = runBlocking {
        scheduler.catchUp()
        assertEquals(listOf("CATCH_UP"), calls)
    }

    @Test fun bootAndUpgradeScheduleBeforeCatchUp() = runBlocking {
        scheduler.onBroadcast("android.intent.action.BOOT_COMPLETED")
        scheduler.onBroadcast("android.intent.action.MY_PACKAGE_REPLACED")
        assertEquals(listOf("periodic", "BOOT", "periodic", "UPDATE"), calls)
    }

    @Test fun screenOffOnlyRequestsCatchUpWhenDue() = runBlocking {
        scheduler.onBroadcast("android.intent.action.SCREEN_OFF")
        assertEquals(listOf("SCREEN_OFF"), calls)
        assertTrue(screenOffDue(null, 1000L))
        assertFalse(screenOffDue(2000L, 121999L))
        assertTrue(screenOffDue(2000L, 122000L))
    }

    @Test fun pausedRecordingCancelsJobsAndIgnoresBroadcastsUntilEnabled() = runBlocking {
        recording = false
        scheduler.schedule()
        scheduler.onBroadcast("android.intent.action.SCREEN_OFF")
        scheduler.onBroadcast("android.intent.action.BOOT_COMPLETED")
        scheduler.catchUp(UsageTrigger.AFTER_EXIT)
        scheduler.catchUp()
        recording = true
        scheduler.schedule()
        assertEquals(listOf("cancel", "cancel", "periodic"), calls)
    }

    @Test fun unrelatedActionsAreIgnored() = runBlocking {
        listOf(null, "", "android.intent.action.LOCKED_BOOT_COMPLETED", "android.intent.action.SCREEN_ON",
            "android.intent.action.PACKAGE_REPLACED", "android.intent.action.USER_UNLOCKED").forEach {
            scheduler.onBroadcast(it)
        }
        assertEquals(emptyList<String>(), calls)
    }

    @Test fun repeatedBroadcastsReachWorkManagerForKeepCoalescing() = runBlocking {
        repeat(2) { scheduler.onBroadcast("android.intent.action.BOOT_COMPLETED") }
        assertEquals(listOf("periodic", "BOOT", "periodic", "BOOT"), calls)
    }

    @Test fun periodicFailurePropagatesAndSkipsCatchUp() {
        val failure = IllegalStateException("unavailable")
        val failing = UsageWorkScheduler({ throw failure }, { calls += it.name }, { true }, {})
        assertSame(failure, assertThrows(IllegalStateException::class.java) {
            runBlocking { failing.onBroadcast("android.intent.action.BOOT_COMPLETED") }
        })
        assertEquals(emptyList<String>(), calls)
    }

    @Test fun catchUpFailurePropagatesAfterPeriodicScheduling() {
        val failure = IllegalStateException("unavailable")
        val failing = UsageWorkScheduler({ calls += "periodic" }, { throw failure }, { true }, {})
        assertSame(failure, assertThrows(IllegalStateException::class.java) {
            runBlocking { failing.onBroadcast("android.intent.action.BOOT_COMPLETED") }
        })
        assertEquals(listOf("periodic"), calls)
    }
}
