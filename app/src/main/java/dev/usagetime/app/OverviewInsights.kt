package dev.usagetime.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.usagetime.core.*
import dev.usagetime.core.Period
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.ZoneId

internal data class CoverageCell(val flags:Int, val recorded:Boolean, val missing:Boolean, val future:Boolean)
internal data class OverviewTrend(val buckets:List<Bucket>,val captions:Map<Long,String>)
internal data class OverviewInsights(
    val cells:List<CoverageCell> = emptyList(),
    val firstLabel:String = "",
    val lastLabel:String = "",
    val counts:String = "",
    val comparison:OverviewEvidence.Comparison? = null,
    val compareNote:String = "",
    val coverageNote:String = "",
    val comparisonRange:String = "",
    val trend:OverviewTrend? = null
)
internal data class OverviewRequest(val window:Window,val zone:ZoneId,val period:Period,val metric:UsageMetric,
    val legacy:Boolean,val grain:Grain,val demo:Boolean,val confirmed:Boolean,val revision:Long)

internal fun sampleEvidence(
    range: Window, zone: ZoneId, metric: UsageMetric, slices: List<UsageSlice>,
    includeConfirmed: Boolean, coverage: List<Coverage>, keepHourlyGrid: Boolean
): List<EvidencePoint> {
    // The hourly view and same-clock comparison need their original slot boundaries.
    if (keepHourlyGrid) return OverviewEvidence.hours(range, zone, metric, slices, includeConfirmed, coverage)
    val start = maxOf(range.start, minOf(
        coverage.minOfOrNull { it.start } ?: Long.MAX_VALUE,
        slices.minOfOrNull { it.start } ?: Long.MAX_VALUE
    ))
    val end = minOf(range.end, maxOf(
        coverage.maxOfOrNull { it.end } ?: Long.MIN_VALUE,
        slices.maxOfOrNull { it.end } ?: Long.MIN_VALUE
    ))
    if (start >= end) return emptyList()
    return OverviewEvidence.hours(Window(start, end), zone, metric, slices, includeConfirmed, coverage)
}

internal fun makeCoverage(report:UsageReport, points:List<EvidencePoint>, period:Period, zone:ZoneId, clock:Long):OverviewInsights {
    val hourlyFormatter=java.time.format.DateTimeFormatter.ofPattern("HH:mm")
    val buckets=if(period==Period.TODAY)points.map{point->
        val local=java.time.Instant.ofEpochMilli(point.window.start).atZone(zone)
        val label=if(point.hourly)local.format(hourlyFormatter) else "${local.monthValue}/${local.dayOfMonth}"
        Bucket(point.window.start,point.window.end,label,0,false,point.hasRecord)
    }else report.buckets
    if(buckets.isEmpty())return OverviewInsights(coverageNote="这段时间暂无记录")
    val day=Dates.date(clock,zone)
    val futureEnd=when{
        report.window.end!=clock -> clock
        period==Period.TODAY -> Dates.midnight(day.plusDays(1),zone)
        period==Period.WEEK -> Dates.fullWeek(day,zone).end
        period==Period.MONTH -> Dates.fullMonth(day,zone).end
        else -> clock
    }
    val grain=if(period==Period.TODAY)Grain.HOUR else Grain.DAY
    val completeRange=if(futureEnd<=clock)emptyList() else if(grain==Grain.HOUR)OverviewEvidence.hourSlots(Window(report.window.start,futureEnd),zone)
        else Reports.slots(Window(report.window.start,futureEnd),zone,grain)
    val future=completeRange.filter{it.start>=clock}
    var pointIndex=0
    var recorded=0
    val columns=ArrayList<CoverageCell>(buckets.size+future.size)
    val trend=ArrayList<Bucket>(buckets.size+future.size)
    val captions=HashMap<Long,String>()
    for(bucket in buckets){
        var mask=0
        var missing=false
        var hasRecord=false
        var measured=0L
        var seen=0L
        var allZero=true
        var hourly=true
        while(pointIndex<points.size && points[pointIndex].window.end<=bucket.start)pointIndex++
        while(pointIndex<points.size && points[pointIndex].window.start<bucket.end){
            val point=points[pointIndex++]
            if(point.window.start>=bucket.start && point.window.end<=bucket.end){
                mask=mask or point.flags
                missing=missing || point.hasGap
                hasRecord=hasRecord || point.hasRecord
                seen+=point.window.duration
                measured+=point.value?:0L
                allZero=allZero && point.value==0L
                hourly=hourly && point.hourly
            }
        }
        missing=missing || seen<bucket.end-bucket.start
        if(hasRecord)recorded++
        columns+=CoverageCell(mask,hasRecord,missing||!hasRecord,false)
        val exactHours=hourly && seen==bucket.end-bucket.start
        val millis=if(exactHours)measured else bucket.millis
        val available=millis>0 || if(exactHours)allZero && hasRecord && !missing else bucket.available && bucket.complete
        trend+=bucket.copy(millis=millis,available=available)
        if(!available && hasRecord)captions[bucket.start]=when{
            missing -> "记录不完整"
            mask and OverviewEvidence.OPEN!=0 -> "进行中"
            else -> "用时待确认"
        }
    }
    repeat(future.size){columns+=CoverageCell(0,false,false,true)}
    future.forEach{slot->
        val local=java.time.Instant.ofEpochMilli(slot.start).atZone(zone)
        val label=if(grain==Grain.HOUR)local.format(hourlyFormatter) else "${local.monthValue}/${local.dayOfMonth}"
        trend+=Bucket(slot.start,slot.end,label,0,false,false)
    }
    val merged=if(columns.size<=48)columns else columns.chunked((columns.size+47)/48).map{group->
        CoverageCell(group.fold(0){mask,cell->mask or cell.flags},group.any{it.recorded},group.any{it.missing}, group.all{it.future})
    }
    val lastLabel=future.lastOrNull()?.let{slot->
        if(grain==Grain.HOUR)java.time.Instant.ofEpochMilli(slot.start).atZone(zone).toLocalTime().toString()
        else Dates.date(slot.start,zone).let{"${it.monthValue}/${it.dayOfMonth}"}
    }?:buckets.last().label
    val note=if(points.any{!it.hourly})"每日汇总仅标出能确定的缺口，不能定位日内缺失时刻。" else ""
    val readings=if(period==Period.TODAY && points.any{!it.hourly})
        uncheckedOverviewTrend(UsagePresentation.trendBuckets(report,period,clock,zone),clock)
    else OverviewTrend(trend,captions)
    return OverviewInsights(merged,buckets.first().label,lastLabel,"$recorded / ${buckets.size} 段有记录",coverageNote=note,trend=readings)
}

internal fun uncheckedOverviewTrend(buckets:List<Bucket>,clock:Long):OverviewTrend {
    val captions=HashMap<Long,String>()
    val safe=buckets.map{bucket->
        if(bucket.start>=clock || bucket.millis>0 || bucket.complete)return@map bucket
        captions[bucket.start]="记录不完整"
        if(bucket.available)bucket.copy(available=false) else bucket
    }
    return OverviewTrend(safe,captions)
}

@Composable
internal fun rememberOverviewInsights(model:UsageModel, report:UsageReport):OverviewInsights? {
    val selection=model.selection
    val demo=model.demo
    val zone=model.zone
    val confirmed=model.showConfirmed
    val now=model.now
    val revision by model.store.reportRevision.collectAsState()
    val window=report.window
    val inputs=OverviewRequest(window,zone,selection.period,selection.metric,selection.legacy,selection.grain,demo,confirmed,revision)
    val state=remember(model,inputs){mutableStateOf(model.overviewCache.get(inputs))}
    val computing = model.computing
    LaunchedEffect(state, report, computing){
        if(computing || model.display.report !== report || model.overviewCache.get(inputs)!=null)return@LaunchedEffect
        if(selection.legacy){
            state.value=OverviewInsights(coverageNote="旧版记录未保存四类证据",compareNote="旧版记录未分级")
            return@LaunchedEffect
        }
        try{
            withContext(Dispatchers.Default){
                val previous=OverviewEvidence.previous(window,selection.period,zone)
                val records=if(demo)UsageModel.sample(now,zone) else null
                val fixture=records?.intervals?.map{interval->
                    UsageSlice(selection.metric,interval.app,interval.start,interval.end,Evidence.INFERRED,"SYNTHETIC_DEMO",setOf(EvidenceSource.TEST),emptySet())
                }
                suspend fun points(range:Window):List<EvidencePoint>{
                    if(fixture!=null && records!=null)return sampleEvidence(
                        range,zone,selection.metric,fixture,confirmed,records.coverage,
                        keepHourlyGrid=selection.period==Period.TODAY || previous!=null
                    )
                    return model.store.overviewEvidence(range,zone,selection.metric,confirmed,previous!=null)
                }
                val current=points(window)
                val coverage=makeCoverage(report,current,selection.period,zone,now)
                withContext(Dispatchers.Main.immediate){
                    val preliminary=coverage.copy(compareNote=if(previous==null)"未设置相邻对照期" else "正在比较")
                    state.value=preliminary
                    if(previous==null)model.overviewCache.put(inputs,preliminary)
                }
                if(previous!=null){
                    val earlier=points(previous)
                    val result=OverviewEvidence.compare(window,previous,zone,current,earlier)
                    val note=when{
                        result.matched>0 -> ""
                        current.any{!it.hourly} || earlier.any{!it.hourly} -> "历史仅保留每日汇总"
                        else -> "两期暂无重叠观测时段"
                    }
                    val formatter=java.time.format.DateTimeFormatter.ofPattern("M/d HH:mm").withZone(zone)
                    fun rangeLabel(range:Window)=formatter.format(java.time.Instant.ofEpochMilli(range.start))+"–"+formatter.format(java.time.Instant.ofEpochMilli(range.end))
                    val finished=coverage.copy(comparison=result,compareNote=note,comparisonRange="本期 ${rangeLabel(window)}\n上期 ${rangeLabel(previous)}")
                    withContext(Dispatchers.Main.immediate){model.overviewCache.put(inputs,finished);state.value=finished}
                }
            }
        }catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){
            state.value=state.value?.copy(compareNote="暂无可比数据")
                ?:OverviewInsights(coverageNote="暂时无法读取分段证据",compareNote="暂无可比数据")
        }
    }
    return state.value
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun OverviewInsightStrip(insights: OverviewInsights?, dailyAverage: Long?, onDetails: () -> Unit) {
    val colors = hindsightColors()
    val comparison = insights?.comparison?.takeIf { it.matched > 0 }
    if (comparison != null || dailyAverage != null) {
        FlowRow(Modifier.fillMaxWidth().padding(top = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (comparison != null) {
                val delta = comparison.current - comparison.previous
                val change = when {
                    delta > 0 -> "↑ 多用 ${durationText(delta)}"
                    delta < 0 -> "↓ 少用 ${durationText(-delta)}"
                    else -> "持平"
                }
                val tint = colors.changeColor(delta, comparison.previous)
                Text("较上期同期 $change", Modifier.background(tint.copy(alpha = .09f), HindsightShapes.small)
                    .padding(horizontal = 8.dp, vertical = 3.dp), color = tint,
                    style = MaterialTheme.typography.bodySmall)
            }
            if (dailyAverage != null) {
                Text("日均 ${durationText(dailyAverage)}", Modifier.padding(vertical = 3.dp),
                    color = colors.textMuted, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (insights?.cells?.any { !it.future && it.missing } == true) {
        TextButton(onClick = onDetails, contentPadding = PaddingValues(0.dp)) { Text("部分时段无记录 ›", color = colors.warning) }
    }
}

internal fun comparisonExplanation(insights:OverviewInsights):String {
    val comparison=insights.comparison?:return insights.compareNote
    if(comparison.matched==0)return "${insights.comparisonRange}\n${insights.compareNote}，无法计算用时变化。"
    return "${insights.comparisonRange}\n本期 ${durationText(comparison.current)} · 上期 ${durationText(comparison.previous)}\n"+
        "两期在相同当地钟点共同观测到 ${durationText(comparison.sharedMillis)}，涉及 ${comparison.matched} / ${comparison.possible} 个小时段。仅累计这些重叠区间的使用时间。"
}

@Composable
internal fun OverviewCoverage(insights:OverviewInsights?) {
    val colors=hindsightColors()
    val cells=insights?.cells.orEmpty()
    val shape = HindsightShapes.large
    Column(Modifier.fillMaxWidth().background(colors.card, shape).border(1.dp, colors.border, shape)
        .padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("记录覆盖详情", style = MaterialTheme.typography.titleSmall, color = colors.textStrong)
        if(insights==null || cells.isEmpty()){
            Text(insights?.coverageNote?:"正在读取分段证据",style=MaterialTheme.typography.bodySmall,color=colors.textMuted)
        }else{
            val flags=listOf(OverviewEvidence.CONFIRMED,OverviewEvidence.INFERRED,OverviewEvidence.UNKNOWN,OverviewEvidence.OPEN)
            val labels=listOf(UsagePresentation.precise,UsagePresentation.estimated,UsagePresentation.unassigned,UsagePresentation.ongoing)
            val palette=listOf(colors.mint,colors.accent,colors.gold,colors.sky)
            flags.forEachIndexed{index,flag->
                val marked=remember(cells,flag){cells.count{it.flags and flag!=0}}
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text(labels[index],Modifier.width(62.dp),style=MaterialTheme.typography.labelSmall,color=colors.textMuted)
                    Canvas(Modifier.weight(1f).height(9.dp).semantics{contentDescription="${labels[index]}，$marked 个显示分段"}){
                        val width=size.width/cells.size
                        val gap=minOf(2.dp.toPx(),width*.2f)
                        cells.forEachIndexed{cellIndex,cell->
                            val left=cellIndex*width
                            val right=left+width-gap
                            val barWidth=(right-left).coerceAtLeast(0f)
                            if(!cell.future){
                                drawRect(if(cell.flags and flag!=0)palette[index] else colors.fillStrong,Offset(left,0f),Size(barWidth,size.height))
                                if(cell.missing){
                                    val hatchLeft=if(!cell.recorded)left else right-minOf(4.dp.toPx(),barWidth*.25f)
                                    var stripe=hatchLeft-size.height
                                    while(stripe<right){
                                        val start=maxOf(hatchLeft,stripe)
                                        val end=minOf(right,stripe+size.height)
                                        if(end>start) drawLine(colors.textMuted,Offset(start,size.height-(start-stripe)),Offset(end,size.height-(end-stripe)),1.dp.toPx())
                                        stripe+=4.dp.toPx()
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(start=62.dp),horizontalArrangement=Arrangement.SpaceBetween){
                Text(insights.firstLabel,style=MaterialTheme.typography.labelSmall,color=colors.textMuted)
                Text(insights.lastLabel,style=MaterialTheme.typography.labelSmall,color=colors.textMuted)
            }
            Text("整格斜线：无记录　角标：该段有缺口",style=MaterialTheme.typography.labelSmall,color=colors.textMuted)
            if(insights.coverageNote.isNotEmpty())Text(insights.coverageNote,style=MaterialTheme.typography.labelSmall,color=colors.textMuted)
        }
    }
}
