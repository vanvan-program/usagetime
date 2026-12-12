package dev.usagetime.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.usagetime.core.AppTotal
import dev.usagetime.core.Bucket
import dev.usagetime.core.Dates
import dev.usagetime.core.Grain
import dev.usagetime.core.Period
import dev.usagetime.core.UsageReport
import dev.usagetime.core.UsageInsights
import dev.usagetime.core.durationText
import java.time.Instant
import java.time.format.DateTimeFormatter

private val AS_OF_TIME_FORMATTER = DateTimeFormatter.ofPattern("M月d日 HH:mm")

private const val RECORDING_STALE_MS = 12 * 60 * 60 * 1_000L

@Composable
private fun recordingNotice(
    model: UsageModel,
    report: UsageReport?,
    onGrant: () -> Unit,
    onDiagnostics: () -> Unit
): RecordingNotice? {
    val display = model.display
    val last = display.last
    val gap = remember(report, display.first, last, model.computing) {
        if (report == null || model.computing || last == null) null
        else UsagePresentation.lastUnavailableRange(report, display.first, minOf(last, report.window.end))
    }
    return when {
        !model.permitted && display.first != null -> RecordingNotice(
            "使用情况访问已关闭",
            "重新授权后可以继续保存用时。",
            "恢复授权",
            onGrant
        )
        !model.recording -> RecordingNotice(
            "自动补记已暂停",
            "开启后继续记录近期用时。",
            "开启自动补记",
            { model.enableRecording(true) }
        )
        last != null && last <= model.now - RECORDING_STALE_MS -> RecordingNotice(
            "补记已超过 12 小时未更新",
            "上次保存于 ${Instant.ofEpochMilli(last).atZone(model.zone).format(AS_OF_TIME_FORMATTER)}。",
            "立即补记",
            model::refresh,
            enabled = !model.busy
        )
        gap != null -> {
            val dateTime = AS_OF_TIME_FORMATTER.withZone(model.zone)
            val range = if (model.selection.period == Period.TODAY) {
                "${dateTime.format(Instant.ofEpochMilli(gap.start))} — ${dateTime.format(Instant.ofEpochMilli(gap.end))}"
            } else {
                UsagePresentation.windowLabel(gap, model.zone, Dates.date(model.now, model.zone).year)
            }
            RecordingNotice("这段时间暂无可用统计", range, "查看采集诊断", onDiagnostics)
        }
        else -> null
    }
}

@Composable
private fun OverviewRecordingNotice(notice: RecordingNotice) {
    val c = hindsightColors()
    val shape = HindsightShapes.large
    Row(
        Modifier.fillMaxWidth().background(c.warning.copy(alpha = .12f), shape)
            .border(1.dp, c.warning.copy(alpha = .28f), shape).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Spacer(Modifier.size(8.dp).background(c.warning, CircleShape))
        Column(Modifier.weight(1f)) {
            Text(notice.title, style = MaterialTheme.typography.labelLarge, color = c.textStrong)
            Text(notice.detail, style = MaterialTheme.typography.bodySmall, color = c.textMuted)
        }
        TextButton(onClick = notice.action, enabled = notice.enabled, contentPadding = PaddingValues(0.dp)) {
            Text(notice.actionLabel, Modifier.background(c.card, CircleShape)
                .border(1.dp, c.warning.copy(alpha = .28f), CircleShape).padding(horizontal = 9.dp, vertical = 5.dp),
                style = MaterialTheme.typography.labelMedium, color = c.warning)
        }
    }
}

private data class RecordingNotice(
    val title: String,
    val detail: String,
    val actionLabel: String,
    val action: () -> Unit,
    val enabled: Boolean = true
)

@Composable
internal fun rememberMatchingApps(
    model: UsageModel, apps: List<AppTotal>, query: String, sortByName: Boolean
): List<AppTotal> {
    if (!sortByName && query.isEmpty()) return apps
    val index = remember(model, apps, model.labelRevision, sortByName) {
        UsagePresentation.SearchableApps(apps, sortByName, model::label)
    }
    return remember(index, query) { index.matching(query) }
}

@Composable
internal fun StatisticsScreen(
    model: UsageModel,
    listState: LazyListState,
    onGrant: () -> Unit,
    onDiagnostics: () -> Unit,
    onPickPeriod: () -> Unit,
    selection: Selection = model.selection,
    data: DisplayData = model.display
) {
    val s = selection
    val r = data.report
    val insights = if (s.destination == Destination.Overview && !s.detail && r != null) rememberOverviewInsights(model, r) else null
    val notice = if (s.destination == Destination.Overview && !model.demo) recordingNotice(model, r, onGrant, onDiagnostics) else null
    val appQuery = if (s.destination == Destination.Apps && !s.detail) model.appQuery else ""
    val apps = if (s.destination == Destination.Apps && !s.detail) {
        rememberMatchingApps(model, r?.apps.orEmpty(), appQuery, s.nameSort)
    } else r?.apps.orEmpty()
    var byDuration by rememberSaveable(s.app) { mutableStateOf(false) }
    val detailBuckets = remember(r?.buckets, s.detail, byDuration) {
        if (s.detail) UsagePresentation.detailBuckets(r?.buckets.orEmpty(), byDuration) else emptyList()
    }
    val peak = remember(r?.buckets, s.detail) {
        if (s.detail) r?.buckets?.asSequence()?.filter { it.available }?.maxOfOrNull { it.millis } else null
    }

    val wideOverview = s.destination == Destination.Overview &&
        LocalWindowInfo.current.containerSize.width >= with(LocalDensity.current) { 840.dp.roundToPx() }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = LocalPageBottomPadding.current),
        verticalArrangement = Arrangement.spacedBy(if (s.destination == Destination.Apps && !s.detail) 0.dp else HindsightSpacing.sm)
    ) {
        if (s.destination == Destination.Overview || s.destination == Destination.Apps) {
            item(key = "date") { DateNavigator(model, selection = s, report = r, onPick = onPickPeriod) }
        }
        notice?.let { item(key = "recording-status") { OverviewRecordingNotice(it) } }

        if (data.legacyAvailable) {
            item(key = "legacy") {
                HindsightCard(contentPadding = 16.dp) {
                    Text(
                        "当前范围有旧版记录，新指标不能直接替代旧算法结果。",
                        style = MaterialTheme.typography.bodySmall,
                        color = hindsightColors().textMuted
                    )
                    TextButton(
                        onClick = { model.change { it.copy(legacy = true) } },
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Text("显示此范围的旧版记录")
                    }
                }
            }
        }

        if (r != null) {
            if (s.destination == Destination.Apps && !s.detail) {
                item(key = "apps-search") { SearchAndSort(model, r, apps.size, s.nameSort) }
                if (apps.isEmpty()) {
                    item(key = "empty-apps") {
                        HindsightCard {
                            Text(if (appQuery.isEmpty()) "本期暂无应用记录" else "没有找到“$appQuery”",
                                color = hindsightColors().textMuted)
                            if (appQuery.isNotEmpty()) TextButton(onClick = { model.updateAppQuery("") }) {
                                Text("清除搜索")
                            }
                        }
                    }
                }
                itemsIndexed(apps, key = { _, app -> app.app }, contentType = { _, _ -> "app" }) { index, app ->
                    GroupedReportRow(first = index == 0, last = index == apps.lastIndex, modifier = Modifier.animateItem()) {
                        ReportAppRow(model, r, app, index + 1)
                    }
                }
            } else if (wideOverview && r.total > 0L) {
                item(key = "overview-columns") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(HindsightSpacing.lg)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(HindsightSpacing.md)) {
                            SummaryCard(model, r, insights, s, data)
                            UsageTrendCard(model, r, insights, s)
                        }
                        Box(Modifier.weight(1f)) { OverviewRanking(model, r, apps) }
                    }
                }
            } else {
                item(key = "summary") {
                    SummaryCard(model, r, insights, s, data)
                }
                if (r.total > 0L || s.detail || r.buckets.any { it.available }) item(key = "trend") { UsageTrendCard(model, r, insights, s) }
            }
            if (s.detail) {
                item(key = "app-stats") {
                    DetailStats(r, data, s.app, peak != null) {
                        model.change {
                            it.copy(
                                page = Destination.Compare.id, app = null, compareApp = s.app,
                                monthly = s.period == Period.MONTH, compareA = s.anchor,
                                compareB = if (s.period == Period.MONTH) s.anchor.minusMonths(1) else s.anchor.minusWeeks(1),
                                detail = false
                            )
                        }
                    }
                }
                item(key = "bucket-heading") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("时长明细", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        if (detailBuckets.size > 1 && peak != null && peak > 0L) {
                            UnderlineTabs(listOf("按时间", "按时长"), if (byDuration) 1 else 0, { byDuration = it == 1 })
                        }
                    }
                }
                itemsIndexed(detailBuckets, key = { _, bucket -> bucket.start }, contentType = { _, _ -> "bucket" }) { _, bucket ->
                    DetailBucketRow(bucket, peak ?: 0L)
                }
            } else if (s.destination == Destination.Overview && !wideOverview && r.total > 0L) {
                item(key = "ranking") {
                    OverviewRanking(model, r, apps)
                }
            }
        } else {
            item(key = "loading") { ReportLoadingSkeleton() }
        }
        if (s.destination == Destination.Overview && !s.detail && model.showDesktopData) {
            item(key = "desktop") { CompactDesktopCard(model) }
        }
    }
}

@Composable
private fun DetailStats(report: UsageReport, data: DisplayData, pkg: String?, available: Boolean, onCompare: () -> Unit) {
    val rank = remember(data.all, pkg) { UsagePresentation.detailRank(data.all?.apps.orEmpty(), pkg) }
    val average = remember(report, data.recordedDays) {
        if (data.recordedDays > 0 && report.unavailableTotalLabel() == null) durationText(report.total / data.recordedDays)
        else "—"
    }
    HindsightCard(contentPadding = 14.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("数据概览", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onCompare, contentPadding = PaddingValues(0.dp)) { Text("对比历史 ›") }
        }
        Spacer(Modifier.height(6.dp))
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            MiniStat("有记录日均", average, Modifier.padding(end = 8.dp))
            MiniStat("用时排名", rank?.let { "第 $it 名" } ?: "—", Modifier.padding(end = 8.dp))
            MiniStat("记录覆盖", if (report.fullyCovered) "已覆盖" else if (available) "部分记录" else "暂无记录")
        }
    }
}

@Composable
private fun DetailBucketRow(bucket: Bucket, peak: Long) {
    val colors = hindsightColors()
    val highest = bucket.available && peak > 0L && bucket.millis == peak
    val value = remember(bucket) { if (bucket.available) durationText(bucket.millis) else "未记录" }
    val nameColor = if (highest) colors.accentDeep else colors.textRegular
    val durationColor = if (highest) colors.accentDeep else colors.textMuted
    val weight = if (highest) FontWeight.SemiBold else FontWeight.Normal
    val barColor = if (highest) colors.accent else colors.accent.copy(alpha = .56f)
    val scale = LocalDensity.current.fontScale
    val width = LocalWindowInfo.current.containerSize.width
    val stacked = width < with(LocalDensity.current) { (350.dp * scale).roundToPx() }
    if (stacked) {
        Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(bucket.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = nameColor)
                Text(value, style = MaterialTheme.typography.labelLarge, color = durationColor, fontWeight = weight)
            }
            Spacer(Modifier.height(6.dp))
            if (bucket.available && peak > 0L) RatioBar(bucket.millis.toFloat() / peak, barColor)
        }
        return
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 36.dp).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(bucket.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = nameColor)
        Box(Modifier.weight(1.35f)) {
            if (bucket.available && peak > 0L) RatioBar(bucket.millis.toFloat() / peak, barColor)
        }
        Text(value, Modifier.weight(1.15f), textAlign = TextAlign.End, style = MaterialTheme.typography.labelLarge,
            fontWeight = weight, color = durationColor)
    }
}

@Composable
private fun OverviewRanking(model: UsageModel, r: UsageReport, apps: List<AppTotal>) {
    HindsightCard(contentPadding = 0.dp) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("常用应用", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { model.navigate(Destination.Apps) }) { Text("全部 ${apps.size} 个 ›") }
        }
        repeat(minOf(apps.size, 5)) { index ->
            if (index > 0) HindsightDivider()
            ReportAppRow(model, r, apps[index], index + 1)
        }
        if (apps.isEmpty()) Text("本期暂无应用记录", Modifier.padding(16.dp),
            style = MaterialTheme.typography.bodySmall, color = hindsightColors().textMuted)
    }
}

@Composable
private fun GroupedReportRow(first: Boolean, last: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    val c = hindsightColors()
    if (!first && !last) {
        Column(modifier.fillMaxWidth().background(c.border).padding(horizontal = 1.dp).background(c.card)) {
            HindsightDivider()
            content()
        }
        return
    }
    val top = if (first) 16.dp else 0.dp
    val bottom = if (last) 16.dp else 0.dp
    val edge = RoundedCornerShape(top, top, bottom, bottom)
    val innerTop = (top - 1.dp).coerceAtLeast(0.dp)
    val innerBottom = (bottom - 1.dp).coerceAtLeast(0.dp)
    Column(modifier.fillMaxWidth().clip(edge).background(c.border)
        .padding(start = 1.dp, end = 1.dp, top = if (first) 1.dp else 0.dp, bottom = if (last) 1.dp else 0.dp)
        .background(c.card, RoundedCornerShape(innerTop, innerTop, innerBottom, innerBottom))) {
        if (!first) HindsightDivider()
        content()
    }
}

@Composable
internal fun ReportAppRow(model: UsageModel, report: UsageReport, app: AppTotal, rank: Int) {
    val c = hindsightColors()
    val assignments = model.categoryAssignments
    val category = remember(app.app, assignments) { UsageInsights.categoryFor(app.app, assignments) }
    val name = model.label(app.app)
    val focus = LocalFocusManager.current
    val interactions = remember { MutableInteractionSource() }
    val pressed = interactions.collectIsPressedAsState()
    val focused = interactions.collectIsFocusedAsState()
    val hovered = interactions.collectIsHoveredAsState()
    var editing by rememberSaveable(app.app) { mutableStateOf(false) }
    if (editing) CategoryDialog(model, app.app) { editing = false }
    Row(
        Modifier.fillMaxWidth().drawBehind {
            if (pressed.value || focused.value) drawRect(c.accentSoft)
            else if (hovered.value) drawRect(c.fill)
        }.combinedClickable(interactionSource = interactions, indication = null, role = androidx.compose.ui.semantics.Role.Button,
            onClickLabel = "打开 $name 详情", onClick = { focus.clearFocus(); model.openApp(app.app) },
            onLongClickLabel = "修改分类", onLongClick = { editing = true })
            .heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(rank.toString(), Modifier.widthIn(min = 16.dp), style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.Center, color = c.textFaint)
        AppIconTile(model, app.app, 38.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                    color = c.textStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(remember(app.millis) { durationText(app.millis) }, Modifier.widthIn(max = 120.dp),
                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                    color = c.textStrong, textAlign = TextAlign.End)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RatioBar(if (report.total > 0L) app.millis.toFloat() / report.total else 0f,
                    c.categoryColor(category), Modifier.weight(1f), height = 5.dp)
                Text(remember(app.millis, report.total, category) {
                    "${UsagePresentation.percentOf(app.millis, report.total)} · ${category.label}"
                },
                    style = MaterialTheme.typography.labelSmall, color = c.textMuted)
            }
        }
    }
}

internal fun overviewZeroLabel(report: UsageReport, insights: OverviewInsights?): String? {
    if (report.total > 0L) return null
    val cells = insights?.cells.orEmpty()
    if (cells.isEmpty()) {
        return if (report.buckets.isNotEmpty() && report.buckets.all { it.complete }) null else "用时待确认"
    }
    if (cells.none { it.recorded }) return "未记录"
    val readings = insights?.trend?.buckets.orEmpty()
    val completeZero = readings.any { it.start < report.window.end } &&
        readings.all { it.start >= report.window.end || it.available } && cells.none { it.missing }
    return if (completeZero) null else "用时待确认"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SummaryCard(model: UsageModel, report: UsageReport, insights: OverviewInsights?, selection: Selection, data: DisplayData) {
    val colors = hindsightColors()
    val overview = selection.destination == Destination.Overview && !selection.detail && !selection.legacy
    val zeroLabel = remember(report, insights, overview, selection.detail) {
        when {
            overview -> overviewZeroLabel(report, insights)
            selection.detail -> report.unavailableTotalLabel()
            else -> null
        }
    }
    val available = if (overview || selection.detail) zeroLabel == null else remember(report.buckets) { report.buckets.any { it.available } }
    var showDetails by rememberSaveable { mutableStateOf(false) }
    val label = if (selection.legacy) "旧版累计（未分级）" else selection.metric.displayLabel
    if (selection.detail) {
        HindsightCard(contentPadding = 14.dp) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.clickable(onClickLabel = "打开数据说明") { showDetails = true }
                    .heightIn(min = 48.dp).padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    AppIconTile(model, selection.app.orEmpty(), 46.dp)
                    Column {
                        Text(zeroLabel ?: durationText(report.total),
                            style = MaterialTheme.typography.headlineMedium, color = colors.textStrong)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val total = data.all?.total ?: 0L
                            Text(if (available && total > 0L) "占总用时 ${UsagePresentation.percentOf(report.total, total)}" else "查看数据说明",
                                style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
                            Spacer(Modifier.width(3.dp))
                            Icon(Icons.Outlined.Info, "查看统计口径", Modifier.size(13.dp), tint = colors.textMuted)
                        }
                    }
                }
                CategoryPicker(model, selection.app.orEmpty())
            }
        }
    } else {
        Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "打开数据说明") { showDetails = true }
                .heightIn(min = 48.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(label, style = MaterialTheme.typography.labelLarge, color = colors.textMuted)
                    Icon(Icons.Outlined.Info, "查看统计口径", Modifier.size(14.dp), tint = colors.textMuted)
                }
                if (report.total == 0L) {
                    Text(if (zeroLabel == null) "本期使用时长为 0分钟" else if (selection.period == Period.TODAY) "今天还没有可统计的使用记录" else "本期还没有可统计的使用记录",
                        style = MaterialTheme.typography.titleMedium)
                data.last?.let { Text("最近保存 " + Instant.ofEpochMilli(it).atZone(model.zone).format(AS_OF_TIME_FORMATTER),
                        style = MaterialTheme.typography.bodySmall, color = colors.textMuted) }
                    TextButton(onClick = model::refresh) { Text("立即同步记录") }
                } else if (zeroLabel != null) {
                    Text(zeroLabel, style = MaterialTheme.typography.headlineLarge, color = colors.textMuted)
                } else if (available && (report.total >= 3_600_000_000L || LocalDensity.current.fontScale > 1.25f)) {
                    Text(durationText(report.total), style = MaterialTheme.typography.headlineLarge, color = colors.textStrong)
                } else {
                    BigTimeValue(report.total, large = true, available = available)
                }
            }
        }
    }
    if (!selection.detail && report.total > 0) {
        OverviewInsightStrip(insights, if (data.recordedDays > 1) report.total / data.recordedDays else null) { showDetails = true }
    }
    if (showDetails) {
        ModalBottomSheet(onDismissRequest = { showDetails = false }, containerColor = colors.card) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("数据说明", style = MaterialTheme.typography.titleLarge)
                MetricControls(model)
                Text(when {
                    selection.legacy -> "使用旧版算法保留的历史用时。"
                    model.showConfirmed -> "本期累计包含精确记录和估算时长。"
                    else -> "本期累计采用估算时长。"
                }, color = colors.textMuted)
                Text("记录范围 · " + UsagePresentation.windowLabel(report.window, model.zone, Dates.date(model.now, model.zone).year))
                Text("有记录 ${data.recordedDays} 天 · ${report.apps.size} 个应用")
                var systemHistoryDays by remember(report.window, model.zone, model.demo) { mutableIntStateOf(0) }
                LaunchedEffect(report.window, model.zone, model.demo) {
                    systemHistoryDays = if (model.demo) 0 else runCatching {
                        model.store.systemHistoryDays(report.window, model.zone)
                    }.getOrDefault(0)
                }
                if (systemHistoryDays > 0) {
                    Text(
                        "含 $systemHistoryDays 天系统安装前按天汇总（估算，不含小时分布）",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted
                    )
                }
                if (available && data.recordedDays > 0) {
                    Text("已记录日均 · " + durationText(report.total / data.recordedDays))
                }
                if (insights != null) OverviewCoverage(insights)
                var expanded by rememberSaveable { mutableStateOf(false) }
                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起说明" else "了解更多") }
                if (expanded) {
                    QualityStatus(report)
                    insights?.let { Text(comparisonExplanation(it), style = MaterialTheme.typography.bodySmall) }
                }
                TextButton(onClick = { showDetails = false }) { Text("完成") }
            }
        }
    }
}

@Composable
private fun UsageTrendCard(model: UsageModel, report: UsageReport, insights: OverviewInsights?, s: Selection) {
    val c = hindsightColors()
    val today = Dates.date(model.now, model.zone)
    HindsightCard(contentPadding = HindsightSpacing.sm) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (s.detail) "单应用趋势" else "使用趋势", Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium, color = c.textStrong)
            UnderlineTabs(
                labels = listOf("柱状", "折线"), selected = if (s.line) 1 else 0,
                onSelect = { index -> model.change { it.copy(line = index == 1) } }
            )
        }
        if (s.period == Period.ALL) {
            Spacer(Modifier.height(9.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                listOf(Grain.DAY, Grain.WEEK, Grain.MONTH).forEach { grain ->
                    HindsightChip(
                        label = grain.label,
                        selected = s.grain == grain,
                        onClick = { model.change { it.copy(grain = grain) } }
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        val overview=s.destination == Destination.Overview && !s.detail && !s.legacy
        val trend = if(overview && insights?.trend!=null)insights.trend else remember(
            report.buckets, report.window, s.period, model.now, model.zone, overview
        ) {
            val buckets=UsagePresentation.trendBuckets(report, s.period, model.now, model.zone)
            if(overview)uncheckedOverviewTrend(buckets,model.now) else OverviewTrend(buckets,emptyMap())
        }
        val grain = when (s.period) {
            Period.TODAY -> Grain.HOUR
            Period.ALL -> s.grain
            Period.CUSTOM -> if (report.window.duration > 90L * 86_400_000) Grain.MONTH else Grain.DAY
            else -> Grain.DAY
        }
        UsageChart(trend.buckets, line = s.line, now = model.now, grain = grain, zone = model.zone,
            onEmptyAction = model::refresh, leftCaptions = trend.captions)
        if (s.anchor < today && s.period != Period.ALL && s.period != Period.CUSTOM) {
            TextButton(
                onClick = { model.change { it.copy(anchor = today) } },
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier.padding(top = 4.dp)
            ) {
                Text("回到当前周期", color = c.accent)
            }
        }
    }
}

@Composable
internal fun DateNavigator(
    model: UsageModel,
    modifier: Modifier = Modifier,
    selection: Selection = model.selection,
    report: UsageReport? = model.display.report,
    onPick: () -> Unit
) {
    val c = hindsightColors()
    val s = selection
    val today = Dates.date(model.now, model.zone)
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Surface(
            onClick = onPick,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = "选择统计周期" },
            shape = HindsightShapes.small,
            color = androidx.compose.ui.graphics.Color.Transparent
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(AppIcons.CalendarMonth, null, Modifier.size(16.dp), tint = c.textMuted)
                Text(
                    report?.let {
                        val containsToday = it.window.end > Dates.midnight(today, model.zone) && it.window.start <= model.now
                        UsagePresentation.windowLabel(it.window, model.zone, today.year, compact = LocalDensity.current.fontScale > 1.15f) +
                            if (containsToday && s.period != Period.TODAY) " · 含今天" else ""
                    } ?: "正在读取",
                    style = MaterialTheme.typography.labelMedium,
                    color = c.textMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        DateNavButton(
            icon = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
            description = "上一周期",
            enabled = s.period != Period.ALL && s.period != Period.CUSTOM,
            onClick = { model.move(-1) }
        )
        DateNavButton(
            icon = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
            description = "下一周期",
            enabled = s.canStepForward(today),
            onClick = { model.move(1) }
        )
    }
}

@Composable
private fun DateNavButton(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val c = hindsightColors()
    Box(
        Modifier
            .size(48.dp)
            .clip(HindsightShapes.medium)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            description,
            tint = if (enabled) c.textMuted else c.textFaint.copy(alpha = 0.45f),
            modifier = Modifier.size(19.dp)
        )
    }
}

@Composable
private fun SearchAndSort(model: UsageModel, report: UsageReport, matchCount: Int, nameSort: Boolean) {
    val colors = hindsightColors()
    val query = model.appQuery
    Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (query.isEmpty()) "${report.apps.size} 个应用" else "找到 $matchCount 个应用",
                        Modifier.alignByBaseline(), style = MaterialTheme.typography.titleSmall, color = colors.textStrong)
                    Text(if (query.isEmpty()) "共 ${durationText(report.total)}" else "共 ${report.apps.size} 个应用",
                        Modifier.alignByBaseline(), style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
                }
                if (matchCount > 0) Text("长按应用可修改分类", style = MaterialTheme.typography.labelSmall,
                    color = colors.textMuted)
            }
            UnderlineTabs(listOf("按时长", "按名称"), if (nameSort) 1 else 0,
                { index -> model.change { it.copy(nameSort = index == 1) } })
        }
        HindsightSearchField(query, model::updateAppQuery, "搜索应用名称或包名")
    }
}
