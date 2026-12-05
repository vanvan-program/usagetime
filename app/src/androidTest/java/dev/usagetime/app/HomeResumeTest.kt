package dev.usagetime.app

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import dev.usagetime.app.data.UsageStore
import dev.usagetime.core.AppTotal
import dev.usagetime.core.Dates
import dev.usagetime.core.UsageReport
import dev.usagetime.core.Window
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class HomeResumeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun savedTotalDrawsWhileDatabaseIsBusyAndFreshResumeReusesReport() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val store = UsageStore(app, "home-resume-test.db")
        assumeTrue(store.permitted())
        val model = compose.runOnUiThread { UsageModel(app, store) }
        val at = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val window = Window(Dates.midnight(Dates.date(at, zone), zone), at)
        val report = UsageReport(window, emptyList(), listOf(AppTotal("test", 60000)), 0, false)
        store.todayPreview.save(report, zone, model.selection.metric, model.selection.legacy,
            model.showConfirmed, store.todayPreview.generation)
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        runBlocking {
            val reader = launch(Dispatchers.IO) {
                store.releaseBackgroundMemory {
                    locked.countDown()
                    release.await(30, TimeUnit.SECONDS)
                    false
                }
            }
            try {
                assertTrue(locked.await(10, TimeUnit.SECONDS))
                compose.setContent { UsageApp(model = model) }
                compose.onNodeWithText("上次汇总", substring = true).assertIsDisplayed()
                assertTrue(model.display.report == null)
            } finally {
                release.countDown()
                reader.join()
            }
        }
        compose.waitUntil(60000) {
            store.lastCollectionElapsed != null && model.display.report != null && !model.busy && !model.computing
        }
        val firstLoad = model.lastLoadMillis
        val firstCollection = store.lastCollectionElapsed
        compose.runOnIdle { model.refreshOnResume() }
        compose.waitForIdle()
        assertEquals(firstCollection, store.lastCollectionElapsed)
        assertEquals(firstLoad, model.lastLoadMillis, 0.0)
        compose.runOnIdle { model.refresh() }
        compose.waitUntil(60000) { store.lastCollectionElapsed != firstCollection && !model.busy }
    }
}
