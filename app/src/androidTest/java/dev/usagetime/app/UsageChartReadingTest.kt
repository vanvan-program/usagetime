package dev.usagetime.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import dev.usagetime.core.Bucket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class UsageChartReadingTest {
    @get:Rule val compose = createComposeRule()

    @Test fun floatingTextAndItsAccessibleLayoutFollowTheSelectedBucket() {
        val buckets = listOf(
            Bucket(0, 1, "第一个时段", 0, true, true),
            Bucket(1, 2, "覆盖状态尚未确定的较长时段名称", 0, false, false)
        )
        compose.setContent {
            HindsightTheme(dark = false) {
                Box(Modifier.width(124.dp)) {
                    UsageChart(buckets, leftCaptions = mapOf(1L to "证据不足"))
                }
            }
        }
        val chart = compose.onNode(hasContentDescription("柱状图", substring = true))
        for (index in listOf(0, 1, 0)) {
            chart.performSemanticsAction(SemanticsActions.SetProgress) { action ->
                assertTrue(action(index.toFloat()))
            }
            val value = if (index == 0) "0分钟" else "证据不足"
            val expected = "${buckets[index].label} · $value"
            val chip = compose.onNodeWithText(expected)
            chip.assertIsDisplayed()
            chip.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                val results = mutableListOf<TextLayoutResult>()
                assertTrue(action(results))
                val layout = results.single()
                assertEquals(expected, layout.layoutInput.text.text)
                if (index == 1) assertTrue(layout.lineCount > 1)
            }
        }
    }
}
