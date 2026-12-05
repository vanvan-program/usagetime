package dev.usagetime.app

import android.animation.ValueAnimator
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import dev.usagetime.app.data.TodayPreview
import dev.usagetime.core.durationText
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
internal fun SavedTodaySummary(preview: TodayPreview, label: String) {
    val time = Instant.ofEpochMilli(preview.at).atZone(ZoneId.systemDefault())
    HindsightCard(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text("今日$label", style = MaterialTheme.typography.labelLarge)
        Text(durationText(preview.total), style = MaterialTheme.typography.headlineLarge)
        Text("上次汇总 ${time.format(DateTimeFormatter.ofPattern("HH:mm"))} · 正在更新",
            style = MaterialTheme.typography.bodySmall, color = hindsightColors().textMuted)
    }
}

@Composable
internal fun ReportLoadingSkeleton() {
    val colors = hindsightColors()
    val sweep = if (ValueAnimator.areAnimatorsEnabled()) {
        rememberInfiniteTransition(label = "读取记录").animateFloat(
            initialValue = 0f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1300, easing = LinearEasing)), label = "加载扫光"
        )
    } else null
    Spacer(Modifier.fillMaxSize().padding(horizontal = 16.dp).clipToBounds().semantics {
        contentDescription = "正在读取记录"
        progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
    }.drawWithCache {
        val unit = 1.dp.toPx()
        val width = size.width / unit
        val base = if (colors.dark) Color(0xFF1E1E25) else Color(0xFFECE9F3)
        val shine = if (colors.dark) Color(0xFF2A2A34) else Color(0xFFF7F5FC)
        val shapes = Path()
        fun block(x: Float, y: Float, w: Float, h: Float, radius: Float = 8f) {
            if (w <= 0 || x + w <= 0 || x >= width) return
            shapes.addRoundRect(RoundRect(x * unit, y * unit, (x + w) * unit, (y + h) * unit,
                CornerRadius(minOf(radius, w / 2f, h / 2f) * unit)))
        }
        block(0f, 18f, minOf(140f, width * .4f), 20f)
        block(width - 72f, 12f, 32f, 32f)
        block(width - 32f, 12f, 32f, 32f)
        block(0f, 68f, 88f, 14f)
        block(0f, 92f, minOf(176f, width * .58f), 44f, 12f)
        block(width - 66f, 68f, 66f, 66f, 33f)
        val pill = minOf(118f, (width - 8f) / 2)
        block(0f, 154f, pill, 30f, 15f)
        block(pill + 8f, 154f, minOf(136f, width - pill - 8f), 30f, 15f)
        block(16f, 218f, 76f, 18f)
        block(width - 120f, 212f, 104f, 30f)
        block(16f, 258f, width - 32f, 148f, 12f)
        block(16f, 452f, 84f, 18f)
        repeat(3) { i ->
            val y = 484f + 50f * i
            block(16f, y, 38f, 38f)
            block(64f, y + 3f, (width - 138f) * .5f, 14f)
            block(64f, y + 24f, (width - 138f) * .7f, 8f)
            block(width - 68f, y + 12f, 52f, 14f)
        }
        val corner = CornerRadius(16f * unit)
        val stroke = Stroke(width = unit)
        val band = minOf(size.width, 200f * unit)
        val brush = Brush.horizontalGradient(listOf(shine.copy(alpha = 0f), shine, shine.copy(alpha = 0f)), 0f, band)
        onDrawBehind {
            fun card(y: Int, h: Int) {
                val top = Offset(unit / 2, y * unit)
                val box = Size((size.width - unit).coerceAtLeast(0f), h * unit)
                drawRoundRect(colors.card, top, box, corner)
                drawRoundRect(colors.border, top, box, corner, style = stroke)
            }
            card(196, 226)
            card(434, 206)
            drawPath(shapes, base)
            if (sweep != null) {
                val left = (size.width + band) * sweep.value - band
                clipPath(shapes) { translate(left = left) { drawRect(brush, size = Size(band, size.height)) } }
            }
        }
    })
}
