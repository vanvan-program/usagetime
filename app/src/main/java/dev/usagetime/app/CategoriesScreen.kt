package dev.usagetime.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.usagetime.core.AppCategory
import dev.usagetime.core.CategoryTotal
import dev.usagetime.core.UsageInsights
import dev.usagetime.core.UsageMetric
import dev.usagetime.core.UsageReport
import dev.usagetime.core.durationText
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlin.math.asin

@Composable
internal fun CategoriesScreen(model: UsageModel, onPickPeriod: () -> Unit) {
    val report = model.display.report
    val assignments = model.categoryAssignments
    val colors = hindsightColors()
    var category by rememberSaveable { mutableStateOf<AppCategory?>(null) }
    val selected = category
    BackHandler(enabled = selected != null) { category = null }
    val apps = remember(report?.apps, assignments, selected) {
        report?.apps.orEmpty().filter { selected != null && UsageInsights.categoryFor(it.app, assignments) == selected }
    }
    val distributionState = androidx.compose.foundation.lazy.rememberLazyListState()
    val detailState = androidx.compose.foundation.lazy.rememberLazyListState()
    LazyColumn(
        state = if (selected == null) distributionState else detailState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = LocalPageBottomPadding.current),
        verticalArrangement = Arrangement.spacedBy(HindsightSpacing.md)
    ) {
        item(key = "date") { DateNavigator(model, onPick = onPickPeriod) }
        if (report != null) {
            if (model.display.legacyAvailable) item(key = "legacy") {
                TextButton(onClick = { model.change { it.copy(legacy = true) } }) { Text("查看旧版记录") }
            }
            if (selected == null) {
                item(key = "distribution") { CategoryDistribution(model, report, assignments) { category = it } }
            } else {
                item(key = "category") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(selected.label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = { category = null }) { Text("返回分类分布") }
                    }
                }
                itemsIndexed(apps, key = { _, app -> app.app }) { index, app ->
                    Box(Modifier.animateItem()) { ReportAppRow(model, report, app, index + 1) }
                }
            }
        } else if (model.loadError == null) {
            item(key = "loading") { ReportLoadingSkeleton() }
        }
    }
}

@Composable
private fun CategoryDistribution(
    model: UsageModel,
    report: UsageReport,
    assignments: Map<String, AppCategory>,
    onCategory: (AppCategory) -> Unit
) {
    val colors = hindsightColors()
    val unknownLabel = remember(report) { report.unavailableTotalLabel() }
    val available = unknownLabel == null
    val totals = remember(report.apps, assignments) { UsageInsights.categories(report.apps, assignments) }
    val missing = remember(totals) {
        AppCategory.entries.filter { category -> totals.none { it.category == category } }
    }
    var showMissing by rememberSaveable(report.window.start, report.window.end) { mutableStateOf(false) }
    val metric = if (model.selection.legacy) "旧版历史" else model.selection.metric.displayLabel
    HindsightCard(contentPadding = 16.dp) {
        HindsightCardTitle("应用累计用时", "$metric · 点击分类查看明细")
        Spacer(Modifier.height(10.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 560.dp) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(24.dp)
                ) {
                    if (report.total > 0) CategoryDonut(totals, report.total, available, Modifier.width(200.dp), centerLabel = unknownLabel)
                    CategoryLegend(totals, report.total, available, onCategory, Modifier.weight(1f))
                }
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (report.total > 0) CategoryDonut(totals, report.total, available, Modifier.widthIn(max = 168.dp).fillMaxWidth(), centerLabel = unknownLabel)
                    Spacer(Modifier.height(12.dp))
                    CategoryLegend(totals, report.total, available, onCategory)
                }
            }
        }
        if (missing.isNotEmpty()) {
            TextButton(onClick = { showMissing = !showMissing }, contentPadding = PaddingValues(0.dp)) {
                Text(if (showMissing) "收起无记录分类" else "另有 ${missing.size} 个分类暂无记录")
            }
            if (showMissing) {
                Text(missing.joinToString("、") { it.label }, style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
            }
        }
        Spacer(Modifier.height(10.dp))
        val basis = if (!model.selection.legacy && model.selection.metric == UsageMetric.VISIBLE) {
            "占比按应用可见时间相加计算，分屏用时可能重叠。"
        } else {
            "占比按所选日期内已归属应用的累计用时计算。"
        }
        Text(basis, style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
    }
}

@Composable
internal fun CategoryDonut(
    totals: List<CategoryTotal>,
    totalMillis: Long,
    available: Boolean,
    modifier: Modifier,
    centerLabel: String? = null
) {
    val colors = hindsightColors()
    val segments = remember(totals) { totals.filter { it.millis > 0 } }
    val summary = remember(totals, totalMillis) {
        totals.joinToString("，") { "${it.category.label} ${UsagePresentation.percentOf(it.millis, totalMillis)}" }
    }
    Box(modifier.aspectRatio(1f).semantics { contentDescription = "用时分布。$summary" }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val diameter = size.minDimension
            val strokeWidth = diameter * 0.094f
            val radius = (diameter - strokeWidth) / 2f
            if (segments.size <= 1 || totalMillis <= 0) {
                val color = segments.firstOrNull()?.let { colors.categoryColor(it.category) } ?: colors.fillStrong
                drawCircle(color, radius = radius, style = Stroke(strokeWidth))
            } else {
                val capDegrees = Math.toDegrees(asin(strokeWidth / (2.0 * radius))).toFloat()
                val inset = Offset(center.x - radius, center.y - radius)
                val arcSize = Size(radius * 2, radius * 2)
                var angle = -90f
                for (segment in segments) {
                    val sweep = (360.0 * segment.millis / totalMillis).toFloat()
                    val gap = minOf(1.6f, sweep * 0.15f)
                    // Rounded caps extend past the arc. Short segments use flat ends to stay visible in proportion.
                    val rounded = sweep > 2 * (gap + capDegrees) + 1f
                    val trim = if (rounded) gap + capDegrees else gap
                    drawArc(
                        color = colors.categoryColor(segment.category),
                        startAngle = angle + trim,
                        sweepAngle = sweep - 2 * trim,
                        useCenter = false,
                        topLeft = inset,
                        size = arcSize,
                        style = Stroke(strokeWidth, cap = if (rounded) StrokeCap.Round else StrokeCap.Butt)
                    )
                    angle += sweep
                }
            }
        }
        Text(
            centerLabel ?: if (available) durationText(totalMillis) else "未记录",
            modifier = Modifier.fillMaxWidth(0.69f),
            textAlign = TextAlign.Center,
            style = if (centerLabel == null) MaterialTheme.typography.titleLarge else MaterialTheme.typography.labelLarge,
            color = if (available) colors.textStrong else colors.textMuted,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun CategoryLegend(
    totals: List<CategoryTotal>,
    totalMillis: Long,
    available: Boolean,
    onCategory: (AppCategory) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = hindsightColors()
    Column(modifier.fillMaxWidth()) {
        totals.forEachIndexed { index, total ->
            if (index > 0) HindsightDivider()
            val color = colors.categoryColor(total.category)
            val fraction = if (totalMillis > 0) (total.millis.toDouble() / totalMillis).toFloat() else 0f
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clickable(onClickLabel = "查看${total.category.label}应用") { onCategory(total.category) }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(Modifier.size(9.dp).background(color, CircleShape))
                        Text(total.category.label, color = colors.textStrong, fontWeight = FontWeight.Medium)
                        if (available) Text(
                            "${total.apps} 个应用",
                            style = MaterialTheme.typography.labelSmall, color = colors.textMuted
                        )
                    }
                    if (available) {
                        RatioBar(fraction, color)
                    }
                }
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.widthIn(min = 74.dp, max = 104.dp)) {
                    Text(
                        if (available) durationText(total.millis) else "—",
                        textAlign = TextAlign.End,
                        style = MaterialTheme.typography.labelLarge, color = colors.textStrong
                    )
                    if (totalMillis > 0) Text(
                        UsagePresentation.percentOf(total.millis, totalMillis),
                        style = MaterialTheme.typography.labelMedium, color = colors.textMuted
                    )
                }
            }
        }
    }
}

@Composable
internal fun CategoryPicker(model: UsageModel, pkg: String) {
    var editing by rememberSaveable(pkg) { mutableStateOf(false) }
    val category = UsageInsights.categoryFor(pkg, model.categoryAssignments)
    TextButton(onClick = { editing = true }, contentPadding = PaddingValues(horizontal = 0.dp)) {
        Text("分类：${category.label} · 修改")
    }
    if (editing) CategoryDialog(model, pkg, onDismiss = { editing = false })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CategoryDialog(model: UsageModel, pkg: String, onDismiss: () -> Unit) {
    val colors = hindsightColors()
    val manual = model.categoryAssignments[pkg]
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.card) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, bottom = 16.dp).selectableGroup()) {
            Text("为${model.label(pkg)}选择分类", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            CategoryOption("默认 · ${AppCategory.defaultFor(pkg).label}", manual == null) {
                model.assignCategory(pkg, null)
                onDismiss()
            }
            HindsightDivider()
            AppCategory.entries.forEach { category ->
                CategoryOption(category.label, selected = manual == category) {
                    model.assignCategory(pkg, category)
                    onDismiss()
                }
            }
        }
    }
}

@Composable
private fun CategoryOption(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, color = hindsightColors().textStrong)
    }
}
