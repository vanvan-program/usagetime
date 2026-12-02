package dev.usagetime.app

import android.graphics.Paint
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.usagetime.core.Bucket
import dev.usagetime.core.durationText
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val DETAILED_BUCKET_LIMIT = 32

private val TOP_HOUR_STEPS = doubleArrayOf(
    0.5, 1.0, 2.0, 4.0, 6.0, 8.0, 12.0, 18.0, 24.0,
    48.0, 96.0, 192.0, 384.0, 768.0, 1536.0
)

@Composable
fun UsageChart(
    left: List<Bucket>, right: List<Bucket>? = null, line: Boolean = false,
    now: Long? = null, leftCaptions:Map<Long,String> = emptyMap(), legend: (@Composable RowScope.() -> Unit)? = null
) {
    val count = max(left.size, right?.size ?: 0)
    if (count == 0) {
        Text(
            "暂无可展示的记录",
            Modifier.padding(vertical = 24.dp),
            color = hindsightColors().textMuted
        )
        return
    }

    val c = hindsightColors()
    val selection = remember(left, right) {
        mutableIntStateOf(
            left.indexOfLast { it.available }.takeIf { it >= 0 }
                ?: right?.indexOfLast { it.available }?.takeIf { it >= 0 }
                ?: left.indexOfLast { now != null && it.start < now }.takeIf { it >= 0 }
                ?: (count - 1)
        )
    }
    val reveal = if (count <= DETAILED_BUCKET_LIMIT) {
        val signature = "${left.firstOrNull()?.start}/${left.lastOrNull()?.end}/${right?.firstOrNull()?.start}/$line"
        var lastDisplayed by rememberSaveable { mutableStateOf(signature) }
        remember { Animatable(1f) }.also { animation ->
            LaunchedEffect(signature) {
                if (lastDisplayed == signature) return@LaunchedEffect
                lastDisplayed = signature
                animation.snapTo(if (line) 0.35f else 0.82f)
                animation.animateTo(1f, tween(170))
            }
        }
    } else null

    val density = LocalDensity.current
    val textSize = with(density) { 11.sp.toPx() }
    val paint = remember(c.textMuted, textSize) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c.textMuted.toArgb()
            this.textSize = textSize
            fontFeatureSettings = "tnum"
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
        }
    }

    val (topHours, maxMs) = remember(left, right) {
        val maxValue = max(left.maxOfOrNull { it.millis } ?: 0L, right?.maxOfOrNull { it.millis } ?: 0L)
        val maxHours = (maxValue / 3_600_000.0 * 1.12).coerceAtLeast(0.5)
        val top = TOP_HOUR_STEPS.firstOrNull { it >= maxHours } ?: (ceil(maxHours / 100) * 100)
        top to (top * 3_600_000)
    }
    val barColor = if (right == null) c.accent.copy(alpha = 0.55f) else c.accent
    val gridDash = remember(density) {
        PathEffect.dashPathEffect(floatArrayOf(with(density) { 2.dp.toPx() }, with(density) { 4.dp.toPx() }))
    }
    val seriesDash = remember(density) {
        PathEffect.dashPathEffect(floatArrayOf(with(density) { 6.dp.toPx() }, with(density) { 5.dp.toPx() }))
    }
    val solidLineStroke = remember(density) {
        Stroke(width = with(density) { 2.5.dp.toPx() }, cap = StrokeCap.Round)
    }
    val dashedLineStroke = remember(density, seriesDash) {
        Stroke(width = with(density) { 2.5.dp.toPx() }, cap = StrokeCap.Round, pathEffect = seriesDash)
    }
    val compareStroke = remember(density) { Stroke(width = with(density) { 1.4.dp.toPx() }) }
    val dotRingStroke = remember(density) { Stroke(with(density) { 1.5.dp.toPx() }) }
    val compareCorner = remember(density) {
        val px = with(density) { 5.dp.toPx() }
        CornerRadius(px, px)
    }
    val labelIndices = remember(count, density.fontScale) {
        if (count <= 7 && density.fontScale <= 1.2f) (0 until count).toList()
        else listOf(0, count / 3, count * 2 / 3, count - 1).distinct()
    }
    val readings = remember(left, right, now, leftCaptions) {
        ChartReadings(left, right, now, leftCaptions)
    }

    Column {
        FloatingChartReading(readings, selection, count)
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(154.dp)
                .semantics {
                    val index = selection.intValue
                    val point = readings[index]
                    val style = if (line) "折线图" else "柱状图"
                    contentDescription = "${style}。${point.label}，${point.description}。点击或滑动查看各时段。"
                    progressBarRangeInfo = ProgressBarRangeInfo(
                        index.toFloat(),
                        0f..(count - 1).toFloat(),
                        (count - 2).coerceAtLeast(0)
                    )
                    setProgress {
                        selection.intValue = it.roundToInt().coerceIn(0, count - 1)
                        true
                    }
                }
                .pointerInput(selection, count) {
                    detectTapGestures { selection.intValue = bucketAt(it.x, count) }
                }
                .pointerInput(selection, count) {
                    detectHorizontalDragGestures(
                        onDragStart = { selection.intValue = bucketAt(it.x, count) }
                    ) { change, _ ->
                        selection.intValue = bucketAt(change.position.x, count)
                    }
                }
        ) {
            Spacer(Modifier.matchParentSize().graphicsLayer()
                .drawWithCache {
                    val leftInset = 42.dp.toPx()
                    val rightInset = 8.dp.toPx()
                    val topInset = 10.dp.toPx()
                    val bottomInset = 27.dp.toPx()
                    val chartWidth = (size.width - leftInset - rightInset).coerceAtLeast(1f)
                    val chartHeight = (size.height - topInset - bottomInset).coerceAtLeast(1f)
                    val baseline = topInset + chartHeight
                    val slot = chartWidth / count

                    fun x(index: Int) = leftInset + slot * (index + 0.5f)
                    fun barHeight(millis: Long) = (millis.toDouble() / maxMs * chartHeight).toFloat()
                    fun pointY(millis: Long, progress: Float) =
                        baseline - barHeight(if (progress == 1f) millis else (millis * progress).toLong())

                    val gridLines = (0..3).map { tick ->
                        val value = topHours * tick / 3
                        val label = when {
                            tick == 0 -> "0"
                            value < 1 -> "${(value * 60).roundToInt()}分"
                            value == value.toLong().toDouble() -> "${value.toLong()}时"
                            else -> "%.1f时".format(java.util.Locale.CHINA, value)
                        }
                        (baseline - chartHeight * tick / 3) to label
                    }
                    val axisLabels = labelIndices.map { index ->
                        x(index) to (left.getOrNull(index) ?: right?.getOrNull(index))?.label.orEmpty()
                    }
                    val gridStrokeWidth = 1.dp.toPx()
                    val labelStartX = 1.dp.toPx()
                    val labelBaselineY = size.height - 5.dp.toPx()
                    val dotRadius = 3.5.dp.toPx()
                    val minBarHeight = 1.5.dp.toPx()
                    val bar = min(24.dp.toPx(), slot * if (right == null) 0.58f else 0.34f)
                    val corner = min(6.dp.toPx(), bar / 2)
                    val singleCornerRadius = CornerRadius(corner, corner)
                    val compareFill = c.peach.copy(alpha = 0.16f)
                    val compareOutline = c.peach.copy(alpha = 0.72f)

                    fun seriesPath(points: List<Bucket>, progress: Float): Path {
                        val path = Path()
                        var started = false
                        points.forEachIndexed { index, bucket ->
                            if (bucket.available) {
                                val y = pointY(bucket.millis, progress)
                                if (started) path.lineTo(x(index), y) else path.moveTo(x(index), y)
                            }
                            started = bucket.available
                        }
                        return path
                    }

                    fun barHeights(points: List<Bucket>) = FloatArray(points.size) { index ->
                        val bucket = points[index]
                        if (bucket.available) barHeight(bucket.millis) else 0f
                    }

                    val leftPath = if (line) seriesPath(left, 1f) else null
                    val rightPath = if (line) right?.let { seriesPath(it, 1f) } else null
                    val leftBars = if (line) null else barHeights(left)
                    val rightBars = if (line) null else right?.let(::barHeights)
                    // Subpixel bars share a screen column. Keep its peak, with selection on the original buckets.
                    val denseBarSegments = if (reveal == null && right == null && leftBars != null && count > chartWidth) {
                        val peaks = FloatArray(chartWidth.toInt().coerceAtLeast(1))
                        leftBars.forEachIndexed { index, height ->
                            val column = (slot * (index + 0.5f)).toInt().coerceAtMost(peaks.lastIndex)
                            peaks[column] = max(peaks[column], height)
                        }
                        val segments = FloatArray(peaks.count { it > 0f } * 4)
                        var next = 0
                        peaks.forEachIndexed { column, height ->
                            if (height > 0f) {
                                val center = leftInset + column + 0.5f
                                segments[next++] = center
                                segments[next++] = baseline - height.coerceAtLeast(minBarHeight)
                                segments[next++] = center
                                segments[next++] = baseline
                            }
                        }
                        segments
                    } else null
                    val denseBarPaint = denseBarSegments?.let {
                        Paint().apply {
                            strokeWidth = 1f
                            color = barColor.toArgb()
                        }
                    }

                    onDrawBehind {
                        val progress = reveal?.value ?: 1f

                        paint.textAlign = Paint.Align.LEFT
                        val canvas = drawContext.canvas.nativeCanvas
                        gridLines.forEach { (at, label) ->
                            drawLine(
                                color = c.borderSubtle,
                                start = Offset(leftInset, at),
                                end = Offset(size.width - rightInset, at),
                                strokeWidth = gridStrokeWidth,
                                pathEffect = gridDash
                            )
                            canvas.drawText(label, labelStartX, at + textSize * 0.35f, paint)
                        }
                        paint.textAlign = Paint.Align.CENTER
                        axisLabels.forEach { (at, label) ->
                            canvas.drawText(label, at, labelBaselineY, paint)
                        }

                        fun drawSeries(points: List<Bucket>, fullPath: Path, color: Color, dashed: Boolean) {
                            drawPath(
                                fullPath,
                                color,
                                style = if (dashed) dashedLineStroke else solidLineStroke
                            )
                            if (count > DETAILED_BUCKET_LIMIT) return
                            points.forEachIndexed { index, bucket ->
                                if (bucket.available) {
                                    val point = Offset(x(index), pointY(bucket.millis, 1f))
                                    drawCircle(if (dashed) c.card else color, dotRadius, point)
                                    if (dashed) drawCircle(color, dotRadius, point, style = dotRingStroke)
                                }
                            }
                        }

                        fun drawLeftBar(index: Int, rawHeight: Float) {
                            if (rawHeight <= 0f) return
                            val center = x(index)
                            val height = (rawHeight * progress).coerceAtLeast(minBarHeight)
                            val inset = if (right == null) bar / 2 else bar * 1.05f
                            drawRoundRect(
                                color = barColor,
                                topLeft = Offset(center - inset, baseline - height),
                                size = Size(bar, height),
                                cornerRadius = if (right == null) singleCornerRadius else compareCorner
                            )
                        }

                        if (leftPath != null) {
                            clipRect(right = if (progress == 1f) size.width else leftInset + chartWidth * progress) {
                                drawSeries(left, leftPath, c.accent, dashed = false)
                                if (right != null && rightPath != null) {
                                    drawSeries(right, rightPath, c.peach, dashed = true)
                                }
                            }
                        } else if (leftBars != null) {
                            if (denseBarSegments != null && denseBarPaint != null) {
                                canvas.drawLines(denseBarSegments, denseBarPaint)
                                return@onDrawBehind
                            }
                            for (index in 0 until count) {
                                drawLeftBar(index, leftBars.getOrElse(index) { 0f })
                                val rightHeight = rightBars?.getOrElse(index) { 0f } ?: 0f
                                if (rightHeight > 0f) {
                                    val height = (rightHeight * progress).coerceAtLeast(minBarHeight)
                                    val position = Offset(x(index) + bar * 0.05f, baseline - height)
                                    val dimensions = Size(bar, height)
                                    drawRoundRect(compareOutline, position, dimensions, compareCorner, style = compareStroke)
                                    drawRoundRect(compareFill, position, dimensions, compareCorner)
                                }
                            }
                        }
                    }
                }
        )
            Spacer(Modifier.matchParentSize().drawWithCache {
                val inset = 42.dp.toPx()
                val slot = (size.width - inset - 8.dp.toPx()).coerceAtLeast(1f) / count
                val top = 10.dp.toPx()
                val baseline = size.height - 27.dp.toPx()
                val barWidth = min(24.dp.toPx(), slot * 0.58f)
                val corner = CornerRadius(min(6.dp.toPx(), barWidth / 2))
                onDrawBehind {
                    val index = selection.intValue
                    val bucket = left.getOrNull(index) ?: right?.getOrNull(index)
                    val centerX = inset + slot * (index + 0.5f)
                    val value = bucket?.takeIf { it.available }?.millis
                    val barHeight = ((value ?: 0L) / maxMs * (baseline - top)).toFloat()
                    val markY = if (value == null) (baseline + top) / 2 else baseline - barHeight
                    drawLine(c.textFaint, Offset(centerX, top), Offset(centerX, baseline), pathEffect = gridDash)
                    if (bucket != null && (now == null || bucket.start < now)) {
                        if (value == null) {
                            drawCircle(c.textMuted, 3.dp.toPx(), Offset(centerX, markY), style = dotRingStroke)
                        } else if (line || right != null || value == 0L) {
                            drawCircle(c.accent, 3.5.dp.toPx(), Offset(centerX, markY))
                        } else {
                            val height = (barHeight * (reveal?.value ?: 1f)).coerceAtLeast(1.5.dp.toPx())
                            drawRoundRect(c.accent, Offset(centerX - barWidth / 2, baseline-height), Size(barWidth,height), corner)
                        }
                    }
                }
            })
        }
        ChartPointControls(selection, count, legend)
    }
}

private fun PointerInputScope.bucketAt(x: Float, count: Int): Int {
    val start = 42.dp.toPx()
    val width = (size.width - start - 8.dp.toPx()).coerceAtLeast(1f)
    return (((x - start) / width) * count).toInt().coerceIn(0, count - 1)
}

private fun chartValue(bucket: Bucket?, now: Long?, captions: Map<Long, String> = emptyMap()): String = when {
    bucket != null && now != null && bucket.start >= now -> "尚未到达"
    bucket?.available == true -> durationText(bucket.millis)
    bucket != null -> captions[bucket.start] ?: "未记录"
    else -> "未记录"
}

private class PointReading(val label: String, val current: String, val prior: String?) {
    val description = if (prior == null) current else "统计 $current  ·  对照 $prior"
}

private fun formatPoint(left: Bucket?, right: Bucket?, comparing: Boolean, now: Long?, captions: Map<Long, String>) =
    PointReading(
        left?.label ?: right?.label.orEmpty(), chartValue(left, now, captions),
        if (comparing) chartValue(right, now) else null
    )

internal fun pointText(left: Bucket?, right: Bucket?, comparing: Boolean, now: Long?, leftCaptions: Map<Long,String> = emptyMap()): Pair<String, String> {
    val point = formatPoint(left, right, comparing, now, leftCaptions)
    return point.label to point.description
}

/** The readout and accessibility node share a bounded cache, populated only for selected buckets. */
private class ChartReadings(
    private val left: List<Bucket>, private val right: List<Bucket>?,
    private val now: Long?, private val captions: Map<Long, String>
) {
    private val recent = object : LinkedHashMap<Int, PointReading>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, PointReading>?) = size > 32
    }

    operator fun get(index: Int): PointReading = recent.getOrPut(index) {
        formatPoint(left.getOrNull(index), right?.getOrNull(index), right != null, now, captions)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FloatingChartReading(
    readings: ChartReadings, selection: MutableIntState, count: Int
) {
    val index = selection.intValue
    val point = readings[index]
    val colors = hindsightColors()
    val shape = RoundedCornerShape(9.dp)
    Layout(
        modifier = Modifier.fillMaxWidth(),
        content = {
            if (point.prior == null) {
                Text(
                    "${point.label} · ${point.current}",
                    Modifier.background(colors.accentSoft, shape).border(1.dp, colors.accent.copy(alpha = .18f), shape)
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.accentDeep
                )
            } else {
                FlowRow(
                    Modifier.background(colors.cardElevated, shape).border(1.dp, colors.border, shape)
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(point.label, color = colors.textMuted, style = MaterialTheme.typography.labelMedium)
                    ChartReadingDot(colors.accent, point.current)
                    ChartReadingDot(colors.peach, point.prior)
                }
            }
        }
    ) { children, constraints ->
        val chip = children.single().measure(constraints.copy(minWidth = 0))
        val width = constraints.maxWidth
        val start = 42.dp.toPx()
        val step = (width - start - 8.dp.toPx()).coerceAtLeast(1f) / count
        val offset = (start + step * (index + .5f) - chip.width / 2f).roundToInt()
        layout(width, chip.height) {
            chip.place(offset.coerceIn(0, (width - chip.width).coerceAtLeast(0)), 0)
        }
    }
}

@Composable
private fun ChartReadingDot(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Spacer(Modifier.size(7.dp).background(color, CircleShape))
        Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
            color = hindsightColors().textStrong)
    }
}

@Composable
private fun ChartPointControls(
    selection: MutableIntState, count: Int, legend: (@Composable RowScope.() -> Unit)?
) {
    val c = hindsightColors()
    val hasPrevious by remember(selection) { derivedStateOf { selection.intValue > 0 } }
    val hasNext by remember(selection, count) { derivedStateOf { selection.intValue < count - 1 } }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (legend != null) legend()
        Spacer(Modifier.weight(1f))
        IconButton(
            onClick = { selection.intValue = (selection.intValue - 1).coerceAtLeast(0) },
            enabled = hasPrevious,
            modifier = Modifier.size(44.dp)
        ) {
            Icon(
                Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                "上一个数据点",
                tint = if (hasPrevious) c.textMuted else c.textFaint.copy(alpha = 0.45f),
                modifier = Modifier.size(18.dp)
            )
        }
        IconButton(
            onClick = { selection.intValue = (selection.intValue + 1).coerceAtMost(count - 1) },
            enabled = hasNext,
            modifier = Modifier.size(44.dp)
        ) {
            Icon(
                Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                "下一个数据点",
                tint = if (hasNext) c.textMuted else c.textFaint.copy(alpha = 0.45f),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
