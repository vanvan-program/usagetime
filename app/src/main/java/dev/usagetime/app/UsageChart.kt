package dev.usagetime.app

import android.graphics.Paint
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.usagetime.core.Bucket
import dev.usagetime.core.Dates
import dev.usagetime.core.Grain
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import dev.usagetime.core.durationText
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val DETAILED_BUCKET_LIMIT = 32

private object ChartInsets {
    val right = 12.dp
}

internal data class ChartTick(val center: Float, val label: String, val halfWidth: Float)

internal fun chartTicks(
    count: Int, active: Int, activeRight: Int, width: Float, gap: Float,
    center: (Int) -> Float, label: (Int) -> String, measure: (String) -> Float
): List<ChartTick> {
    if (count <= 0 || width <= 0f) return emptyList()
    val last = count - 1
    val current = listOf(active, activeRight).filter { it in 0..last }
    val indices = if (count <= 7) (0..last).toList() else listOf(0, count / 3, count * 2 / 3, last)
    val candidates = (current + listOf(0, last) + indices).distinct().mapNotNull { index ->
        val text = if (index in current) "进行中" else label(index)
        val half = measure(text) / 2f
        if (text.isEmpty() || half * 2f > width) null
        else index to ChartTick(center(index).coerceIn(half, width - half), text, half)
    }
    fun overlaps(first: ChartTick, second: ChartTick) =
        kotlin.math.abs(first.center - second.center) < first.halfWidth + second.halfWidth + gap
    val ordered = candidates.map { it.second }.sortedBy { it.center }
    if (ordered.zipWithNext().none { (first, second) -> overlaps(first, second) }) return ordered
    val chosen = mutableListOf<ChartTick>()
    for ((index, tick) in candidates) {
        if (count in 5..7 && index != last && index % 2 != 0 && index !in current) continue
        if (chosen.none { overlaps(it, tick) }) chosen.add(tick)
    }
    return chosen.sortedBy { it.center }
}

internal data class ChartScale(val stepMinutes: Long, val intervals: Int) {
    val topMillis get() = stepMinutes * intervals * 60_000.0
    fun label(tick: Int): String = when {
        tick == 0 -> "0"
        stepMinutes % 60L == 0L -> "${tick * stepMinutes / 60}时"
        else -> "${tick * stepMinutes}分"
    }
}

internal data class ChartSeriesStats(val maximum: Long, val peakIndex: Int, val activeIndex: Int)

internal fun chartSeriesStats(buckets: List<Bucket>, now: Long?, currentStart: Long?): ChartSeriesStats {
    var maximum = 0L
    var peakIndex = -1
    var peakMillis = 0L
    var activeIndex = -1
    buckets.forEachIndexed { index, bucket ->
        maximum = max(maximum, bucket.millis)
        if (now != null && bucket.start >= now) return@forEachIndexed
        if (currentStart != null && bucket.start >= currentStart) activeIndex = index
        if (bucket.available && bucket.millis > peakMillis) {
            peakIndex = index
            peakMillis = bucket.millis
        }
    }
    return ChartSeriesStats(maximum, peakIndex, activeIndex)
}

internal fun chartScale(peakMillis: Long): ChartScale {
    val minutes = ceil(peakMillis.coerceAtLeast(0L) / 60_000.0)
    val steps = listOf(1L, 2L, 5L, 10L, 15L, 30L, 60L, 120L, 300L, 600L, 1200L, 3000L)
    var step = steps.firstOrNull { it * 4 >= minutes } ?: steps.last()
    while (step * 4 < minutes) step *= 2
    return ChartScale(step, ceil(minutes / step).toInt().coerceIn(2, 4))
}

internal fun currentBucketStart(now: Long, zone: ZoneId, grain: Grain): Long {
    val local = Instant.ofEpochMilli(now).atZone(zone)
    val day = local.toLocalDate()
    return when (grain) {
        Grain.HOUR -> local.truncatedTo(ChronoUnit.HOURS).toInstant().toEpochMilli()
        Grain.DAY -> Dates.midnight(day, zone)
        Grain.WEEK -> Dates.midnight(Dates.week(day), zone)
        Grain.MONTH -> Dates.midnight(day.withDayOfMonth(1), zone)
    }
}

@Composable
fun UsageChart(
    left: List<Bucket>, right: List<Bucket>? = null, line: Boolean = false,
    now: Long? = null, grain: Grain = Grain.DAY, zone: ZoneId = ZoneId.systemDefault(),
    onEmptyAction: (() -> Unit)? = null, leftCaptions:Map<Long,String> = emptyMap(), legend: (@Composable RowScope.() -> Unit)? = null
) {
    val count = max(left.size, right?.size ?: 0)
    if (count == 0) {
        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(AppIcons.QueryStats, null, tint = hindsightColors().textMuted)
            Text("这段时间还没有使用记录", color = hindsightColors().textMuted)
            if (onEmptyAction != null) androidx.compose.material3.TextButton(onClick = onEmptyAction) { Text("立即同步记录") }
        }
        return
    }

    val c = hindsightColors()
    val selection = remember(left, right) { mutableIntStateOf(-1) }
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val currentStart = remember(now, zone, grain) { now?.let { currentBucketStart(it, zone, grain) } }
    fun active(bucket: Bucket) = currentStart != null && now != null &&
        bucket.start >= currentStart && bucket.start < now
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
    val textSize = with(density) { 12.sp.toPx() }
    val paint = remember(c.textMuted, textSize) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c.textMuted.toArgb()
            this.textSize = textSize
            fontFeatureSettings = "tnum"
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
        }
    }

    val primary = remember(left, now, currentStart) { chartSeriesStats(left, now, currentStart) }
    val comparison = remember(right, now, currentStart) { right?.let { chartSeriesStats(it, now, currentStart) } }
    val activeIndex = primary.activeIndex
    val activeRight = comparison?.activeIndex ?: -1
    val scale = remember(primary.maximum, comparison?.maximum) { chartScale(max(primary.maximum, comparison?.maximum ?: 0L)) }
    val maxMs = scale.topMillis
    val leftPadding = remember(scale, paint, density) {
        val widest = (0..scale.intervals).maxOf { paint.measureText(scale.label(it)) }
        with(density) { max(38.dp.toPx(), widest + 8.dp.toPx()) }
    }
    val topPadding = with(density) { max(12.dp.toPx(), textSize * .7f) }
    val bottomPadding = with(density) { max(24.dp.toPx(), textSize + 10.dp.toPx()) }
    val barColor = if (right == null) c.accent.copy(alpha = if (c.dark) .76f else .66f) else c.accent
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
    val peakBucket = left.getOrNull(primary.peakIndex)
    val peak = remember(peakBucket) {
        peakBucket?.let { "${it.label} · ${durationText(it.millis)}" }
    }
    val summary = remember(peak, count, activeIndex, activeRight) {
        val highest = peak?.let { "本期最高 $it。" }.orEmpty()
        val ongoing = if (activeIndex >= 0 || activeRight >= 0) "含进行中的时段。" else ""
        "共 $count 个时段。$highest$ongoing"
    }
    val readings = remember(left, right, now, leftCaptions, currentStart) {
        ChartReadings(left, right, now, leftCaptions, currentStart)
    }

    val gapLegend = remember(left, now) {
        if (count > DETAILED_BUCKET_LIMIT) "" else listOfNotNull(
            "╱ 无记录".takeIf { left.any { !it.available && (now == null || it.start < now) } },
            "○ 尚未发生".takeIf { now != null && left.any { it.start >= now } }
        ).joinToString("　")
    }
    Column {
        ChartReadout(readings, selection, count, leftPadding, peak.takeIf { right == null }, primary.peakIndex)
        Box(
            Modifier
                .fillMaxWidth()
                .height(if (density.fontScale > 1.2f) 180.dp else 116.dp)
                .semantics {
                    val index = selection.intValue
                    val style = if (line) "折线图" else "柱状图"
                    contentDescription = if (index < 0) "$style，$summary 点击或长按后拖动查看用时。"
                    else readings[index].let { "$style。${it.label}，${it.description}。" }
                    progressBarRangeInfo = ProgressBarRangeInfo(
                        index.coerceAtLeast(0).toFloat(),
                        0f..(count - 1).toFloat(),
                        (count - 2).coerceAtLeast(0)
                    )
                    setProgress {
                        selection.intValue = it.roundToInt().coerceIn(0, count - 1)
                        true
                    }
                }
                .pointerInput(selection, count, leftPadding) {
                    detectTapGestures {
                        val tapped = bucketAt(it.x, count, leftPadding)
                        selection.intValue = if (selection.intValue == tapped) -1 else tapped
                    }
                }
                .pointerInput(selection, count, leftPadding) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = {
                            haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                            selection.intValue = bucketAt(it.x, count, leftPadding)
                        }
                    ) { change, _ ->
                        selection.intValue = bucketAt(change.position.x, count, leftPadding)
                    }
                }
        ) {
            Spacer(Modifier.matchParentSize().graphicsLayer()
                .drawWithCache {
                    val leftInset = leftPadding
                    val rightInset = ChartInsets.right.toPx()
                    val topInset = topPadding
                    val bottomInset = bottomPadding
                    val chartWidth = (size.width - leftInset - rightInset).coerceAtLeast(1f)
                    val chartHeight = (size.height - topInset - bottomInset).coerceAtLeast(1f)
                    val baseline = topInset + chartHeight
                    val slot = chartWidth / count

                    fun x(index: Int) = leftInset + slot * (index + 0.5f)
                    fun barHeight(millis: Long) = (millis.toDouble() / maxMs * chartHeight).toFloat()
                    fun pointY(millis: Long) = baseline - barHeight(millis)

                    val gridLines = (0..scale.intervals).map { tick ->
                        (baseline - chartHeight * tick / scale.intervals) to scale.label(tick)
                    }
                    val axisLabels = chartTicks(count, activeIndex, activeRight, size.width, 5.dp.toPx(),
                        ::x, { index -> (left.getOrNull(index) ?: right?.getOrNull(index))?.label.orEmpty() }, paint::measureText)
                    val statusSlots = if (count > DETAILED_BUCKET_LIMIT) emptyList() else left.indices.filter { !left[it].available }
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

                    fun seriesPath(points: List<Bucket>): Path {
                        val path = Path()
                        var started = false
                        points.forEachIndexed { index, bucket ->
                            val recorded = bucket.available && !active(bucket)
                            if (recorded) {
                                val height = pointY(bucket.millis)
                                if (started) path.lineTo(x(index), height) else path.moveTo(x(index), height)
                            }
                            started = recorded
                        }
                        return path
                    }

                    fun barHeights(points: List<Bucket>) = FloatArray(points.size) { index ->
                        val bucket = points[index]
                        if (bucket.available) barHeight(bucket.millis) else 0f
                    }

                    val leftPath = if (line) seriesPath(left) else null
                    val rightPath = if (line) right?.let(::seriesPath) else null
                    val denseBars = !line && reveal == null && right == null && count > chartWidth
                    val leftBars = if (line || denseBars) null else barHeights(left)
                    val rightBars = if (line) null else right?.let(::barHeights)
                    // Subpixel bars share a screen column. Keep its peak, with selection on the original buckets.
                    val denseBarSegments = if (denseBars) {
                        val peaks = LongArray(chartWidth.toInt().coerceAtLeast(1))
                        for (index in left.indices) {
                            val bucket = left[index]
                            if (!bucket.available) continue
                            val column = (slot * (index + 0.5f)).toInt().coerceAtMost(peaks.lastIndex)
                            peaks[column] = max(peaks[column], bucket.millis)
                        }
                        val segments = FloatArray(peaks.count { it > 0L } * 4)
                        var next = 0
                        peaks.forEachIndexed { column, millis ->
                            if (millis > 0L) {
                                val center = leftInset + column + 0.5f
                                segments[next++] = center
                                segments[next++] = baseline - barHeight(millis).coerceAtLeast(minBarHeight)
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

                        for (index in statusSlots) {
                            val center = Offset(x(index), baseline - dotRadius)
                            if (now != null && left[index].start >= now) {
                                drawCircle(c.textFaint, dotRadius * .65f, center, style = dotRingStroke)
                            } else {
                                drawLine(c.textMuted, center + Offset(-dotRadius, dotRadius),
                                    center + Offset(dotRadius, -dotRadius), gridStrokeWidth)
                            }
                        }

                        fun drawSeries(points: List<Bucket>, fullPath: Path, color: Color, dashed: Boolean) {
                            drawPath(
                                fullPath,
                                color,
                                style = if (dashed) dashedLineStroke else solidLineStroke
                            )
                            if (count > DETAILED_BUCKET_LIMIT) return
                            points.forEachIndexed { index, bucket ->
                                if (bucket.available && (!active(bucket) || bucket.millis > 0)) {
                                    val point = Offset(x(index), pointY(bucket.millis))
                                    if (active(bucket)) {
                                        points.getOrNull(index - 1)?.takeIf { it.available }?.let { previous ->
                                            drawLine(color, Offset(x(index - 1), pointY(previous.millis)), point,
                                                strokeWidth = solidLineStroke.width, pathEffect = seriesDash)
                                        }
                                        drawCircle(c.card, dotRadius, point)
                                        drawCircle(color, dotRadius, point, style = dotRingStroke)
                                        return@forEachIndexed
                                    }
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
                                cornerRadius = if (right == null) singleCornerRadius else compareCorner,
                                style = if (index == activeIndex) dashedLineStroke else androidx.compose.ui.graphics.drawscope.Fill
                            )
                        }

                        if (leftPath != null) {
                            clipRect(right = if (progress == 1f) size.width else leftInset + chartWidth * progress) {
                                drawSeries(left, leftPath, c.accent, dashed = false)
                                if (right != null && rightPath != null) {
                                    drawSeries(right, rightPath, c.peach, dashed = true)
                                }
                            }
                        } else if (denseBarSegments != null && denseBarPaint != null) {
                            canvas.drawLines(denseBarSegments, denseBarPaint)
                        } else if (leftBars != null) {
                            for (index in 0 until count) {
                                drawLeftBar(index, leftBars.getOrElse(index) { 0f })
                                val rightHeight = rightBars?.getOrElse(index) { 0f } ?: 0f
                                if (rightHeight > 0f) {
                                    val height = (rightHeight * progress).coerceAtLeast(minBarHeight)
                                    val position = Offset(x(index) + bar * 0.05f, baseline - height)
                                    val dimensions = Size(bar, height)
                                    drawRoundRect(compareOutline, position, dimensions, compareCorner,
                                        style = if (index == activeRight) dashedLineStroke else compareStroke)
                                    if (index != activeRight) drawRoundRect(compareFill, position, dimensions, compareCorner)
                                }
                            }
                        }
                    }
                }
        )
            Spacer(Modifier.matchParentSize().drawWithCache {
                val inset = leftPadding
                val slot = (size.width - inset - ChartInsets.right.toPx()).coerceAtLeast(1f) / count
                val top = topPadding
                val baseline = size.height - bottomPadding
                val barWidth = min(24.dp.toPx(), slot * if (right == null) .58f else .34f)
                val corner = CornerRadius(min(6.dp.toPx(), barWidth / 2))
                onDrawBehind {
                    val index = selection.intValue
                    if (index < 0) return@onDrawBehind
                    val centerX = inset + slot * (index + 0.5f)
                    drawLine(c.textFaint, Offset(centerX, top), Offset(centerX, baseline), pathEffect = gridDash)
                    fun mark(bucket: Bucket?, position: Float, color: Color) {
                        if (bucket == null || (now != null && bucket.start >= now)) return
                        if (!bucket.available) {
                            drawCircle(c.textMuted, 3.dp.toPx(), Offset(position, (baseline + top) / 2), style = dotRingStroke)
                            return
                        }
                        val barHeight = (bucket.millis / maxMs * (baseline - top)).toFloat()
                        if (line || right != null || bucket.millis == 0L) {
                            val point = Offset(position, baseline - barHeight * if (line) 1f else reveal?.value ?: 1f)
                            drawCircle(c.card, 4.5.dp.toPx(), point)
                            drawCircle(color, 3.dp.toPx(), point)
                        } else {
                            val height = (barHeight * (reveal?.value ?: 1f)).coerceAtLeast(1.5.dp.toPx())
                            drawRoundRect(color, Offset(position - barWidth / 2, baseline-height), Size(barWidth,height), corner)
                        }
                    }
                    val shift = if (right == null || line) 0f else barWidth * .55f
                    mark(left.getOrNull(index), centerX - shift, c.accent)
                    if (right != null) mark(right.getOrNull(index), centerX + shift, c.peach)
                }
            })
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (legend != null) legend()
            if (gapLegend.isNotEmpty()) Text(gapLegend, style = MaterialTheme.typography.labelSmall, color = c.textMuted)
        }
    }
}

private fun PointerInputScope.bucketAt(x: Float, count: Int, start: Float): Int {
    val width = (size.width - start - ChartInsets.right.toPx()).coerceAtLeast(1f)
    return (((x - start) / width) * count).toInt().coerceIn(0, count - 1)
}

private fun chartValue(bucket: Bucket?, now: Long?, captions: Map<Long, String> = emptyMap()): String = when {
    bucket != null && now != null && bucket.start >= now -> "尚未发生"
    bucket?.available == true -> durationText(bucket.millis)
    bucket != null -> captions[bucket.start] ?: "未记录"
    else -> "未记录"
}

private class PointReading(val label: String, val current: String, val prior: String?, val priorLabel: String? = null) {
    val description = if (prior == null) current else "统计 $current  ·  对照 ${priorLabel?.plus(" ").orEmpty()}$prior"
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
    private val now: Long?, private val captions: Map<Long, String>, private val currentStart: Long?
) {
    private val recent = object : LinkedHashMap<Int, PointReading>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, PointReading>?) = size > 32
    }

    operator fun get(index: Int): PointReading = recent.getOrPut(index) {
        val a = left.getOrNull(index)
        val b = right?.getOrNull(index)
        fun reading(bucket: Bucket?, labels: Map<Long, String> = emptyMap()): String {
            val current = currentStart != null && now != null && bucket != null && bucket.start >= currentStart && bucket.start < now
            if (!current) return chartValue(bucket, now, labels)
            return if (bucket?.available == true) "进行中 · ${durationText(bucket.millis)}" else "进行中 · 暂无读数"
        }
        PointReading(a?.label.orEmpty(), reading(a, captions), if (right == null) null else reading(b), b?.label)
    }
}

@Composable
private fun ChartReadout(
    readings: ChartReadings, selection: MutableIntState, count: Int, leftPadding: Float, peak: String?, peakIndex: Int
) {
    val colors = hindsightColors()
    Box(Modifier.fillMaxWidth().heightIn(min = 28.dp), contentAlignment = Alignment.CenterStart) {
        if (selection.intValue >= 0) {
            FloatingChartReading(readings, selection, count, leftPadding)
        } else if (peak != null && count > DETAILED_BUCKET_LIMIT) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("定位峰值 ›", Modifier.clickable(role = Role.Button, onClickLabel = "定位峰值 $peak") {
                    selection.intValue = peakIndex
                }.padding(vertical = 5.dp), style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold, color = colors.accentDeep)
                Text("长按拖动查看时段", style = MaterialTheme.typography.labelSmall, color = colors.textMuted)
            }
        } else if (peak != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("峰值", style = MaterialTheme.typography.labelSmall, color = colors.textMuted)
                Text(peak, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                    color = colors.accentDeep, fontWeight = FontWeight.SemiBold)
                if (LocalDensity.current.fontScale <= 1.2f) {
                    Text("点按或长按拖动", style = MaterialTheme.typography.labelSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.textMuted)
                }
            }
        } else {
            Text("点选或长按拖动查看时段", style = MaterialTheme.typography.labelSmall, color = colors.textMuted)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FloatingChartReading(
    readings: ChartReadings, selection: MutableIntState, count: Int, leftPadding: Float
) {
    val index = selection.intValue
    val point = readings[index]
    val colors = hindsightColors()
    val shape = HindsightShapes.small
    Layout(
        modifier = Modifier.fillMaxWidth(),
        content = {
            if (point.prior == null) {
                Text(
                    "${point.label} · ${point.current}",
                    Modifier.clickable(role = Role.Button, onClickLabel = "取消选中") { selection.intValue = -1 }
                        .background(colors.accentSoft, shape).border(1.dp, colors.accent.copy(alpha = .18f), shape)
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
                    ChartReadingDot(colors.accent, point.label, point.current)
                    ChartReadingDot(colors.peach, point.priorLabel.orEmpty(), point.prior)
                }
            }
        }
    ) { children, constraints ->
        val chip = children.single().measure(constraints.copy(minWidth = 0))
        val width = constraints.maxWidth
        val start = leftPadding
        val step = (width - start - ChartInsets.right.toPx()).coerceAtLeast(1f) / count
        val offset = (start + step * (index + .5f) - chip.width / 2f).roundToInt()
        layout(width, chip.height) {
            chip.place(offset.coerceIn(0, (width - chip.width).coerceAtLeast(0)), 0)
        }
    }
}

@Composable
private fun ChartReadingDot(color: Color, date: String, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Spacer(Modifier.size(7.dp).background(color, CircleShape))
        if (date.isNotEmpty()) Text(date, color = hindsightColors().textMuted, style = MaterialTheme.typography.labelMedium)
        Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
            color = hindsightColors().textStrong)
    }
}
