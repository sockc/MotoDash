package com.sockc.motodash

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

@Composable internal fun CorrectionGroupSummary(a:BatteryAnomaly){
    val before=a.jumps.firstOrNull()?.before
    val after=a.jumps.lastOrNull()?.after
    if(after==null)return
    Column(Modifier.fillMaxWidth().testTag("correction-summary"),verticalArrangement=Arrangement.spacedBy(4.dp)){
        Text(a.title,fontSize=15.sp,fontWeight=FontWeight.SemiBold,color=MaterialTheme.colorScheme.tertiary)
        Text(a.context?.state?.label?:"状态未知",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Text((before?.soc?.let{"$it%"}?:"—")+" → ${after.soc}% · "+homeNum(before?.remaining,3)+" → "+homeNum(after.remaining,3)+" Ah",fontSize=14.sp,fontWeight=FontWeight.Medium)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            CorrectionMetric("跳变点变化合计",signed(a.eventDeltaAh),Modifier.weight(1f))
            CorrectionMetric("事件电流积分",signed(a.integratedAh),Modifier.weight(1f))
            CorrectionMetric("疑似修正量",signed(a.correctionAh),Modifier.weight(1f))
        }
        Text("${a.jumps.size} 个原始事件 · "+homeTime(a.start)+" → "+homeTime(a.end)+(if(a.selectedJumps.size!=a.jumps.size)" · 本范围 ${a.selectedJumps.size} 次" else ""),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        a.context?.session?.let{r->Text("关联 "+(if(r.kind==SessionKind.RIDE)"骑行" else "充入")+"会话 · "+homeTime(r.start)+" · "+r.id.takeLast(8),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
        a.jumps.lastOrNull()?.let{j->
            Text("末次原始证据 · "+j.evidence.summary,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            val old=j.before;val z=j.after
            Text("端电压 "+homeNum(old?.voltage,2)+" → "+homeNum(z.voltage,2)+" V · 电流 "+
                homeNum(old?.current,2)+" → "+homeNum(z.current,2)+" A",fontSize=11.sp)
            Text("温度 "+(old?.temp?.toString()?:"—")+" → "+z.temp+" °C · 压差 "+
                (old?.delta?.toString()?:"—")+" → "+z.delta+" mV · 计数净变化 "+signed(j.evidence.counterNet),fontSize=11.sp)
        }
        Text(if(a.kind==BatteryAnomalyKind.CALIBRATION)"电流积分与累计计数相互印证，BMS 剩余容量变化不一致，疑似估算修正；首末容量差可能另含正常充放电。"
        else when(a.classification){
            CorrectionClass.SOC_ONLY->"百分比变化，剩余 Ah 基本不变；不计容量修正量。"
            CorrectionClass.CONSISTENT->"相邻有效积分与容量变化基本相符；不计修正。"
            CorrectionClass.COUNTER_RESET->"累计计数回退或重置，不能用作真实充放电。"
            else->"相邻积分或累计计数证据不足，原因未确认。"
        },fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
private fun signed(n:Double?):String=if(n==null||!n.isFinite())"—" else (if(n>0)"+" else "")+homeNum(n,3)+" Ah"
@Composable private fun CorrectionMetric(title:String,value:String,modifier:Modifier=Modifier){
    Column(modifier){
        Text(title,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value,fontSize=15.sp,fontWeight=FontWeight.SemiBold)
    }
}
@Composable internal fun CorrectionStatsPanel(pack:String?){
    if(pack==null)return
    val c=LocalContext.current
    var period by rememberSaveable(pack){mutableIntStateOf(0)}
    var refresh by remember{mutableIntStateOf(0)}
    var result by remember(pack,period,refresh){mutableStateOf<Result<List<BatteryAnomaly>>?>(null)}
    LaunchedEffect(pack,period,refresh){
        val today=LocalDate.now()
        val days=listOf(1L,7L,30L)[period.coerceIn(0,2)]
        val window=HistoryWindow.dates(today.minusDays(days-1).toString(),today.toString())!!
        result=withContext(Dispatchers.IO){runCatching{BmsArchiveStore.anomalies(c,pack,window)}}
    }
    Card(Modifier.fillMaxWidth().testTag("correction-stats")){
        Column(Modifier.fillMaxWidth().padding(10.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
            Text("容量修正分析",fontWeight=FontWeight.Bold,fontSize=15.sp)
            Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
                listOf("今日","7天","30天").forEachIndexed{i,v->FilterChip(period==i,{period=i},label={Text(v,fontSize=12.sp)})}
                TextButton(onClick={refresh++}){Text("刷新",fontSize=12.sp)}
            }
            val rows=result?.getOrNull()
            if(rows==null)Text(if(result?.isFailure==true)"历史分析读取失败" else "正在读取原始事件…",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            else{
                val totals=remember(rows){CorrectionTotals.from(rows)}
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    CorrectionMetric("疑似修正组数","${totals.groups} 组",Modifier.weight(1f))
                    CorrectionMetric("原始修正次数","${totals.steps} 次",Modifier.weight(1f))
                    CorrectionMetric("净修正",signed(totals.net),Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    CorrectionMetric("向上修正",signed(totals.up),Modifier.weight(1f))
                    CorrectionMetric("向下修正",signed(-totals.down),Modifier.weight(1f))
                }
                Text("SOC 单独变化 ${totals.socOnly} 次 · 证据不足 ${totals.unknown} 次 · 计数异常 ${totals.counterEvents} 次（不计修正量）",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                if(totals.byState.isNotEmpty()){
                    Text("按发生状态",fontWeight=FontWeight.Medium,fontSize=13.sp)
                    totals.byState.entries.sortedBy{it.key.ordinal}.forEach{(state,v)->
                        Column(Modifier.fillMaxWidth()){
                            Text(state.label+" · ${v.count} 次",fontSize=12.sp)
                            Text("向上 "+signed(v.up)+" · 向下 "+signed(-v.down)+" · 净 "+signed(v.net),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    DeviceDisclosure("每日修正趋势","${totals.byDay.size} 天"){
                        totals.byDay.entries.sortedByDescending{it.key}.forEach{(day,v)->
                            Text("$day · ${v.count} 次",fontSize=12.sp,fontWeight=FontWeight.Medium)
                            Text("向上 "+signed(v.up)+" · 向下 "+signed(-v.down)+" · 净 "+signed(v.net),fontSize=11.sp)
                        }
                        Text("仅显示有有效修正证据的日期；不把无采样日填成零。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                val corrections=rows.filter{it.kind==BatteryAnomalyKind.CALIBRATION}
                if(corrections.isNotEmpty()){
                    Text("最近修正",fontWeight=FontWeight.Medium,fontSize=13.sp)
                    var expanded by rememberSaveable{mutableStateOf(false)}
                    var focus by remember(pack){mutableStateOf<EventFocus?>(null)}
                    focus?.let{EventInspectorDialog(pack,it){focus=null}}
                    corrections.take(if(expanded)10 else 3).forEach{a->
                        val p=a.jumps.first().after
                        DeviceLink(homeTime(p.at)+" · "+signed(a.correctionAh),a.context?.state?.label.orEmpty(),onClick={focus=EventFocus.of(pack,p.at,p.event,a.title)})
                    }
                    if(corrections.size>3)TextButton(onClick={expanded=!expanded}){Text(if(expanded)"收起" else "查看更多")}
                }
                Text("修正量为各有效跳变点的「剩余变化 − 电流积分」之和。统计按所选日期的原始事件归组；不计入实际充入、放出、里程或续航电耗。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
