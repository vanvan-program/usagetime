package dev.usagetime.app

import android.animation.ValueAnimator
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import dev.usagetime.core.Bucket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HindsightComponentsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun bottomIndicatorFollowsSelectionAndCanReverse() =
        checkBottomIndicator(listOf("总览", "应用", "对比", "分类", "设置"), LayoutDirection.Ltr)

    @Test fun sixBottomTabsAlignInNarrowRtlLayout() =
        checkBottomIndicator(listOf("总览", "应用", "对比", "分类", "电脑", "设置"), LayoutDirection.Rtl)

    private fun checkBottomIndicator(labels: List<String>, direction: LayoutDirection) {
        val selected = mutableStateOf(0)
        var clicks = 0
        var fill = Color.Unspecified
        var accent = Color.Unspecified
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                HindsightTheme(dark = direction == LayoutDirection.Rtl) {
                    val palette = hindsightColors()
                    SideEffect {
                        fill = palette.accentSoft
                        accent = palette.accent
                    }
                    Box(Modifier.width(320.dp).testTag("nav")) {
                        HindsightBottomNavigation(labels, List(labels.size) { AppIcons.CalendarMonth },
                            selected.value, decorated = false) { selected.value = it; clicks++ }
                    }
                }
            }
        }
        val nav = compose.onNodeWithTag("nav")
        val bounds = nav.fetchSemanticsNode().boundsInRoot
        fun tab(index: Int) = compose.onNodeWithText(labels[index])
        fun center(index: Int) = tab(index).fetchSemanticsNode().boundsInRoot.center.x - bounds.left
        val row = tab(0).fetchSemanticsNode().boundsInRoot
        assertTrue(row.width >= with(compose.density) { 48.dp.toPx() } - 1f)
        val y = (row.top - bounds.top).toInt() + with(compose.density) { 9.dp.roundToPx() }
        fun indicatorSpan(): IntRange {
            val image = nav.captureToImage().toPixelMap()
            val xs = (0 until image.width).filter { x -> image[x, y] == fill }
            assertTrue("Expected one solid indicator", xs.isNotEmpty() && xs.size == xs.last() - xs.first() + 1)
            return xs.first()..xs.last()
        }
        fun IntRange.midpoint() = (first + last) / 2f
        fun iconHasAccent(index: Int): Boolean {
            val image = nav.captureToImage().toPixelMap()
            val radius = with(compose.density) { 11.dp.roundToPx() }
            val iconY = (row.top - bounds.top).toInt() + with(compose.density) { 21.dp.roundToPx() }
            val iconX = center(index).toInt()
            return (iconY - radius..iconY + radius).any { py ->
                (iconX - radius..iconX + radius).any { px -> image[px, py] == accent }
            }
        }
        val first = center(0)
        val last = center(labels.lastIndex)
        val initial = indicatorSpan()
        assertEquals(first, initial.midpoint(), 2f)
        assertTrue(iconHasAccent(0))
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread { selected.value = labels.lastIndex }
            compose.mainClock.advanceTimeBy(48)
            tab(labels.lastIndex).assertIsSelected()
            assertEquals(!ValueAnimator.areAnimatorsEnabled(), iconHasAccent(labels.lastIndex))
            compose.mainClock.advanceTimeBy(32)
            val moving = indicatorSpan()
            val progress = (moving.midpoint() - first) / (last - first)
            if (ValueAnimator.areAnimatorsEnabled()) {
                assertTrue("Motion progress: $progress", progress in 0.1f..0.9f)
                assertTrue("Pill should stretch in flight", moving.count() > initial.count() + 2)
            } else {
                assertEquals(1f, progress, 0.01f)
                assertEquals(initial.count().toFloat(), moving.count().toFloat(), 2f)
            }
            compose.runOnUiThread { selected.value = 0 }
            compose.mainClock.advanceTimeByFrame()
            if (ValueAnimator.areAnimatorsEnabled()) {
                val retargeted = (indicatorSpan().midpoint() - first) / (last - first)
                assertTrue("Retarget should continue in flight", retargeted in 0.05f..0.95f)
            }
            compose.mainClock.advanceTimeBy(600)
            val settled = indicatorSpan()
            assertEquals(first, settled.midpoint(), 2f)
            assertEquals(initial, settled)
            assertTrue(iconHasAccent(0))
            tab(1).performTouchInput { down(center); cancel() }
            compose.runOnIdle { assertEquals(0, clicks) }
            tab(0).performClick()
            compose.runOnIdle { assertEquals(1, clicks) }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun detailEntranceAndInterruptedBackRespectSystemAnimationSetting() {
        val target = mutableStateOf(1 to false)
        compose.setContent {
            PageEntrance(target.value.first, target.value.second) {
                Box(Modifier.padding(40.dp)) {
                    Spacer(Modifier.size(20.dp).testTag("page-marker"))
                }
            }
        }
        fun markerX() = compose.onNodeWithTag("page-marker").fetchSemanticsNode().boundsInRoot.left
        val origin = markerX()
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread { target.value = 1 to true }
            compose.mainClock.advanceTimeBy(48)
            val entering = markerX()
            compose.runOnUiThread { target.value = 1 to false }
            compose.mainClock.advanceTimeBy(48)
            val returning = markerX()
            if (ValueAnimator.areAnimatorsEnabled()) {
                assertTrue("Detail should enter from the right", entering > origin)
                assertTrue("Returning list should enter from the left", returning < origin)
            } else {
                assertEquals(origin, entering, 0.5f)
                assertEquals(origin, returning, 0.5f)
            }
            compose.mainClock.advanceTimeBy(250)
            assertEquals(origin, markerX(), 0.5f)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun chartScrubsInBothDirectionsAndLeavesVerticalDragsToThePage() {
        val buckets = List(8) { Bucket(it.toLong(), it + 1L, "时段$it", 60_000L, true, true) }
        var scrollPosition: () -> Int = { 0 }
        compose.setContent {
            HindsightTheme(dark = false) {
                val scroll = rememberScrollState()
                SideEffect { scrollPosition = { scroll.value } }
                Column(Modifier.width(280.dp).height(260.dp).verticalScroll(scroll)) {
                    UsageChart(buckets)
                    Spacer(Modifier.height(400.dp))
                }
            }
        }
        val chart = compose.onNode(hasContentDescription("柱状图", substring = true))
        fun selected() = chart.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        assertEquals(0f, selected(), 0f)
        chart.performTouchInput {
            down(Offset(right - 2, centerY))
            advanceEventTime(800)
            moveTo(Offset(centerX, centerY), 80)
            moveTo(Offset(1f, centerY), 80)
            up()
        }
        assertEquals(0f, selected(), 0f)
        chart.performTouchInput {
            down(Offset(1f, centerY))
            advanceEventTime(800)
            moveTo(Offset(right - 2, centerY), 80)
            up()
        }
        assertEquals(7f, selected(), 0f)
        chart.performTouchInput { swipe(Offset(centerX, height * 0.8f), Offset(centerX, height * 0.2f), 260) }
        compose.runOnIdle { assertTrue(scrollPosition() > 0) }
        assertEquals(7f, selected(), 0f)
    }

    @Test fun denseChartLocatesTheOriginalPeakAndAllowsClearingIt() {
        val buckets = List(3653) { index ->
            Bucket(index.toLong(), index + 1L, "时段$index", if (index == 3182) 120_000L else 60_000L, true, true)
        }
        compose.setContent {
            HindsightTheme(dark = false) {
                Column(Modifier.width(260.dp)) { UsageChart(buckets) }
            }
        }
        compose.onNodeWithText("定位峰值 ›").performClick()
        val chart = compose.onNode(hasContentDescription("柱状图", substring = true))
        assertEquals(3182f, chart.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, 0f)
        compose.onNodeWithText("时段3182 · 2分钟").performClick()
        compose.onNodeWithText("定位峰值 ›").assertExists()
    }

    @Test fun comparisonSelectionIdentifiesBothDatesAndClearsOnSecondTap() {
        val current = Bucket(10, 20, "12/9", 60_000L, true, true)
        val prior = current.copy(start = 0, end = 10, label = "12/2", millis = 120_000L)
        compose.setContent {
            HindsightTheme(dark = false) {
                Column(Modifier.width(260.dp)) { UsageChart(listOf(current), listOf(prior)) }
            }
        }
        val chart = compose.onNode(hasContentDescription("柱状图", substring = true))
        fun description() = chart.fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        val initial = description()
        chart.performTouchInput { down(center); up() }
        assertTrue("12/9" in description() && "12/2" in description())
        compose.onNodeWithText("12/9").assertExists()
        compose.onNodeWithText("12/2").assertExists()
        chart.performTouchInput { down(center); up() }
        assertEquals(initial, description())
    }

    @Test fun ratioBarRendersProportionalWidths() {
        compose.setContent {
            HindsightTheme(dark = false) {
                Column {
                    listOf(0f, 0.25f, 1f).forEachIndexed { index, fraction ->
                        RatioBar(
                            progress = fraction,
                            color = Color.Red,
                            modifier = Modifier.width(100.dp).testTag("ratio-$index"),
                            height = 12.dp
                        )
                    }
                }
            }
        }
        listOf(0f, 0.25f, 1f).forEachIndexed { index, fraction ->
            val pixels = compose.onNodeWithTag("ratio-$index").captureToImage().toPixelMap()
            val filledPixels = (0 until pixels.width).count { column ->
                val pixel = pixels[column, pixels.height / 2]
                pixel.red > 0.9f && pixel.green < 0.1f && pixel.blue < 0.1f
            }
            assertEquals(fraction, filledPixels.toFloat() / pixels.width, 0.025f)
        }
    }

    @Test fun zeroUsageAndMissingRecordsAreDistinct() {
        compose.setContent {
            HindsightTheme(dark = false) {
                Column {
                    BigTimeValue(0L)
                    BigTimeValue(0L, available = false)
                    HindsightChip("周对比", selected = true, onClick = {})
                }
            }
        }
        compose.onNodeWithText("0").assertExists()
        compose.onNodeWithText("分").assertExists()
        compose.onNodeWithText("未记录").assertExists()
        compose.onNodeWithText("周对比").assertIsSelected()
    }
}
