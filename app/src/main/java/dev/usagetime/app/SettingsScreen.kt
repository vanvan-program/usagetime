package dev.usagetime.app

import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.usagetime.app.data.COLLECTION_INTERVAL_MINUTES
import dev.usagetime.app.data.EXIT_DELAY_MINUTES
import dev.usagetime.core.UsageMetric
import java.time.Instant
import java.time.format.DateTimeFormatter

private val LAST_SAVED_FORMATTER = DateTimeFormatter.ofPattern("yyyy.M.d HH:mm")
private val COPY_SHORT_FORMATTER = DateTimeFormatter.ofPattern("M月d日 HH:mm")
private val COPY_SECOND_FORMATTER = DateTimeFormatter.ofPattern("M月d日 HH:mm:ss")

internal enum class SettingsSection(val title: String, val summary: String) {
    Recording("统计与记录", "自动补记、使用情况访问与后台权限"),
    Sync("同步与电脑数据", "配对、同步与电脑用时"),
    Backup("备份与导出", "本机副本、导入备份与导出报表"),
    Widgets("桌面小组件", "选择桌面显示的用时信息"),
    About("关于与更新", "版本信息、检查更新与示例数据"),
    Advanced("高级", "采集诊断与重算历史")
}

@Composable
internal fun SettingsScreen(
    section: SettingsSection?,
    onSection: (SettingsSection) -> Unit,
    model: UsageModel,
    onPermission: () -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onCsv: () -> Unit,
    onDiagnostics: () -> Unit,
    onRebuild: () -> Unit,
    onSafety: () -> Unit,
    onCompressedExport: () -> Unit
) {
    val c = hindsightColors()
    LaunchedEffect(model, model.demo, section) {
        if (section == SettingsSection.Backup && !model.demo) model.updateSafetyInfo()
    }
    val scroll = androidx.compose.runtime.key(section) { rememberScrollState() }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = LocalPageBottomPadding.current)
    ) {
        when (section) {
            null -> {
                SectionLabel("外观")
                HindsightCard(contentPadding = 14.dp) {
                    Text("主题模式", style = MaterialTheme.typography.bodyMedium, color = c.textStrong)
                    Spacer(Modifier.height(8.dp))
                    val themes = listOf("system", "light", "dark")
                    UnderlineTabs(listOf("跟随系统", "浅色", "深色"), themes.indexOf(model.appearance).coerceAtLeast(0),
                        { index -> model.theme(themes[index]) }, Modifier.fillMaxWidth())
                }

                SectionLabel("设置")
                HindsightCard {
                    SettingsSection.entries.forEachIndexed { index, destination ->
                        if (index > 0) HindsightDivider()
                        SettingRow(destination.title, destination.summary, onClick = { onSection(destination) })
                    }
                }
            }
            SettingsSection.Recording -> {
                SectionLabel("记录与统计")
                HindsightCard(contentPadding = 14.dp) {
                    SettingRow(
                        title = "计入精确记录",
                        subtitle = "开启时合计精确记录与估算，关闭时只计估算",
                        modifier = Modifier.toggleable(value = model.showConfirmed, role = Role.Switch, onValueChange = model::showConfirmed),
                        trailing = { Switch(checked = model.showConfirmed, onCheckedChange = null, colors = hindsightSwitchColors()) }
                    )
                    HindsightDivider()
                    SettingRow(
                        title = "自动补记",
                        subtitle = "每 $COLLECTION_INTERVAL_MINUTES 分钟安排一次。离开应用约 $EXIT_DELAY_MINUTES 分钟后、开机解锁和更新后也会尝试补记。系统可能延后执行。",
                        modifier = Modifier.toggleable(value = model.recording, role = Role.Switch, onValueChange = model::enableRecording),
                        trailing = { Switch(checked = model.recording, onCheckedChange = null, colors = hindsightSwitchColors()) }
                    )
                    HindsightDivider()
                    SettingRow(
                        title = "使用情况访问",
                        subtitle = if (model.permitted) "已授权" else "尚未授权",
                        subtitleColor = if (model.permitted) c.success else c.warning,
                        onClick = onPermission
                    )
                    HindsightDivider()
                    BackgroundSettingsRows(model.recording, model.permitted) {
                        model.message = "请在系统设置中打开用时记的应用信息"
                    }
                }
            }
            SettingsSection.Sync -> {
                SectionLabel("电脑数据")
                HindsightCard {
                    SettingRow(
                        title = "显示电脑数据",
                        subtitle = "开启后显示并从云端拉取电脑用时",
                        modifier = Modifier.toggleable(value = model.showDesktopData, role = Role.Switch, onValueChange = model::showDesktopData),
                        trailing = { Switch(checked = model.showDesktopData, onCheckedChange = null, colors = hindsightSwitchColors()) }
                    )
                    if (model.showDesktopData) {
                        HindsightDivider()
                        SettingRow(
                            title = "查看电脑用时",
                            subtitle = "电脑设备独立统计",
                            onClick = { model.navigate(Destination.Desktop) }
                        )
                    }
                }

                if (!model.demo) {
                    SectionLabel("自动同步")
                    PhoneSyncSettingsCard(model.showDesktopData)
                }
            }
            SettingsSection.Advanced -> {
                SectionLabel("采集与维护")
                HindsightCard(contentPadding = 14.dp) {
                    SettingRow(
                        title = "采集诊断",
                        subtitle = "查看事件缺口、时钟和重试记录",
                        onClick = onDiagnostics
                    )
                    HindsightDivider()
                    SettingRow(
                        title = "重算已保存历史",
                        subtitle = "只重算已有事件；保留旧版与导入历史",
                        onClick = onRebuild,
                        enabled = !model.demo
                    )
                    Spacer(Modifier.height(10.dp))
                    model.display.last?.let { last ->
                        Text(
                            "最近保存：${Instant.ofEpochMilli(last).atZone(model.zone).format(LAST_SAVED_FORMATTER)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = c.textFaint
                        )
                    }
                    Text(
                        "${model.zone.id} · 每周从周一开始",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.textFaint
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "后台任务受系统省电调度影响；长时间未补记或权限中断时，部分记录可能无法恢复。",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.textMuted
                    )
                }
            }
            SettingsSection.Backup -> {
                LaunchedEffect(model.demo) { if (!model.demo) model.refreshSystemHistoryCount() }
                SectionLabel("数据管理")
                HindsightCard {
                    SettingRow(
                        title = "数据安全与占用",
                        subtitle = "查看占用、本机安全副本和恢复",
                        onClick = onSafety,
                        enabled = !model.demo
                    )
                    model.safetyInfo?.warning?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = c.danger)
                    }
                    HindsightDivider()
                    SettingRow(
                        title = "导入系统安装前历史",
                        subtitle = if (model.systemHistoryTotalDays > 0)
                            "已导入 ${model.systemHistoryTotalDays} 天 · 再次检查系统保留的按天汇总"
                        else
                            "从系统读取安装前保留的按天汇总，不覆盖已有记录",
                        onClick = model::importSystemHistory,
                        enabled = !model.demo && !model.busy
                    )
                    HindsightDivider()
                    SettingRow(
                        title = "导出完整备份",
                        subtitle = "JSON · 保存已记录历史",
                        onClick = onExport,
                        enabled = !model.demo
                    )
                    HindsightDivider()
                    SettingRow(
                        title = "导出压缩完整备份",
                        subtitle = "JSON.GZ · 适合长期归档",
                        onClick = onCompressedExport,
                        enabled = !model.demo
                    )
                    HindsightDivider()
                    SettingRow(
                        title = "导入备份",
                        subtitle = "JSON / JSON.GZ · 合并历史，保留当前记录",
                        onClick = onImport
                    )
                    HindsightDivider()
                    SettingRow(
                        title = "导出当前报表",
                        subtitle = "CSV · 当前范围的应用时长",
                        onClick = onCsv,
                        enabled = !model.demo
                    )
                }
            }
            SettingsSection.Widgets -> {
                SectionLabel("桌面小组件")
                WidgetSettingsCard()
            }
            SettingsSection.About -> {
                SectionLabel("关于用时记")
                AboutUpdateCard(
                    onEnterDemo = if (!model.demo) { { model.useDemo(true) } } else null,
                    onMessage = { model.message = it }
                )
                if (model.demo) {
                    SectionLabel("示例模式")
                    HindsightCard(contentPadding = 14.dp) {
                        SettingRow("正在体验示例数据", "切换真实记录", onClick = {
                            model.useDemo(false)
                            model.refresh()
                        })
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun hindsightSwitchColors() = SwitchDefaults.colors(
    checkedThumbColor = Color.White,
    checkedTrackColor = hindsightColors().accent,
    uncheckedThumbColor = hindsightColors().textFaint,
    uncheckedTrackColor = hindsightColors().fillStrong,
    uncheckedBorderColor = hindsightColors().border
)

@Composable
internal fun MetricControls(model: UsageModel) {
    val c = hindsightColors()
    val metrics = UsageMetric.entries
    UnderlineTabs(
        labels = remember { metrics.map { it.displayLabel } + "旧版历史" },
        selected = if (model.selection.legacy) metrics.size else metrics.indexOf(model.selection.metric),
        onSelect = { index ->
            val metric = metrics.getOrNull(index)
            model.change { it.copy(metric = metric ?: it.metric, legacy = metric == null) }
        },
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(8.dp))
    Text(
        if (model.selection.legacy) {
            "保留的旧算法记录；不能恢复为确定的双指标。"
        } else if (model.selection.metric == UsageMetric.PRIMARY) {
            "分屏或画中画时，如果无法判断你在用哪个应用，这段时间不计入任何应用。"
        } else {
            "分屏时多个应用的前台显示时长可能重叠。"
        },
        style = MaterialTheme.typography.labelSmall,
        color = c.textMuted
    )
}

@Composable
internal fun StorageSafetyDialog(model: UsageModel, onDismiss: () -> Unit) {
    var action by remember { mutableStateOf<Int?>(null) }
    var selectedTime by remember { mutableStateOf<Long?>(null) }
    val info = model.safetyInfo
    if (info == null) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("数据安全与占用") },
            text = { Text(if (model.safetyInfoLoadFailed) "暂时无法读取存储情况。" else "正在读取存储情况…") },
            confirmButton = {
                if (model.safetyInfoLoadFailed) {
                    TextButton(onClick = model::updateSafetyInfo) { Text("重试") }
                }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
        )
        return
    }
    fun size(bytes: Long) = "%.1f MB".format(bytes / 1048576.0)
    val date = info.latest?.let {
        Instant.ofEpochMilli(it).atZone(model.zone).format(COPY_SHORT_FORMATTER)
    } ?: "尚无"
    if (action != null) {
        val restoreDate = selectedTime?.let {
            Instant.ofEpochMilli(it).atZone(model.zone).format(COPY_SECOND_FORMATTER)
        } ?: date
        val selected = action!!
        AlertDialog(
            onDismissRequest = { action = null },
            title = {
                Text(
                    when (selected) {
                        1 -> "恢复本机安全副本"
                        2 -> "撤销上次恢复"
                        else -> "删除恢复前副本"
                    }
                )
            },
            text = {
                Text(
                    when (selected) {
                        1 -> "将恢复到 $restoreDate 的副本。当前数据库会保留以供撤销，较新的使用事件需要重新补记。"
                        2 -> "将切回上次恢复前的数据，当前数据库也会保留。只有通过校验才会切换。"
                        else -> "将永久删除上次恢复前的副本，之后无法撤销该次恢复。其中可能有当前库没有的较新记录，请先确认已另行保存。当前使用记录和安全副本不会删除。"
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        model.safetyAction(selected, selectedTime)
                        onDismiss()
                    }
                ) { Text("确认") }
            },
            dismissButton = { TextButton(onClick = { action = null }) { Text("取消") } }
        )
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("数据安全与占用") },
            text = {
                Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                    Text("数据库及恢复文件：${size(info.databaseBytes)}")
                    Text("安全副本：${info.snapshots} 份 · ${size(info.snapshotBytes)}")
                    Text("设备可用空间：${size(info.freeBytes)}")
                    Text("最近安全副本：$date")
                    val exported = info.lastExport?.let {
                        Instant.ofEpochMilli(it).atZone(model.zone).format(COPY_SHORT_FORMATTER)
                    } ?: "尚未记录"
                    Text("上次导出完整备份：$exported")
                    Text(
                        "约每 12 小时成功补记后创建校验副本，保留两份，优先保留不同版本；实际执行受系统调度影响。",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                    Text(
                        "本机副本也会随卸载或清除数据而删除。请定期将完整备份导出到应用外。",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                    info.warning?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    TextButton(
                        enabled = !model.busy,
                        onClick = {
                            model.safetyAction(0)
                            onDismiss()
                        }
                    ) { Text("立即创建安全副本") }
                    info.copies.forEachIndexed { index, time ->
                        val copyLabel = Instant.ofEpochMilli(time).atZone(model.zone)
                            .format(COPY_SECOND_FORMATTER)
                        TextButton(
                            enabled = !model.busy && !info.canUndo,
                            onClick = {
                                selectedTime = time
                                action = 1
                            }
                        ) {
                            Text("恢复${if (index == 0) "最新" else "上一份"}副本 · $copyLabel")
                        }
                    }
                    if (info.canUndo) {
                        TextButton(enabled = !model.busy, onClick = { action = 2 }) { Text("撤销上次恢复") }
                        TextButton(enabled = !model.busy, onClick = { action = 3 }) { Text("删除恢复前副本") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
        )
    }
}
