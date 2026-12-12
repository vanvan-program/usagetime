package dev.usagetime.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*
import androidx.test.platform.app.InstrumentationRegistry
import dev.usagetime.app.data.*
import dev.usagetime.core.Grain
import dev.usagetime.core.Period
import kotlinx.coroutines.runBlocking

class UsageFlowTest {
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()
    private fun tab(label: String) = compose.onNode(hasText(label) and isSelectable())

    @Test fun detailPeriodChangeStartsAtTheNewSummaryAndResetsTheBreakdown() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[UsageModel::class.java] }
        compose.runOnIdle { model.useDemo(true); model.period(Period.DAYS30); model.navigate(Destination.Apps) }
        compose.waitUntil(10_000) { !model.computing && !model.busy && model.display.report != null }
        compose.runOnIdle { model.openApp("com.tencent.mm") }
        compose.waitUntil(10_000) { !model.computing && model.display.all != null }
        val list = compose.onNode(hasScrollToIndexAction())
        list.performScrollToKey("bucket-heading")
        tab("按时长").performClick()
        tab("7天").performClick()
        compose.waitUntil(10_000) { !model.computing && model.display.report?.buckets?.size == 7 }
        compose.onNodeWithContentDescription("选择统计周期").assertIsDisplayed()
        compose.onNodeWithText("单应用趋势").assertIsDisplayed()
        list.performScrollToKey("bucket-heading")
        tab("按时间").assertIsSelected()
    }

    @Test fun repeatedAppVisitsShowOnlyTheActiveReportAndResetScrollForAnotherApp() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[UsageModel::class.java] }
        compose.runOnIdle { model.useDemo(true); model.period(Period.DAYS30); model.navigate(Destination.Apps) }
        compose.waitUntil(10_000) { !model.computing && !model.busy && model.display.report != null }
        val ranking = compose.runOnIdle { model.display }
        val first = ranking.report!!.apps.first()
        val second = ranking.report!!.apps[1]
        for (app in listOf(first, second, first)) {
            compose.onNode(hasText(model.label(app.app)) and hasClickAction()).performScrollTo().performClick()
            compose.waitUntil(10_000) { !model.computing && model.display.all != null }
            compose.onNodeWithContentDescription("选择统计周期").assertIsDisplayed()
            compose.onNodeWithText(dev.usagetime.core.durationText(app.millis)).assertIsDisplayed()
            compose.onNode(hasSetTextAction()).assertDoesNotExist()
            compose.runOnIdle { assertEquals(app.app, model.display.report!!.apps.single().app) }
            compose.onNode(hasScrollToIndexAction()).performScrollToKey("bucket-heading")
            tab("按时间").assertIsSelected()
            tab("按时长").performClick()
            compose.onNodeWithContentDescription("返回应用列表").performClick()
            compose.onNodeWithText("单应用趋势").assertDoesNotExist()
            tab("按时间").assertDoesNotExist()
            compose.onNode(hasSetTextAction()).assertIsDisplayed()
            compose.runOnIdle { assertSame(ranking, model.display) }
        }
    }

    @Test fun detailSortOnlyReordersRowsAndComparisonTargetsTheOpenedApp() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[UsageModel::class.java] }
        compose.runOnIdle { model.useDemo(true); model.period(Period.DAYS30); model.navigate(Destination.Apps) }
        compose.waitUntil(10_000) { !model.computing && !model.busy && model.display.report != null }
        compose.runOnIdle { model.move(-1) }
        compose.waitUntil(10_000) { !model.computing && model.display.report != null }
        compose.runOnIdle { model.openApp("com.tencent.mm") }
        compose.waitUntil(10_000) { !model.computing && model.display.all != null }
        val data = compose.runOnIdle { model.display }
        val buckets = data.report!!.buckets
        val peak = buckets.asReversed().maxBy { it.millis }
        val list = compose.onNode(hasScrollToIndexAction())
        list.performScrollToKey("bucket-heading")
        tab("按时间").assertIsSelected()
        val latestTop = compose.onNodeWithText(buckets.last().label).fetchSemanticsNode().boundsInRoot.top
        tab("按时长").performClick()
        tab("按时长").assertIsSelected()
        assertEquals(latestTop, compose.onNodeWithText(peak.label).fetchSemanticsNode().boundsInRoot.top, 1f)
        compose.runOnIdle { assertSame(data, model.display); assertFalse(model.computing) }
        tab("按时间").performClick()
        assertEquals(latestTop, compose.onNodeWithText(buckets.last().label).fetchSemanticsNode().boundsInRoot.top, 1f)
        list.performScrollToKey("app-stats")
        compose.onNodeWithText("对比历史 ›").performClick()
        compose.runOnIdle {
            assertEquals(Destination.Compare, model.selection.destination)
            assertEquals("com.tencent.mm", model.selection.compareApp)
            assertFalse(model.selection.detail)
            assertNull(model.parentAppList)
        }
    }

    @Test fun detailSuspendsSearchAndRestoresTheFilteredListWithCategoryEdits() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[UsageModel::class.java] }
        compose.runOnIdle { model.useDemo(true); model.period(Period.DAYS30); model.navigate(Destination.Apps) }
        compose.waitUntil(10_000) { !model.computing && !model.busy && model.display.report != null }
        tab("按名称").performClick()
        val search = compose.onNode(hasSetTextAction())
        search.performScrollTo().performClick().performTextInput("com.tencent.mm")
        compose.onNodeWithText("找到 1 个应用").assertIsDisplayed()
        compose.onNode(hasText("微信") and hasClickAction()).performScrollTo().performClick()
        compose.waitUntil(10_000) { !model.computing && model.display.all != null }
        search.assertDoesNotExist()
        tab("按名称").assertDoesNotExist()
        compose.onNodeWithContentDescription("选择统计周期").assertIsDisplayed()
        compose.onNodeWithText("分类：社交 · 修改").performScrollTo().performClick()
        compose.onNodeWithText("学习").performScrollTo().performClick()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        search.assertIsNotFocused().assertTextContains("com.tencent.mm")
        tab("按名称").assertIsSelected()
        compose.onNodeWithText("找到 1 个应用").assertIsDisplayed()
        compose.onNodeWithText("· 学习", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("清除搜索").performClick()
        compose.onNodeWithText("7 个应用").assertExists()
        compose.runOnIdle { assertNull(model.parentAppList) }
    }

    @Test fun detailBackRestoresSelectedCategoryUntilLeavingAnalysis() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[UsageModel::class.java] }
        compose.runOnIdle { model.useDemo(true); model.period(Period.DAYS7) }
        tab("分析").performClick()
        tab("分类分布").performClick()
        compose.waitUntil(10_000) { !model.computing && !model.busy && model.display.report != null }
        compose.onNodeWithText("社交").performScrollTo().performClick()
        compose.onNode(hasText("微信") and hasClickAction()).performScrollTo().performClick()
        compose.onNodeWithContentDescription("返回分类分布").assertExists()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        tab("分类分布").assertIsSelected()
        compose.onNodeWithText("返回分类分布").assertIsDisplayed()
        compose.onNode(hasText("微信") and hasClickAction()).assertIsDisplayed()
        tab("总览").performClick()
        tab("分析").performClick()
        compose.onNodeWithText("返回分类分布").assertDoesNotExist()
        compose.onNodeWithText("应用累计用时").performScrollTo().assertIsDisplayed()
    }

    @Test fun detailBackRestoresOriginAndCancelsObsoleteLoads() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[UsageModel::class.java] }
        compose.runOnIdle { model.useDemo(true); model.period(Period.DAYS30) }
        for (origin in listOf(Destination.Overview, Destination.Apps, Destination.Compare)) {
            compose.runOnIdle { model.navigate(origin) }
            compose.waitUntil(10_000) { !model.busy && !model.computing && model.display.report != null }
            val parent = compose.runOnIdle { model.display }
            val previous = compose.runOnIdle { model.selection }
            compose.runOnIdle {
                model.openApp("com.tencent.mm")
                assertEquals(origin, model.detailOrigin)
                assertNull(model.display.report)
                model.navigate(model.detailOrigin)
                assertFalse(model.computing)
                assertSame(parent, model.display)
                assertEquals(previous, model.selection)
            }
            compose.runOnIdle { assertSame(parent, model.display); model.openApp("com.tencent.mm") }
            compose.waitUntil(10_000) { !model.computing && model.display.all != null }
            val label = if (origin == Destination.Apps) "返回应用列表" else "返回${origin.title}"
            compose.onNodeWithContentDescription(label).performClick()
            compose.runOnIdle {
                assertEquals(previous, model.selection)
                assertSame(parent, model.display)
            }
        }
    }

    @Test fun detailMetricChangeRejectsTheOldReport() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[UsageModel::class.java] }
        compose.runOnIdle { model.useDemo(true); model.period(Period.DAYS7) }
        compose.waitUntil(10_000) { !model.computing && !model.busy && model.display.report != null }
        val original = compose.runOnIdle { model.display }
        val changed = dev.usagetime.core.UsageMetric.entries.first { it != model.selection.metric }
        compose.runOnIdle {
            model.openApp("com.tencent.mm")
            model.change { it.copy(metric = changed) }
            model.navigate(model.detailOrigin)
            assertEquals(changed, model.selection.metric)
            assertNull(model.display.report)
        }
        compose.waitUntil(10_000) { !model.computing && model.display.report != null }
        compose.runOnIdle { assertNotSame(original, model.display); assertNull(model.display.all) }
    }

    @Test fun demoStatisticsDetailsAndComparison(){
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[UsageModel::class.java] }
        compose.runOnIdle { model.useDemo(true); model.period(Period.DAYS7) }
        compose.waitUntil(10000){compose.onAllNodesWithText("使用趋势").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("示例数据").assertExists()
        compose.onNodeWithText("7天").assertHeightIsAtLeast(androidx.compose.ui.unit.Dp(48f)).performClick()
        compose.onNodeWithContentDescription("查看统计口径").performClick()
        compose.onNodeWithText("数据说明").assertExists()
        compose.onNodeWithText("记录覆盖详情").performScrollTo().assertExists()
        compose.onNodeWithText("完成").performScrollTo().performClick()
        compose.onNodeWithText("折线").performScrollTo().performClick()
        tab("应用").performClick()
        compose.onNode(hasSetTextAction()).performScrollTo().performTextInput("微信")
        compose.onNode(hasText("微信") and hasClickAction() and !hasSetTextAction()).performScrollTo().performClick()
        compose.onNodeWithContentDescription("返回应用列表").assertExists()
        compose.onNodeWithContentDescription("查看统计口径").performScrollTo().performClick()
        val basis = if (model.showConfirmed) "本期累计包含精确记录和估算时长。" else "本期累计采用估算时长。"
        compose.onNodeWithText(basis).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("完成").performScrollTo().performClick()
        compose.onNodeWithText("30天").performClick()
        compose.runOnIdle { assertEquals(Period.DAYS30, model.selection.period) }
        compose.onNodeWithContentDescription("返回应用列表").performClick()
        compose.runOnIdle { assertEquals(Period.DAYS7, model.selection.period) }
        compose.onNode(hasSetTextAction()).assertExists()
        compose.onNodeWithContentDescription("返回应用列表").assertDoesNotExist()
        tab("分析").performClick()
        compose.onNodeWithText("月对比").performClick()
        compose.onNodeWithText("月对比").assertIsSelected()
        compose.onNode(hasText("完整", substring = true) and isSelectable()).performClick()
        tab("设置").performClick()
        compose.onNodeWithText("深色").performScrollTo().performClick()
        compose.onNodeWithText("浅色").performClick()
    }
    @Test fun toolbarRangeIsSharedWithCategoryNavigatorAndWeekSelectsWholePeriod() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[UsageModel::class.java] }
        compose.runOnIdle { model.useDemo(true) }
        compose.waitUntil(10_000) { model.display.report != null && !model.computing }
        val today = compose.runOnIdle { dev.usagetime.core.Dates.date(model.now, model.zone) }
        compose.onNodeWithContentDescription("更多周期与操作").performClick()
        compose.onNodeWithText("选择自定义日期").performClick()
        compose.onNodeWithText("最近7天").performClick()
        compose.runOnIdle {
            assertEquals(Period.CUSTOM, model.selection.period)
            assertEquals(today.minusDays(6) to today, model.selection.custom)
        }
        tab("分析").performClick()
        tab("分类分布").performClick()
        compose.onNodeWithContentDescription("选择统计周期").performClick()
        compose.onNodeWithText("选择日期范围").assertExists()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithContentDescription("更多周期与操作").performClick()
        compose.onNodeWithText("本周").performClick()
        compose.onNodeWithContentDescription("选择统计周期").performClick()
        compose.onNodeWithText("选择统计周").assertExists()
        compose.onNodeWithText("上周").performClick()
        compose.runOnIdle {
            assertEquals(Period.WEEK, model.selection.period)
            assertEquals(dev.usagetime.core.Dates.week(today).minusWeeks(1), model.selection.anchor)
        }
    }

    @Test fun summaryTabsKeepTheRenderedReportAndDateArrowsStillReload() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[UsageModel::class.java] }
        compose.runOnIdle { model.useDemo(true) }
        // Today's demo can legitimately be empty before the first sample of the day.
        compose.onNodeWithText("30天").performClick()
        compose.waitUntil(10_000) {
            model.selection.period == Period.DAYS30 && model.display.report != null && !model.computing && !model.busy
        }
        // Prime the preferred analysis pane before checking same-range tab reuse.
        tab("分析").performClick()
        tab("分类分布").performClick()
        compose.waitUntil(10_000) { model.selection.page == 4 && model.display.report != null && !model.computing }
        tab("总览").performClick()
        val shared = compose.runOnIdle { model.display }
        assertTrue(shared.report!!.total > 0)

        repeat(3) {
            for ((label, page) in listOf("应用" to 1, "分析" to 4, "总览" to 0)) {
                tab(label).performClick()
                compose.runOnIdle {
                    assertEquals(page, model.selection.page)
                    assertSame(shared, model.display)
                    assertFalse(model.computing)
                }
            }
        }

        tab("分析").performClick()
        tab("分类分布").performClick()
        compose.onNodeWithText("7天").performClick()
        compose.waitUntil(10_000) { model.display.report != null && !model.computing && !model.busy }
        val current = compose.runOnIdle { model.display.report!!.window }
        compose.onNodeWithContentDescription("下一周期").assertIsNotEnabled()
        compose.onNodeWithContentDescription("上一周期").performClick()
        compose.waitUntil(10_000) { model.display.report != null && !model.computing && !model.busy }
        assertTrue(compose.runOnIdle { model.display.report!!.window.end } <= current.start)
        compose.onNodeWithContentDescription("下一周期").performClick()
        compose.waitUntil(10_000) { model.display.report != null && !model.computing && !model.busy }
        assertEquals(current, compose.runOnIdle { model.display.report!!.window })
        compose.onNodeWithContentDescription("下一周期").assertIsNotEnabled()
    }

    @Test fun desktopUsesSecondaryNavigationAndReturnsToTheOpeningTab() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[UsageModel::class.java] }
        val originallyEnabled = compose.runOnIdle { model.showDesktopData }
        try {
            compose.runOnIdle { model.useDemo(true); model.showDesktopData(true); model.navigate(3) }
            tab("电脑").assertDoesNotExist()
            compose.onNodeWithText("同步与电脑数据").performScrollTo().performClick()
            compose.onNodeWithText("查看电脑用时").performScrollTo().performClick()
            tab("设置").assertIsSelected()
            compose.onNodeWithContentDescription("返回上一级").performClick()
            compose.runOnIdle { assertEquals(3, model.selection.page) }
            tab("总览").performClick()
            compose.waitUntil(10_000) { model.display.report != null && !model.computing }
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("电脑用时"))
            compose.onNodeWithText("查看").performClick()
            tab("总览").assertIsSelected()
            compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.runOnIdle { assertEquals(0, model.selection.page) }
        } finally {
            compose.runOnIdle { model.showDesktopData(originallyEnabled) }
        }
    }

    @Test fun allHistoryChartFollowsDayWeekAndMonthControls() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[UsageModel::class.java] }
        compose.runOnIdle { model.useDemo(true); model.period(Period.ALL) }
        val chart = compose.onNode(hasContentDescription("柱状图", substring = true))
        fun checkGrain(grain: Grain) {
            compose.waitUntil(10_000) {
                model.selection.grain == grain && !model.busy && !model.computing &&
                    model.display.report != null && model.overviewCache.snapshot().any { (key, insights) ->
                        key.period == Period.ALL && key.demo && key.grain == grain &&
                            key.window == model.display.report?.window && insights.trend != null
                    }
            }
            val count = compose.runOnIdle { model.display.report!!.buckets.size }
            val range = chart.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].range
            assertEquals(grain.label, count - 1f, range.endInclusive, 0f)
            if (grain == Grain.DAY) compose.onNodeWithText("定位峰值 ›").assertExists()
        }
        checkGrain(Grain.MONTH)
        for (grain in listOf(Grain.DAY, Grain.WEEK, Grain.MONTH, Grain.DAY)) {
            compose.onNodeWithText(grain.label).performScrollTo().performClick()
            checkGrain(grain)
        }
        compose.onNodeWithText("定位峰值 ›").performClick()
        val selected = chart.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current.toInt()
        compose.runOnIdle {
            val buckets = model.display.report!!.buckets
            assertEquals(buckets.maxOf { it.millis }, buckets[selected].millis)
        }
    }

    @Test fun denseChartKeepsIndividualDataPointSelectionWhenChangingStyle() {
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[UsageModel::class.java] }
        compose.runOnIdle {
            model.useDemo(true)
            model.change { it.copy(period = Period.ALL, grain = Grain.DAY) }
        }
        compose.waitUntil(10_000) {
            (model.display.report?.buckets?.size ?: 0) >= 80 && !model.computing && !model.busy
        }
        compose.onNodeWithText("折线").performScrollTo()
        fun findChart(style: String) = compose.onNode(hasContentDescription(style, substring = true))
        fun selectedPoint(style: String) =
            findChart(style).fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current

        findChart("柱状图").performSemanticsAction(SemanticsActions.SetProgress) { action ->
            assertTrue(action(45f))
        }
        assertEquals(45f, selectedPoint("柱状图"), 0f)
        compose.onNodeWithText("折线").performClick()
        assertEquals(45f, selectedPoint("折线图"), 0f)
        findChart("折线图").performSemanticsAction(SemanticsActions.SetProgress) { action -> assertTrue(action(46f)) }
        assertEquals(46f, selectedPoint("折线图"), 0f)
    }

    @Test fun databaseDeduplicatesAndRejectsInvalidBackup()=runBlocking{
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val store=UsageStore(context,"qa-${java.util.UUID.randomUUID()}.db")
        val body="""{"format":"usagetime-backup","version":1,"intervals":[{"app":"qa.fixture","start":1000,"end":61000}],"coverage":[{"start":1000,"end":61000,"reliable":true}],"apps":[{"app":"qa.fixture","label":"QA"}]}"""
        store.importJson(body);store.importJson(body)
        assertEquals(1,store.readLegacy(dev.usagetime.core.Window(0,62000)).intervals.count{it.app=="qa.fixture"})
        assertTrue(store.exportJson().contains("usagetime-backup"))
        assertTrue(runCatching{store.importJson(body.replace("61000","-1"))}.isFailure)
    }
}
