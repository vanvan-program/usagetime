package dev.usagetime.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.usagetime.core.Dates
import dev.usagetime.core.Period
import dev.usagetime.core.UsageReport
import dev.usagetime.core.durationText
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

private val MONTH_YEAR_FORMATTER = DateTimeFormatter.ofPattern("yyyy年M月")

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun CompareScreen(model: UsageModel, listState: LazyListState) {
    val c = hindsightColors()
    val s = model.selection
    val today = Dates.date(model.now, model.zone)
    var pickingOther by remember(s.monthly) { mutableStateOf<Boolean?>(null) }
    pickingOther?.let { other ->
        ComparisonPeriodPicker(
            initial = if (other) s.compareB else s.compareA,
            monthly = s.monthly,
            label = (if (other) "对照" else "统计") + if (s.monthly) "月" else "周",
            onDismiss = { pickingOther = null },
            onSelect = { date ->
                model.change { if (other) it.copy(compareB = date) else it.copy(compareA = date) }
            },
            today = today
        )
    }
    val r = model.display.report
    val other = model.display.other
    val currentUnavailable = remember(r) { r?.unavailableTotalLabel() }
    val otherUnavailable = remember(other) { other?.unavailableTotalLabel() }
    val changes = remember(r?.apps, other?.apps) {
        UsagePresentation.compareAppDeltas(r?.apps.orEmpty(), other?.apps.orEmpty())
    }
    val baselineByApp = remember(other?.apps) { other?.apps.orEmpty().associate { it.app to it.millis } }
    var menu by remember { mutableStateOf(false) }
    val unit = if (s.monthly) "月" else "周"
    val packages = remember(model.display.all?.apps, r?.apps, model.display.allOther?.apps, other?.apps) {
        ((model.display.all ?: r)?.apps.orEmpty() + (model.display.allOther ?: other)?.apps.orEmpty())
            .map { it.app }
            .distinct()
    }

    if (menu) {
        var search by rememberSaveable { mutableStateOf("") }
        val choices = remember(packages, model.recentCompareApps, search, model.labelRevision) {
            (model.recentCompareApps.filter { it in packages } + packages).distinct().filter {
                model.label(it).contains(search, ignoreCase = true) || it.contains(search, ignoreCase = true)
            }
        }
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { menu = false }, containerColor = c.card) {
            Column(Modifier.fillMaxWidth().padding(horizontal = HindsightSpacing.lg)) {
                Text("选择应用", style = MaterialTheme.typography.titleLarge)
                HindsightSearchField(search, { search = it }, "搜索应用名称或包名")
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    item(key = "all") {
                        SettingRow("全部应用", "比较两个周期的总用时", onClick = { model.selectCompareApp(null); menu = false })
                    }
                    items(choices.size, key = { choices[it] }) { index ->
                        val pkg = choices[index]
                        SettingRow(model.label(pkg), pkg, onClick = { model.selectCompareApp(pkg); menu = false })
                    }
                    if (choices.isEmpty()) item(key = "empty") { EmptyHint("没有找到对应的应用") }
                }
            }
        }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = LocalPageBottomPadding.current),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            HindsightCard(contentPadding = 14.dp) {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    UnderlineTabs(listOf("周对比", "月对比"), if (s.monthly) 1 else 0, { index ->
                        val monthly = index == 1
                        if (monthly != s.monthly) model.change {
                            it.copy(monthly = monthly, compareA = today,
                                compareB = if (monthly) today.minusMonths(1) else today.minusWeeks(1))
                        }
                    })
                    UnderlineTabs(listOf("同期", "完整周期"), if (s.same) 0 else 1, { index ->
                        model.change { it.copy(same = index == 0) }
                    })
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    CompareDateCard(
                        label = "统计$unit",
                        date = s.compareA,
                        month = s.monthly,
                        other = false,
                        zone = model.zone,
                        referenceYear = today.year,
                        modifier = Modifier.weight(1f)
                    ) {
                        pickingOther = false
                    }
                    CompareDateCard(
                        label = "对照$unit",
                        date = s.compareB,
                        month = s.monthly,
                        other = true,
                        zone = model.zone,
                        referenceYear = today.year,
                        modifier = Modifier.weight(1f)
                    ) {
                        pickingOther = true
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(if (s.same) "按已过去的天数与时刻对齐" else "按完整自然周期对比",
                        Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = c.textMuted)
                    Box {
                        OutlinedButton(
                            onClick = { menu = true },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                            border = BorderStroke(1.dp, c.border)
                        ) {
                            Text(
                                s.compareApp?.let(model::label) ?: "全部应用",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 120.dp),
                                style = MaterialTheme.typography.labelMedium
                            )
                            Icon(Icons.Outlined.ArrowDropDown, null, modifier = Modifier.size(17.dp))
                        }
                    }
                }
            }
        }
        if (r != null && other != null) {
            item {
                val diff = r.total - other.total
                val canCompare = currentUnavailable == null && otherUnavailable == null
                val partial = !r.fullyCovered || !other.fullyCovered
                var showQuality by rememberSaveable(r.window.start, other.window.start) { mutableStateOf(false) }
                HindsightCard(contentPadding = 14.dp) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        CompareTotal("统计$unit", currentUnavailable ?: durationText(r.total), c.accentDeep, Modifier.weight(1f))
                        CompareTotal("对照$unit", otherUnavailable ?: durationText(other.total), c.peachDeep, Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(14.dp))
                    HindsightDivider()
                    Spacer(Modifier.height(11.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(UsagePresentation.comparisonHeadline(diff, canCompare, partial), Modifier.weight(1f),
                            style = MaterialTheme.typography.titleSmall, color = c.textStrong)
                        if (canCompare) {
                            val tint = c.changeColor(diff, other.total)
                            val change = UsagePresentation.comparisonDeltaPercent(r.total, other.total, true)
                            HindsightBadge(change.replace("+", "↑ ").replace("-", "↓ "), tint, tint.copy(alpha = 0.12f))
                        }
                    }
                    if (r.quality != null || other.quality != null) {
                        androidx.compose.material3.TextButton(onClick = { showQuality = !showQuality },
                            contentPadding = PaddingValues(0.dp)) {
                            Text(if (showQuality) "收起记录状态" else "查看记录状态")
                        }
                        if (showQuality) {
                            QualityStatus(r, "统计周期")
                            QualityStatus(other, "对照周期")
                        }
                    }
                }
            }
            item {
                HindsightCard(contentPadding = 14.dp) {
                    HindsightCardTitle("周期趋势") {
                        UnderlineTabs(
                            labels = listOf("柱状", "折线"),
                            selected = if (s.line) 1 else 0,
                            onSelect = { index -> model.change { it.copy(line = index == 1) } }
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    val period = if (s.monthly) Period.MONTH else Period.WEEK
                    fun chartBuckets(report: UsageReport, date: LocalDate): List<dev.usagetime.core.Bucket> {
                        val full = if (s.monthly) Dates.fullMonth(date, model.zone) else Dates.fullWeek(date, model.zone)
                        if (s.same || model.now !in full.start until full.end) return report.buckets
                        return UsagePresentation.trendBuckets(report, period, model.now, model.zone)
                    }
                    val left = remember(r, s.compareA, period, s.same, model.now, model.zone) { chartBuckets(r, s.compareA) }
                    val right = remember(other, s.compareB, period, s.same, model.now, model.zone) { chartBuckets(other, s.compareB) }
                    UsageChart(left, right, s.line, now = model.now, zone = model.zone, onEmptyAction = model::refresh) {
                        StatusDot("统计$unit", c.accent)
                        Spacer(Modifier.width(16.dp))
                        StatusDot(if (s.line) "对照$unit · 虚线" else "对照$unit", c.peach)
                    }
                    if (!r.fullyCovered || !other.fullyCovered) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "部分时段记录不完整，差值仅供参考。",
                            style = MaterialTheme.typography.labelSmall,
                            color = c.textMuted
                        )
                    }
                }
            }
            if (currentUnavailable == null && otherUnavailable == null) {
                item {
                    HindsightCard {
                        HindsightCardTitle("哪些应用变了") { Text("按变化幅度", style = MaterialTheme.typography.labelSmall, color = c.textMuted) }
                        Spacer(Modifier.height(8.dp))
                        if (changes.isEmpty()) {
                            EmptyHint("这两个周期还没有已保存的使用记录。")
                        } else {
                            changes.take(14).forEachIndexed { index, (pkg, diff) ->
                                if (index > 0) HindsightDivider()
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable { model.openApp(pkg) }
                                        .heightIn(min = 62.dp)
                                        .padding(vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    AppIconTile(model, pkg, 36.dp)
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            model.label(pkg),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = c.textStrong,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            if (diff > 0) "比对照周期增加" else if (diff < 0) "比对照周期减少" else "与对照周期相同",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = c.textMuted
                                        )
                                    }
                                    Text(
                                        "${if (diff > 0) "+" else if (diff < 0) "−" else ""}${durationText(abs(diff))}",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = c.changeColor(diff, baselineByApp[pkg] ?: 0L),
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else {
            item { EmptyHint("正在读取对比周期的记录…") }
        }
    }
}

@Composable
private fun CompareTotal(label: String, value: String, tint: Color, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = tint)
        Spacer(Modifier.height(4.dp))
        Text(value,
            style = MaterialTheme.typography.headlineMedium, color = hindsightColors().textStrong)
    }
}

@Composable
private fun CompareDateCard(
    label: String,
    date: LocalDate,
    month: Boolean,
    other: Boolean,
    zone: ZoneId,
    referenceYear: Int,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val c = hindsightColors()
    val tint = if (other) c.peachDeep else c.accentDeep
    val soft = if (other) c.peachSoft else c.accentSoft
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 66.dp),
        shape = HindsightShapes.large,
        color = soft,
        border = BorderStroke(1.dp, tint.copy(alpha = 0.18f))
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    label,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    color = tint,
                    fontWeight = FontWeight.SemiBold
                )
                Icon(AppIcons.CalendarMonth, null, tint = tint, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.height(7.dp))
            Text(
                if (month) date.format(MONTH_YEAR_FORMATTER)
                else UsagePresentation.windowLabel(
                    Dates.fullWeek(date, zone),
                    zone,
                    referenceYear
                ),
                style = MaterialTheme.typography.labelLarge,
                color = c.textStrong,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
