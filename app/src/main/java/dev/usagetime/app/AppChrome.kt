package dev.usagetime.app

import android.animation.ValueAnimator
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.indication
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.usagetime.core.Period
import dev.usagetime.core.UsageReport
import dev.usagetime.core.durationText
import kotlin.math.abs

private val quickPeriods = listOf(Period.TODAY, Period.DAYS7, Period.DAYS30)

@Composable
internal fun HindsightToolbar(
    model: UsageModel,
    showCalendar: Boolean,
    decorated: Boolean,
    onCalendar: () -> Unit,
    onRefresh: () -> Unit,
    titleOverride: String? = null,
    onBack: (() -> Unit)? = null
) {
    val colors = hindsightColors()
    val selection = model.selection
    val page = selection.page
    var expanded by remember(page, selection.detail) { mutableStateOf(false) }
    val title = titleOverride ?: when {
        selection.detail -> selection.app?.let(model::label) ?: "应用详情"
        selection.destination.analysis -> "分析"
        selection.destination == Destination.Overview -> "用时记"
        else -> selection.destination.title
    }
    Row(
        Modifier.fillMaxWidth().background(colors.canvas).heightIn(min = 52.dp)
            .padding(start = if (onBack != null) 4.dp else 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) {
                val description = when {
                    !selection.detail -> "返回上一级"
                    model.detailOrigin == Destination.Apps -> "返回应用列表"
                    else -> "返回${model.detailOrigin.title}"
                }
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, description,
                    tint = colors.textRegular)
            }
        } else if (page == 0) {
            BrandMark(28.dp, decorated = decorated)
        }
        Column(if (showCalendar) Modifier.widthIn(max = 84.dp) else Modifier.weight(1f)) {
            Text(
                title, fontSize = if (page == 0 || selection.detail) 16.sp else 18.sp,
                color = colors.textStrong, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.SemiBold
            )
            if (selection.detail || (model.demo && page != 5)) {
                Text(if (selection.detail) "应用详情" else "示例数据",
                    style = MaterialTheme.typography.labelSmall, color = colors.textFaint, maxLines = 1)
            }
        }
        if (showCalendar) {
            val current = model.selection.period
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()).selectableGroup(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                UnderlineTabs(quickPeriods.map(UsagePresentation::periodShortLabel), quickPeriods.indexOf(current),
                    { model.period(quickPeriods[it]) })
            }
            Box {
                IconButton(onClick = { expanded = true }) {
                    Text(if (current in quickPeriods) "更多⌄" else UsagePresentation.periodShortLabel(current),
                        Modifier.semantics { contentDescription = "更多周期与操作" },
                        style = MaterialTheme.typography.labelMedium, color = colors.accentDeep, maxLines = 1)
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false },
                    modifier = Modifier.widthIn(min = 172.dp), shape = HindsightShapes.large,
                    containerColor = colors.cardElevated, border = BorderStroke(1.dp, colors.border)) {
                    Period.entries.filter { it != Period.CUSTOM }.forEach { period ->
                        DropdownMenuItem(
                            text = {
                                Text(period.label, color = if (current == period) colors.accentDeep else colors.textStrong)
                            },
                            trailingIcon = if (current == period) {
                                { Icon(Icons.Outlined.Check, "当前周期", Modifier.size(16.dp), tint = colors.accentDeep) }
                            } else null,
                            onClick = { expanded = false; model.period(period) }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("选择自定义日期") },
                        leadingIcon = { Icon(AppIcons.CalendarMonth, null) },
                        onClick = { expanded = false; onCalendar() }
                    )
                    HorizontalDivider(color = colors.borderSubtle)
                    DropdownMenuItem(
                        text = { Text("立即同步记录") }, enabled = !model.busy,
                        leadingIcon = { Icon(Icons.Outlined.Refresh, null) },
                        onClick = { expanded = false; onRefresh() }
                    )
                }
            }
        } else {
            IconButton(onClick = onRefresh, enabled = !model.busy) {
                if (model.busy && decorated) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.accent)
                else Icon(Icons.Outlined.Refresh, "立即同步记录", tint = colors.textRegular)
            }
        }
    }
}

private val bottomIconTop = 6.dp
private val bottomIconHeight = 30.dp
private val bottomPillWidth = 54.dp
private val bottomSlotMargin = 3.dp

internal val LocalPageBottomPadding = compositionLocalOf { 16.dp }

@Composable
internal fun HindsightBottomNavigation(
    labels: List<String>,
    icons: List<ImageVector>,
    selected: Int,
    decorated: Boolean,
    onNavigate: (Int) -> Unit
) {
    val c = hindsightColors()
    Column(Modifier.fillMaxWidth().background(c.card)
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))) {
        HorizontalDivider(color = c.borderSubtle)
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                val animate = ValueAnimator.areAnimatorsEnabled()
                val motion = if (animate && selected in labels.indices) key(labels) {
                    updateTransition(selected, label = "Bottom navigation")
                } else null
                val head = motion?.animateFloat(
                    transitionSpec = { spring(stiffness = 1450f, visibilityThreshold = 0.003f) },
                    label = "Leading edge"
                ) { it.toFloat() }
                val tail = motion?.animateFloat(
                    transitionSpec = { spring(stiffness = 820f, visibilityThreshold = 0.003f) },
                    label = "Trailing edge"
                ) { it.toFloat() }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = if (labels.size <= 5) 4.dp else 0.dp)
                        .selectableGroup().drawBehind {
                        if (selected !in labels.indices) return@drawBehind
                        val slot = size.width / labels.size
                        val position = head?.value ?: selected.toFloat()
                        val maxStretch = 10.dp.toPx()
                        val stretch = ((position - (tail?.value ?: position)) * slot).coerceIn(-maxStretch, maxStretch)
                        val center = (position + 0.5f) * slot - stretch / 2
                        val x = if (layoutDirection == LayoutDirection.Rtl) size.width - center else center
                        val width = minOf(bottomPillWidth.toPx(), (slot - 2 * bottomSlotMargin.toPx()).coerceAtLeast(0f))
                        val height = bottomIconHeight.toPx()
                        drawRoundRect(
                            color = c.accentSoft,
                            topLeft = Offset(x - (width + abs(stretch)) / 2, bottomIconTop.toPx()),
                            size = Size(width + abs(stretch), height),
                            cornerRadius = CornerRadius(height / 2)
                        )
                    }
                ) {
                    labels.forEachIndexed { index, label ->
                        val followsIndicator = index == selected || index == motion?.currentState
                        BottomNavigationTab(label, icons[index], index, selected == index, if (followsIndicator) head else null,
                            modifier = Modifier.weight(1f), onClick = { onNavigate(index) })
                    }
                }
        }
    }
}

@Composable
private fun BottomNavigationTab(
    label: String, icon: ImageVector, index: Int, active: Boolean,
    position: State<Float>?, modifier: Modifier, onClick: () -> Unit
) {
    val c = hindsightColors()
    val interactions = remember { MutableInteractionSource() }
    val target = if (active) 1f else 0f
    fun emphasis(): Float {
        if (position == null) return target
        return (1f - abs(position.value - index)).coerceIn(0f, 1f)
    }
    Column(
        modifier.selectable(
            selected = active, role = Role.Tab, interactionSource = interactions,
            indication = null, onClick = onClick
        ).heightIn(min = 64.dp).padding(top = bottomIconTop, bottom = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.padding(horizontal = bottomSlotMargin).width(bottomPillWidth).height(bottomIconHeight)
                .clip(CircleShape).indication(interactions, ripple(bounded = false, color = c.accent)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = rememberVectorPainter(icon), contentDescription = null,
                tint = { lerp(c.textMuted, c.accent, emphasis()) },
                modifier = Modifier.size(21.dp).graphicsLayer {
                    scaleX = 1f + 0.08f * emphasis()
                    scaleY = scaleX
                }
            )
        }
        Spacer(Modifier.height(3.dp))
        Text(
            label, color = if (active) c.accent else c.textMuted, maxLines = 1,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
        )
    }
}

@Composable
internal fun HindsightNavigationRail(
    labels: List<String>,
    icons: List<ImageVector>,
    selected: Int,
    decorated: Boolean,
    onNavigate: (Int) -> Unit
) {
    val c = hindsightColors()
    Surface(
        modifier = Modifier
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))
            .padding(14.dp)
            .width(92.dp)
            .fillMaxHeight(),
        shape = HindsightShapes.large,
        color = c.nav,
        border = BorderStroke(1.dp, c.border)
    ) {
        NavigationRail(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            windowInsets = WindowInsets(0, 0, 0, 0),
            containerColor = Color.Transparent,
            header = {
                Box(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 8.dp), contentAlignment = Alignment.Center) {
                    BrandMark(38.dp, decorated = decorated)
                }
            }
        ) {
            Spacer(Modifier.height(8.dp))
            labels.forEachIndexed { index, label ->
                val active = selected == index
                NavigationRailItem(
                    selected = active,
                    onClick = { onNavigate(index) },
                    icon = { Icon(icons[index], null, modifier = Modifier.size(20.dp)) },
                    label = {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                        )
                    },
                    colors = NavigationRailItemDefaults.colors(
                        selectedIconColor = c.accent,
                        selectedTextColor = c.accent,
                        unselectedIconColor = c.textMuted,
                        unselectedTextColor = c.textMuted,
                        indicatorColor = c.accentSoft
                    )
                )
            }
        }
    }
}

@Composable
internal fun ErrorBanner(error: String, onRetry: () -> Unit) {
    val c = hindsightColors()
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp),
        shape = HindsightShapes.large,
        color = c.danger.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, c.danger.copy(alpha = 0.16f))
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Info, null, tint = c.danger, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text(error, style = MaterialTheme.typography.bodySmall, color = c.textStrong)
                Text("已保存的记录会继续尝试读取。", style = MaterialTheme.typography.labelSmall, color = c.textMuted)
            }
            TextButton(onClick = onRetry) { Text("重试", color = c.danger) }
        }
    }
}

@Composable
internal fun PermissionScreen(model: UsageModel, onGrant: () -> Unit) {
    val c = hindsightColors()
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = LocalPageBottomPadding.current),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        HindsightCard(
            contentPadding = 24.dp
        ) {
            Text(
                "开始记录你的用时",
                style = MaterialTheme.typography.headlineLarge,
                color = c.textStrong
            )
            Spacer(Modifier.height(9.dp))
            Text(
                "请在系统页面找到“用时记”，开启使用情况访问权限。",
                style = MaterialTheme.typography.bodyLarge,
                color = c.textRegular
            )
        }
        Button(
            onClick = onGrant,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            shape = HindsightShapes.large
        ) {
            Text("前往授权", fontWeight = FontWeight.SemiBold)
        }
        OutlinedButton(
            onClick = { model.useDemo(true) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            shape = HindsightShapes.large,
            border = BorderStroke(1.dp, c.accent.copy(alpha = 0.28f)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = c.accent)
        ) {
            Text("先体验示例数据", fontWeight = FontWeight.SemiBold)
        }
        Text(
            "授权后会导入系统仍保留的近期记录，并持续保存到本机。更早的记录无法凭空恢复，图表会明确留空。",
            style = MaterialTheme.typography.bodySmall,
            color = c.textMuted
        )
        Text(
            "无需账号 · 默认本机保存 · 云端同步自愿开启",
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            color = c.textMuted,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
internal fun QualityStatus(report: UsageReport, label: String = "数据可信状态") {
    var showHelp by remember(label) { mutableStateOf(false) }
    val c = hindsightColors()
    report.quality?.let { quality ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(
                label,
                if (quality.unknown > 0 || !report.fullyCovered) c.warning else c.success
            )
            Spacer(Modifier.width(5.dp))
            IconButton(
                onClick = { showHelp = true },
                modifier = Modifier.size(48.dp).semantics { contentDescription = "查看${label}说明" }
            ) {
                Icon(Icons.Outlined.Info, null, tint = c.textFaint, modifier = Modifier.size(14.dp))
            }
        }
        Text(
            "精确记录 ${durationText(quality.confirmed)} · 估算 ${durationText(quality.inferred)}",
            style = MaterialTheme.typography.labelSmall,
            color = c.textMuted
        )
        Text(
            "无法归属 ${durationText(quality.unknown)} · 进行中 ${durationText(quality.provisional)}",
            style = MaterialTheme.typography.labelSmall,
            color = c.textFaint
        )
    }
    if (showHelp) {
        AlertDialog(
            onDismissRequest = { showHelp = false },
            title = { Text("$label 说明") },
            text = {
                Column(
                    Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("精确记录：有足够证据，可直接计入累计的时长。")
                    Text("估算：根据应用的前后台记录估算，但尚未证明为实际使用的时长。")
                    Text("无法归属：记录不完整，暂时无法归属到具体应用的时长。")
                    Text("进行中：当前周期尚未结算的区间，不计入累计。")
                    Text("估算可能与无法归属区间重叠，不能相加；估算可能与实际用时有差异。", color = c.textMuted)
                }
            },
            confirmButton = { TextButton(onClick = { showHelp = false }) { Text("知道了") } }
        )
    }
}

@Composable
internal fun DiagnosticDialog(text: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("采集诊断（仅本机）") },
        text = {
            Text(
                text,
                Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                style = MaterialTheme.typography.bodySmall
            )
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}
