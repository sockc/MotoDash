package com.sockc.motodash

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class HomeNotice(val title:String,val detail:String,val tone:MetricTone,val focus:EventFocus?=null)
internal object HomePresentation {
    fun active(b:Battery?,reminders:Set<Reminder>):List<HomeNotice>{
        if(b==null)return emptyList()
        val flags=UnifiedBatteryStatus.reported(b).sortedWith(compareBy<String>{!it.startsWith("保护·")}.thenBy{it})
        return flags.map{HomeNotice(it,"BMS 当前状态",if(it.startsWith("保护·"))MetricTone.RED else MetricTone.ORANGE)}+
            (if(UnifiedBatteryStatus.low(b)&&Reminder.SOC !in reminders)listOf(HomeNotice("低电量提示","BMS 原始电量 ${b.soc}% · 车机相同口径",MetricTone.ORANGE))else emptyList())+
            reminders.sortedBy{it.ordinal}.map{r->
                val value=when(r){Reminder.DELTA->"${b.delta} mV";Reminder.TEMP->"${(b.temperatures+listOf(b.mos,b.balanceTemp)).maxOrNull()?:b.mos} °C";Reminder.SOC->"${b.soc}%"}
                HomeNotice(r.label,"当前 $value · 自定义提醒",MetricTone.ORANGE)
            }
    }
    fun recent(pack:String,raw:List<BatteryLogPoint>,custom:List<AlarmEvent>,window:HistoryWindow,corrections:List<BatteryAnomaly> = emptyList(),notices:List<NoticeEntry> = emptyList()):List<HomeNotice>{
        val projectedAt=corrections.flatMap{a->a.jumps.map{it.after.at}}.toSet()
        val dataEvents=notices.filter{it.pack==pack&&it.level==NoticeLevel.DATA}.mapNotNull{n->n.event?.let{n.at to it}}.toSet()
        val relevant=raw.filter{p->p.at in window.from..window.to&&
            (BatteryHistoryEvents.type(p.event) in setOf("保护","BMS告警","SOC/Ah")||NoticeRules.counterWarning(p.event))&&
            (p.at to p.event) !in dataEvents&&!(CapacityCorrection.jumpLabel(p)&&p.at in projectedAt)}
        val old=BatteryHistoryEvents.groups(relevant).map{group->
            val r=group.first()
            val change=r.ahChange?.takeIf{it.isFinite()}?.let{" · 剩余变化 "+homeNum(it,3)+" Ah"}.orEmpty()
            val detail=when(BatteryHistoryEvents.type(r.event)){
                "SOC/Ah"->"${r.soc}% · "+homeNum(r.remaining,3)+" Ah"+change
                else->"${r.delta} mV · ${r.temp} °C · "+homeNum(r.voltage,2)+" V"
            }
            HomeNotice(r.event,detail,MetricTone.MUTED,EventFocus.of(pack,r.at,r.event))
        }
        val added=custom.filter{it.pack==pack&&it.at in window.from..window.to}.map{r->
            HomeNotice(r.kind.label,"${r.measured} ${r.unit} · 阈值 ${r.threshold} ${r.unit}",MetricTone.MUTED,EventFocus.of(pack,r.at,r.kind.name,r.kind.label))
        }
        val grouped=corrections.mapNotNull{a->
            val p=a.jumps.lastOrNull()?.after?:return@mapNotNull null
            if(p.at !in window.from..window.to||a.jumps.all{it.classification in setOf(CorrectionClass.CONSISTENT,CorrectionClass.COUNTER_RESET)|| (it.after.at to it.after.event) in dataEvents})return@mapNotNull null
            val detail=(a.context?.state?.label?:"状态未知")+" · "+if(a.correctionAh!=null)"疑似修正 "+homeNum(a.correctionAh,3)+" Ah" else "观测变化 "+homeNum(a.changeAh,3)+" Ah"
            HomeNotice(a.title,detail,MetricTone.MUTED,EventFocus.of(pack,p.at,p.event,a.title))
        }
        return (old+added+grouped).distinctBy{it.focus?.id}.sortedByDescending{it.focus?.at?:0L}.take(2)
    }
    fun rideTotals(rows:List<SessionRecord>,pack:String?,now:Long):Pair<List<SessionRecord>,SessionTotals>{
        val today=if(pack==null)emptyList()else SessionStats.day(rows.filter{it.pack==pack&&it.kind==SessionKind.RIDE&&it.qualified},now,false)
        return today to SessionStats.totals(today)
    }
}
internal fun homeNum(v:Double?,digits:Int=1):String=v?.takeIf{it.isFinite()}?.let{String.format(Locale.US,"%."+digits+"f",it)}?:"—"
internal fun homeTime(at:Long):String=DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(at))
private fun homeDuration(sec:Double):String{
    if(!sec.isFinite()||sec<0)return "—"
    val n=sec.toLong()
    return if(n>=3600)"${n/3600}h ${n%3600/60}min" else if(n>=60)"${n/60}min ${n%60}s" else "${n}s"
}

internal data class HomeData(
    val d:Dashboard=Dashboard(),val vehicle:VehicleState=VehicleState(),val vehicleTitle:String="我的车辆",val pack:String?=null,
    val battery:Battery?=null,val snapshot:OfflineBattery?=null,val display:BatteryDisplay?=null,val range:Double?=null,
    val speed:Double?=null,val speedEstimated:Boolean=false,val prefs:RidePreferences=RidePreferences(),
    val trip:SessionRecord?=null,val liveCharge:SessionRecord?=null,val history:SessionHistory=SessionHistory(),
    val rows:List<SessionRecord> = emptyList(),val bills:Map<String,ChargeBill> = emptyMap(),val links:Map<String,ChargeLink> = emptyMap(),val unread:Int=0,val notices:List<NoticeEntry> = emptyList(), val multiVehicle:Boolean=false,
    val batteryTitle:String?=null,val assetScoped:Boolean=false,val assetKey:String?=pack,val observationAt:Long=0L
)
@Composable internal fun HomeOverview(data:HomeData,onDevices:()->Unit,onBattery:()->Unit,onEnergy:()->Unit,onCharge:()->Unit,onRide:()->Unit,
    onAlarms:()->Unit,onInstrument:()->Unit,onOverlay:()->Unit,onNotices:()->Unit=onAlarms,onDeviceFocus:(String)->Unit={onDevices()},onCurves:()->Unit={},onCapacity:()->Unit=onBattery){
    val c=LocalContext.current
    val layout=rememberSmartHomeLayout()
    val signal by SmartPresence.status.collectAsState()
    val now=data.observationAt.takeIf{it>0}?:SystemClock.elapsedRealtime()
    val motion=SmartHomeMotion.valueOf(VehicleMotion.assess(now).state.name)
    val presence=remember(c,signal,data.assetKey,data.d.active,data.vehicle.connected,data.vehicle.received>0,
        data.battery!=null,data.vehicle.candidate.fresh(now)!=null,data.d.aaConnected,data.d.recording){
        SmartPresence.homeSnapshot(c,now)
    }.forNow(now)
    val past=remember(data.rows,data.pack,data.trip?.id,data.assetScoped){smartHomeLastRide(data)}
    val parked=data.d.active&&motion==SmartHomeMotion.STATIONARY&&past!=null&&
        System.currentTimeMillis()-past.end in 0L..300_000L
    val evidence=SmartHomeEvidence.capture(data,now,presence,motion,data.assetKey,parked)
    var scene by remember(data.assetKey){mutableStateOf(SmartHomeScenePolicy.reduce(null,evidence))}
    LaunchedEffect(evidence){scene=SmartHomeScenePolicy.reduce(scene,evidence)}
    var layoutOpen by rememberSaveable{mutableStateOf(false)}
    var diagnosticOpen by rememberSaveable{mutableStateOf(false)}
    var selectedRide by remember(data.assetKey){mutableStateOf<SessionRecord?>(null)}
    var selectedEvent by remember(data.assetKey){mutableStateOf<EventFocus?>(null)}
    val contentScroll=rememberScrollState()
    val configScroll=rememberScrollState()
    BackHandler(layoutOpen){layoutOpen=false}
    selectedRide?.let{RideDetailsDialog(it,data.rows){selectedRide=null}}
    selectedEvent?.let{f->data.pack?.let{EventInspectorDialog(it,f){selectedEvent=null}}}
    if(diagnosticOpen){
    val diagnostic=scene.diagnostic(evidence)+"\nrelativeToNearMs="+presence.timeline.entries.joinToString(" "){it.key+"="+it.value}+"\nbmsLeadMs="+(presence.bmsLeadMs?:"—")+" speedLeadMs="+(presence.speedLeadMs?:"—")+"\nreusedAtStart="+presence.reusedAtStart.entries.joinToString(" "){it.key+"="+it.value}
    AlertDialog(onDismissRequest={diagnosticOpen=false},title={Text("智能首页诊断")},
        text={Column(Modifier.verticalScroll(rememberScrollState())){
            Text(diagnostic,fontSize=12.sp)
            TextButton(onClick={copyDeviceReport(c,"MotoDash 智能首页诊断",diagnostic)}){Text("复制诊断")}
        }},confirmButton={TextButton({diagnosticOpen=false}){Text("关闭")}})
    }
    Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(4.dp)){
        if(layoutOpen){
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(configScroll)){SmartHomeLayoutSettings{layoutOpen=false}}
        }else{
            SmartHomeHeader(data,onDevices,onDeviceFocus,onNotices){layoutOpen=true}
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(contentScroll).testTag("smart-home-scroll"),verticalArrangement=Arrangement.spacedBy(6.dp)){
                HomeOverviewContent(data,emptyList(),true,false,onDevices,onBattery,onEnergy,onCharge,onRide,onAlarms,onInstrument,onOverlay,
                    {selectedEvent=it},onNotices,onDeviceFocus,onCurves,scene.scene,layout,presence,evidence,
                    onLayout={layoutOpen=true},onCapacity=onCapacity,onLastRide={if(past!=null)selectedRide=past else onRide()},
                    onDiagnostic={diagnosticOpen=true},includeHeader=false)
            }
        }
    }
}
/** Real-time views belong to the homepage. Historical statistics remains a separate main tab. */
internal enum class HomeMonitorPage(val title:String){OVERVIEW("首页"),INSTRUMENT("实时仪表"),CURVES("实时曲线");
    fun otherMonitor()=if(this==CURVES)INSTRUMENT else CURVES
}
@Composable internal fun HomeMonitorHeader(page:HomeMonitorPage,status:DeviceBadge,onBack:()->Unit,onSwitch:(HomeMonitorPage)->Unit){
    val other=page.otherMonitor()
    Row(Modifier.fillMaxWidth().testTag("home-monitor-header"),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)){
        TextButton(onClick=onBack,modifier=Modifier.testTag("home-monitor-back"),contentPadding=PaddingValues(horizontal=4.dp)){Text("‹ 首页",fontSize=13.sp)}
        Column(Modifier.weight(1f)){
            Text(page.title,fontSize=18.sp,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.testTag("home-monitor-title"))
            DeviceStatus(status)
        }
        OutlinedButton(onClick={onSwitch(other)},modifier=Modifier.testTag("home-monitor-switch"),contentPadding=PaddingValues(horizontal=8.dp,vertical=4.dp)){
            Text(other.title,fontSize=12.sp,maxLines=1)
        }
    }
}
@Composable private fun HomeBell(onClick:()->Unit,unread:Int){
    val color=MaterialTheme.colorScheme.onSurface
    IconButton(onClick=onClick,modifier=Modifier.testTag("home-notice-center").semantics{contentDescription="通知中心"}){
        BadgedBox(badge={if(unread>0)Badge{Text(if(unread>99)"99+" else unread.toString())}}){
        Canvas(Modifier.size(24.dp)){
            val u=size.width/24f
            val p=Path().apply{moveTo(4*u,17*u);lineTo(6*u,14*u);lineTo(6*u,9*u);cubicTo(6*u,5*u,8*u,3*u,12*u,3*u);cubicTo(16*u,3*u,18*u,5*u,18*u,9*u);lineTo(18*u,14*u);lineTo(20*u,17*u);close()}
            drawPath(p,color,style=Stroke(1.7f*u,cap=StrokeCap.Round))
            drawArc(color,0f,180f,false,Offset(9*u,16*u),Size(6*u,5*u),style=Stroke(1.7f*u,cap=StrokeCap.Round))
        }
        }
    }
}
@Composable private fun HomeCard(title:String,tag:String,action:(()->Unit)?=null,content:@Composable ColumnScope.()->Unit){
    Card(Modifier.fillMaxWidth().testTag(tag).then(if(action!=null)Modifier.clickable{action()} else Modifier),shape=RoundedCornerShape(14.dp),
        colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface)){
        Column(Modifier.fillMaxWidth().padding(horizontal=11.dp,vertical=7.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text(title,fontSize=15.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
                if(action!=null)Text("›",fontSize=19.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            content()
        }
    }
}
@Composable private fun HomeMetric(label:String,value:String,modifier:Modifier=Modifier,tone:MetricTone=MetricTone.NORMAL){
    Column(modifier.padding(vertical=3.dp)){
        Text(label,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=2)
        Text(value,fontSize=16.sp,fontWeight=FontWeight.SemiBold,color=metricToneColor(tone),maxLines=2,overflow=TextOverflow.Ellipsis)
    }
}
@Composable private fun HomeSmall(text:String,tone:MetricTone=MetricTone.MUTED){
    Text(text,fontSize=11.sp,color=metricToneColor(tone))
}
@Composable private fun HomeNoticeRow(n:HomeNotice,action:()->Unit){
    Row(Modifier.fillMaxWidth().clickable(onClick=action).heightIn(min=44.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
        Box(Modifier.size(7.dp).background(metricToneColor(n.tone),RoundedCornerShape(4.dp)))
        Column(Modifier.weight(1f)){
            Text(n.title,fontSize=12.sp,fontWeight=FontWeight.Medium,color=metricToneColor(n.tone),maxLines=2,overflow=TextOverflow.Ellipsis)
            HomeSmall(n.detail)
            n.focus?.let{HomeSmall("历史 · "+homeTime(it.at))}
        }
        Text("›",fontSize=18.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable internal fun SmartHomeHeader(data:HomeData,onDevices:()->Unit,onDeviceFocus:(String)->Unit,onNotices:()->Unit,onLayout:()->Unit){
    val color=MaterialTheme.colorScheme.onSurface
    @Composable fun Name(modifier:Modifier){
        Row(modifier.testTag("home-device-status").clickable(onClick=onDevices),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center){
            Text(data.vehicleTitle,fontSize=13.sp,fontWeight=FontWeight.Medium,color=MaterialTheme.colorScheme.onBackground,maxLines=1,
                overflow=TextOverflow.Ellipsis,textAlign=TextAlign.Center,modifier=Modifier.weight(1f))
            if(data.multiVehicle)Text("⌄",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    @Composable fun Actions(modifier:Modifier){
        Row(modifier,verticalAlignment=Alignment.CenterVertically){
            DeviceStatusIcons(data.d,data.vehicle,data.battery!=null,onDeviceFocus,"home-connection")
            HomeBell(onNotices,data.unread)
            IconButton(onClick=onLayout,modifier=Modifier.testTag("home-layout").semantics{contentDescription="首页布局"}){
                Canvas(Modifier.size(22.dp)){
                    val u=size.width/24f
                    for((y,x) in listOf(5f to 8f,12f to 16f,19f to 11f)){
                        drawLine(color,Offset(3*u,y*u),Offset(21*u,y*u),1.7f*u,StrokeCap.Round)
                        drawCircle(color,2.5f*u,Offset(x*u,y*u))
                    }
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("smart-home-fixed-header")){
        val left=48.dp*LocalDensity.current.fontScale.coerceAtLeast(1f)
        val right=DeviceStatusGroupWidth+96.dp
        val room=maxWidth-left-right
        if(room<80.dp){
            Column(Modifier.fillMaxWidth()){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Text("首页",fontSize=20.sp,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.onBackground,modifier=Modifier.weight(1f))
                    Actions(Modifier)
                }
                Name(Modifier.fillMaxWidth().heightIn(min=32.dp))
            }
        }else{
            val nameWidth=minOf(160.dp,room)
            val x=((maxWidth-nameWidth)/2).coerceIn(left,(maxWidth-right-nameWidth).coerceAtLeast(left))
            Box(Modifier.fillMaxWidth().heightIn(min=48.dp)){
                Text("首页",fontSize=20.sp,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.onBackground,modifier=Modifier.align(Alignment.CenterStart))
                Name(Modifier.align(Alignment.CenterStart).offset(x=x).width(nameWidth).heightIn(min=40.dp))
                Actions(Modifier.align(Alignment.CenterEnd))
            }
        }
    }
}
@Composable private fun SmartHomeSafety(data:HomeData,onAlarms:()->Unit,onNotices:()->Unit){
    val b=data.battery
    if(b==null){
        Text("离线 · 当前异常未知",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.testTag("home-safety-unknown"))
        return
    }
    val active=remember(b,data.d.reminders){HomePresentation.active(b,data.d.reminders)}
    val rangeWarning=data.notices.firstOrNull{it.pack==data.pack&&it.open&&it.kind==NoticeKind.RANGE_LOW&&data.range!=null}
    if(active.isNotEmpty()||rangeWarning!=null){
        HomeCard("当前异常","home-alerts"){
            active.forEach{HomeNoticeRow(it,onAlarms)}
            rangeWarning?.let{HomeNoticeRow(HomeNotice(it.title,it.detail,MetricTone.ORANGE),onNotices)}
        }
    }else{
        // A recovered notification may be shown briefly, never promoted as a new alarm.
        val now=System.currentTimeMillis()
        val recovery=data.notices.firstOrNull{it.pack==data.pack&&it.kind.category in setOf(NoticeCategory.PROTECTION,NoticeCategory.BATTERY)&&
            it.resolvedAt?.let{at->now-at in 0L..120_000L}==true}
        if(recovery!=null)Text("异常已观察恢复 · "+recovery.kind.label,fontSize=11.sp,color=metricToneColor(MetricTone.GREEN),modifier=Modifier.testTag("home-recovery"))
    }
}
@Composable private fun SmartHomeBattery(data:HomeData,layout:SmartHomeLayout,scene:SmartHomeScene,onBattery:()->Unit,onEnergy:()->Unit){
    val live=data.battery!=null
    val shown=data.battery?:data.snapshot?.battery
    val display=data.display?.takeIf{shown!=null}
    val soc=display?.soc?:shown?.soc?.toDouble()
    val remaining=display?.remaining?:shown?.remaining
    val tone=if(live)MetricTone.NORMAL else MetricTone.MUTED
    val socTone=MetricColorEngine.soc(soc,data.battery?.soc?.toDouble(),!live||display?.offline==true,data.battery?.protection?.let{it!=0L}==true,dynamicMetricColors())
    val cardTitle=when(scene){SmartHomeScene.RIDING,SmartHomeScene.TEMPORARY_STOP->"骑行实时数据";SmartHomeScene.CHARGING,SmartHomeScene.CHARGE_PAUSED->"充电实时数据";SmartHomeScene.PARKED->"停车电池状态";else->"电池概况"}
    HomeCard(cardTitle,"home-battery",onBattery){
        if(scene in setOf(SmartHomeScene.RIDING,SmartHomeScene.TEMPORARY_STOP)){
            val source=when{data.speed==null->"速度暂无有效数据";data.speedEstimated->"预估时速 · 不计入统计";else->data.d.speedSource?.label?:"速度来源待确认"}
            Row(Modifier.fillMaxWidth()){
                HomeMetric(source,homeNum(data.speed,0)+" km/h",Modifier.weight(1f))
                HomeMetric("实时功率",homeNum(data.battery?.power?.div(1000.0),2)+" kW",Modifier.weight(1f))
            }
        }
        if(scene in setOf(SmartHomeScene.RIDING,SmartHomeScene.TEMPORARY_STOP)){
            val ride=SmartHomeCardsPresentation.activeRide(data)
            if(ride!=null)HomeSmall("本次 "+homeNum(ride.km,2)+" km · 实测净耗 "+homeNum(ride.netAh,2)+" Ah",tone)
        }
        if(scene==SmartHomeScene.PARKED){
            smartHomeLastRide(data)?.let{r->HomeSmall("最近骑行结束 "+r.endSoc+"% · "+homeNum(r.evidence?.lastAh,2)+" Ah",tone)}
        }
        if(scene in setOf(SmartHomeScene.CHARGING,SmartHomeScene.CHARGE_PAUSED)){
            val charge=SmartHomeEvidence.chargeRecord(data)
            val measured=charge?.takeIf{it.seconds.isFinite()&&it.seconds>0}
            Row(Modifier.fillMaxWidth()){
                HomeMetric(if(live)"本次实测充入" else "末次实测充入",homeNum(measured?.chargeAh,2)+" Ah",Modifier.weight(1f),tone)
                HomeMetric("实测电量",homeNum(measured?.chargeWh?.div(1000),3)+" kWh",Modifier.weight(1f),tone)
            }
            if(charge!=null&&charge.id !in data.bills)HomeSmall("外部充电来源待确认")
        }
        data.batteryTitle?.let{HomeSmall(it)}
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Column(Modifier.weight(1f)){
                Text((if(display?.estimated==true&&soc!=null)"≈" else "")+homeNum(soc,if(display?.estimated==true)1 else 0)+"%",fontSize=30.sp,fontWeight=FontWeight.Bold,color=metricToneColor(socTone),maxLines=1)
                if(SmartHomeMetric.REMAINING in layout.metrics)HomeSmall(homeNum(remaining)+" / "+homeNum(data.prefs.ratedAh)+" Ah · 额定",tone)
            }
            if(SmartHomeMetric.RANGE in layout.metrics)Column(Modifier.weight(1f),horizontalAlignment=Alignment.End){
                Text(homeNum(data.range.takeIf{shown!=null},0)+" km",fontSize=24.sp,fontWeight=FontWeight.Bold,color=metricToneColor(socTone),maxLines=1,overflow=TextOverflow.Ellipsis)
                HomeSmall(if(live)"动态估算续航" else "历史电量估算",tone)
            }
        }
        if(soc!=null)LinearProgressIndicator(progress={(soc/100).toFloat().coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth(),color=metricToneColor(socTone))
        if(!live){
            HomeSmall(if(shown!=null)"电池历史快照" else "未连接 · 暂无实测")
            data.snapshot?.let{HomeSmall("更新 "+homeTime(it.capturedAt))}
        }else HomeSmall(listOfNotNull(display?.source,display?.confidence?.label,(display?.at)?.let{"更新 "+homeTime(it)}).joinToString(" · ").ifEmpty{"实时 BMS"})
        if(display?.estimated==true&&data.battery?.let{it.soc<=20||it.protection!=0L}==true)HomeSmall("BMS "+data.battery?.soc+"% · 安全优先",MetricTone.ORANGE)
        val riding=scene in setOf(SmartHomeScene.RIDING,SmartHomeScene.TEMPORARY_STOP)
        val extra=layout.metrics.filter{it !in setOf(SmartHomeMetric.REMAINING,SmartHomeMetric.RANGE)&&(!riding||it!=SmartHomeMetric.POWER)}
        if(extra.isNotEmpty())Column(Modifier.fillMaxWidth().testTag("home-live-metrics")){
            extra.chunked(3).forEach{row->
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    row.forEach{metric->
                        val value=when(metric){
                            SmartHomeMetric.VOLTAGE->homeNum(shown?.voltage,2)+" V"
                            SmartHomeMetric.CURRENT->homeNum(data.battery?.current,1)+" A"
                            SmartHomeMetric.POWER->homeNum(data.battery?.power?.div(1000.0),2)+" kW"
                            SmartHomeMetric.DELTA->homeNum(shown?.delta?.toDouble(),0)+" mV"
                            SmartHomeMetric.TEMPERATURE->homeNum(shown?.let{(it.temperatures+listOf(it.mos,it.balanceTemp)).maxOrNull()?.toDouble()},0)+" °C"
                            else->"—"
                        }
                        HomeMetric(metric.title,value,Modifier.weight(1f),if(live&&metric==SmartHomeMetric.DELTA&&Reminder.DELTA in data.d.reminders)MetricTone.ORANGE else tone)
                    }
                    repeat(3-row.size){Spacer(Modifier.weight(1f))}
                }
            }
        }
        Row(Modifier.fillMaxWidth().heightIn(min=40.dp).testTag("home-energy").clickable(onClick=onEnergy),verticalAlignment=Alignment.CenterVertically){
            Text("动态续航与能量",fontSize=12.sp,color=MaterialTheme.colorScheme.primary,modifier=Modifier.weight(1f));Text("›",fontSize=17.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
@Composable private fun SmartHomePrepRow(label:String,ready:Boolean,waiting:String="等待"){
    Row(Modifier.fillMaxWidth().heightIn(min=28.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
        Box(Modifier.size(7.dp).background(metricToneColor(if(ready)MetricTone.GREEN else MetricTone.MUTED),CircleShape))
        Text(label,modifier=Modifier.weight(1f),fontSize=12.sp)
        Text(if(ready)"已就绪" else waiting,fontSize=11.sp,color=metricToneColor(if(ready)MetricTone.GREEN else MetricTone.MUTED))
    }
}
@Composable private fun SmartHomePreparation(data:HomeData,e:SmartHomeEvidence?,presence:SmartHomePresence,onDiagnostic:()->Unit){
    HomeCard("连接准备","home-preparation",onDiagnostic){
        SmartHomePrepRow("靠近确认",presence.confirmedNear,if(presence.enabled)"等待证据" else "未启用")
        SmartHomePrepRow("采集服务",data.d.active)
        SmartHomePrepRow("BMS 连接",e?.bmsConnected?:false)
        SmartHomePrepRow("BMS 有效数据",data.battery!=null)
        SmartHomePrepRow("原车 BLE",data.vehicle.connected)
        SmartHomePrepRow("原车通知",e?.vehicleRx?:false,"等待 · 停车可能静默")
        SmartHomePrepRow("原车有效车速",e?.vehicleSpeedFresh?:false,"等待有效速度")
        SmartHomePrepRow("Android Auto",data.d.aaConnected)
        SmartHomePrepRow("骑行记录",e?.rideActive?:false)
        HomeSmall("智能唤醒 · "+presence.statusText)
        // Time evidence is read-only; only facts reported for the current verified visit.
        SmartHomePreparationTimes(presence)
    }
}
@Composable private fun SmartHomePreparationTimes(p:SmartHomePresence){
    val timeline=p.timeline
    if(timeline.isEmpty())return
    fun delta(ms:Long?)=ms?.let{homeNum(it/1000.0,1)+" s"}?:"—"
    fun lead(ms:Long?)=ms?.let{if(it>=0)"提前 "+homeNum(it/1000.0,1)+" s" else "晚于 "+homeNum(-it/1000.0,1)+" s"}?:"—"
    HomeSmall(if(p.reusedService==true)"复用已有采集服务" else if(p.reusedService==false)"本次新启动采集" else "服务来源待确认")
    Row(Modifier.fillMaxWidth()){
        HomeMetric("采集就绪",delta(timeline["service"]),Modifier.weight(1f))
        HomeMetric("BMS 就绪",delta(timeline["bms"]),Modifier.weight(1f))
        HomeMetric("原车通知",delta(timeline["rx"]),Modifier.weight(1f))
    }
    Row(Modifier.fillMaxWidth()){
        HomeMetric("BMS 对车机",lead(p.bmsLeadMs),Modifier.weight(1f))
        HomeMetric("原车速对车机",lead(p.speedLeadMs),Modifier.weight(1f))
        HomeMetric("有效车速",delta(timeline["speed"]),Modifier.weight(1f))
    }
    val reused=p.reusedAtStart.filterValues{it}.keys
    if(reused.isNotEmpty())HomeSmall("已有连接/数据已复用："+reused.mapNotNull{when(it){"vehicle"->"原车";"bms"->"BMS";"rx"->"通知";"speed"->"速度";"aa"->"车机";"recording"->"记录";else->null}}.joinToString(" · "))
}
@Composable private fun SmartHomeShortcutIcon(kind:SmartHomeShortcut){
    val color=MaterialTheme.colorScheme.primary
    if(kind==SmartHomeShortcut.DEVICES){DeviceGlyph("vehicle",DeviceTone.ONLINE,sizeDp=22.dp);return}
    Canvas(Modifier.size(22.dp)){
        val u=size.width/24f
        fun pt(x:Float,y:Float)=Offset(x*u,y*u)
        fun line(x:Float,y:Float,a:Float,b:Float)=drawLine(color,pt(x,y),pt(a,b),1.8f*u,StrokeCap.Round)
        when(kind){
            SmartHomeShortcut.INSTRUMENT->{drawArc(color,180f,180f,false,pt(3f,4f),Size(18*u,18*u),style=Stroke(1.8f*u,cap=StrokeCap.Round));line(12f,13f,17f,8f);drawCircle(color,1.6f*u,pt(12f,13f))}
            SmartHomeShortcut.CURVES->{line(3f,20f,3f,4f);line(3f,20f,21f,20f);val p=Path().apply{moveTo(4*u,15*u);lineTo(8*u,10*u);lineTo(12*u,14*u);lineTo(17*u,6*u);lineTo(21*u,9*u)};drawPath(p,color,style=Stroke(1.8f*u,cap=StrokeCap.Round))}
            SmartHomeShortcut.OVERLAY->{drawRoundRect(color,pt(3f,4f),Size(18*u,16*u),androidx.compose.ui.geometry.CornerRadius(2*u),style=Stroke(1.8f*u));drawRoundRect(color,pt(12f,11f),Size(8*u,7*u),androidx.compose.ui.geometry.CornerRadius(u),style=Stroke(1.5f*u))}
            SmartHomeShortcut.BATTERY->{drawRoundRect(color,pt(3f,6f),Size(16*u,12*u),androidx.compose.ui.geometry.CornerRadius(2*u),style=Stroke(1.8f*u));line(21f,10f,21f,14f);line(8f,9f,8f,15f);line(13f,9f,13f,15f)}
            SmartHomeShortcut.CHARGE,SmartHomeShortcut.ENERGY->{val p=Path().apply{moveTo(13*u,2*u);lineTo(5*u,13*u);lineTo(11*u,13*u);lineTo(10*u,22*u);lineTo(19*u,10*u);lineTo(13*u,10*u);close()};drawPath(p,color,style=Stroke(1.8f*u))}
            SmartHomeShortcut.HISTORY->{drawCircle(color,8*u,pt(12f,12f),style=Stroke(1.8f*u));line(12f,7f,12f,12f);line(12f,12f,16f,15f)}
            else->Unit
        }
    }
}
@Composable private fun SmartHomeShortcuts(data:HomeData,layout:SmartHomeLayout,onDevices:()->Unit,onBattery:()->Unit,onEnergy:()->Unit,onCharge:()->Unit,onRide:()->Unit,onInstrument:()->Unit,onOverlay:()->Unit,onCurves:()->Unit){
    HomeCard("快捷功能","home-shortcuts"){
        layout.shortcuts.chunked(4).forEach{row->
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                row.forEach{item->
                    val allowed=item!=SmartHomeShortcut.OVERLAY||data.d.active||data.d.overlay
                    val action=when(item){
                        SmartHomeShortcut.INSTRUMENT->onInstrument;SmartHomeShortcut.CURVES->onCurves
                        SmartHomeShortcut.DEVICES->onDevices;SmartHomeShortcut.OVERLAY->onOverlay
                        SmartHomeShortcut.BATTERY->onBattery;SmartHomeShortcut.CHARGE->onCharge
                        SmartHomeShortcut.HISTORY->onRide;SmartHomeShortcut.ENERGY->onEnergy
                    }
                    val tag=when(item){SmartHomeShortcut.INSTRUMENT->"home-instrument";SmartHomeShortcut.CURVES->"home-live-curves";else->"home-shortcut-"+item.name.lowercase()}
                    Column(Modifier.weight(1f).heightIn(min=58.dp).testTag(tag).clickable(enabled=allowed,onClick=action).padding(vertical=4.dp),
                        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
                        SmartHomeShortcutIcon(item)
                        Text(if(item==SmartHomeShortcut.OVERLAY&&data.d.overlay)"关悬浮窗" else item.title,fontSize=11.sp,maxLines=2,
                            textAlign=TextAlign.Center,color=if(allowed)MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                repeat(4-row.size){Spacer(Modifier.weight(1f))}
            }
        }
        if(SmartHomeShortcut.OVERLAY in layout.shortcuts&&!data.d.active&&!data.d.overlay)HomeSmall("连接设备后可开启悬浮窗")
        if(data.d.overlayStatus.isNotEmpty())HomeSmall(data.d.overlayStatus)
    }
}
@Composable internal fun HomeOverviewContent(data:HomeData,historical:List<HomeNotice>,historyReady:Boolean,historyError:Boolean,
    onDevices:()->Unit,onBattery:()->Unit,onEnergy:()->Unit,onCharge:()->Unit,onRide:()->Unit,onAlarms:()->Unit,onInstrument:()->Unit,onOverlay:()->Unit,onEvent:(EventFocus)->Unit,
    onNotices:()->Unit=onAlarms,onDeviceFocus:(String)->Unit={onDevices()},onCurves:()->Unit={},scene:SmartHomeScene=SmartHomeScene.OFFLINE,
    layout:SmartHomeLayout=SmartHomeLayout(),presence:SmartHomePresence=SmartHomePresence(),evidence:SmartHomeEvidence?=null,
    onLayout:()->Unit={},onCapacity:()->Unit=onBattery,onLastRide:()->Unit=onRide,onDiagnostic:()->Unit={},includeHeader:Boolean=true){
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)){
        if(includeHeader)SmartHomeHeader(data,onDevices,onDeviceFocus,onNotices,onLayout)
        Row(Modifier.fillMaxWidth().heightIn(min=32.dp),verticalAlignment=Alignment.CenterVertically){
            Text(scene.title,Modifier.weight(1f).testTag("smart-home-scene"),fontSize=15.sp,fontWeight=FontWeight.SemiBold,color=MaterialTheme.colorScheme.onBackground)
            TextButton(onClick=onDiagnostic,contentPadding=PaddingValues(horizontal=4.dp,vertical=0.dp)){Text("场景诊断",fontSize=11.sp)}
        }
        if(!layout.smart)HomeSmall("固定布局 · 不自动重排")
        if(scene==SmartHomeScene.OFFLINE)HomeSmall(if(presence.enabled)"智能唤醒已开启 · "+presence.statusText else "智能唤醒未开启")
        SmartHomeSafety(data,onAlarms,onNotices)
        // User-actionable capacity prompts are independent of module customization.
        CapacityHomePrompt(data.pack,data.battery!=null,data.prefs.ratedAh)
        val modules=layout.modules(scene.name)
        SmartHomeParkingProvider(data,showEvidence=modules.any{it==SmartHomeModule.RECENT||(it==SmartHomeModule.PARKING&&scene==SmartHomeScene.PARKED)}){
        modules.forEach{module->
            key(module){
                when(module){
                    SmartHomeModule.BATTERY->SmartHomeBattery(data,layout,scene,onBattery,onEnergy)
                    SmartHomeModule.PREPARATION->if(scene in setOf(SmartHomeScene.APPROACHING,SmartHomeScene.PREPARING))SmartHomePreparation(data,evidence,presence,onDiagnostic)
                    SmartHomeModule.RIDE->if(scene in setOf(SmartHomeScene.RIDING,SmartHomeScene.TEMPORARY_STOP)||data.trip!=null)SmartHomeRideCard(data,showCore=SmartHomeModule.BATTERY !in modules||scene !in setOf(SmartHomeScene.RIDING,SmartHomeScene.TEMPORARY_STOP),onRide=onRide)
                    SmartHomeModule.PARKING->if(scene==SmartHomeScene.PARKED)SmartHomeParkingCard(data,onLastRide)
                    SmartHomeModule.CHARGE->if(scene in setOf(SmartHomeScene.CHARGING,SmartHomeScene.CHARGE_PAUSED)||data.liveCharge!=null)SmartHomeChargeCard(data,onCharge)
                    SmartHomeModule.CAPACITY->SmartHomeCapacityCard(data,onCapacity)
                    SmartHomeModule.SHORTCUTS->SmartHomeShortcuts(data,layout,onDevices,onBattery,onEnergy,onCharge,onRide,onInstrument,onOverlay,onCurves)
                    SmartHomeModule.TODAY->SmartHomeTodayCard(data,onRide)
                    SmartHomeModule.RECENT->SmartHomeRecentCard(data,onLastRide)
                }
            }
        }
        }
    }
}
