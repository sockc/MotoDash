package com.sockc.motodash

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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
    val rows:List<SessionRecord> = emptyList(),val bills:Map<String,ChargeBill> = emptyMap(),val links:Map<String,ChargeLink> = emptyMap(),val unread:Int=0,val notices:List<NoticeEntry> = emptyList(), val multiVehicle:Boolean=false
)
@Composable internal fun HomeOverview(data:HomeData,onDevices:()->Unit,onBattery:()->Unit,onEnergy:()->Unit,onCharge:()->Unit,onRide:()->Unit,
    onAlarms:()->Unit,onInstrument:()->Unit,onOverlay:()->Unit,onNotices:()->Unit=onAlarms,onDeviceFocus:(String)->Unit={onDevices()},onCurves:()->Unit={}){
    val c=LocalContext.current
    val custom by AlarmHistory.state.collectAsState()
    val archive by BmsArchiveStore.state.collectAsState()
    var raw by remember(data.pack){mutableStateOf<List<BatteryLogPoint>?>(null)}
    var error by remember(data.pack){mutableStateOf(false)}
    var loadedWindow by remember(data.pack){mutableStateOf<HistoryWindow?>(null)}
    val live=data.battery!=null
    LaunchedEffect(c,custom.loaded){if(!custom.loaded)withContext(Dispatchers.IO){AlarmHistory.load(c)}}
    LaunchedEffect(data.pack,live,archive.revision,custom.events.lastOrNull()?.at){
        val pack=data.pack?:return@LaunchedEffect
        do{
            val now=System.currentTimeMillis()
            val window=HistoryWindow((now-7*86400000L).coerceAtLeast(0L),now)
            val result=withContext(Dispatchers.IO){runCatching{BmsArchiveStore.recentHomeEvents(c,pack,window)}}
            raw=result.getOrNull();error=result.isFailure;loadedWindow=window
            if(!live)break
            delay(15000)
        }while(true)
    }
    var homeCorrections by remember(data.pack){mutableStateOf<List<BatteryAnomaly>>(emptyList())}
    val newestJumps=remember(raw){raw.orEmpty().filter{CapacityCorrection.jumpLabel(it)}.take(2)}
    LaunchedEffect(data.pack,newestJumps.map{it.at to it.event}){
        val pack=data.pack
        homeCorrections=if(pack==null||newestJumps.isEmpty())emptyList()else withContext(Dispatchers.IO){
            newestJumps.flatMap{p->runCatching{
                BmsArchiveStore.anomalies(c,pack,HistoryWindow((p.at-CapacityCorrection.GROUP_SPAN-2500L).coerceAtLeast(0),p.at+CapacityCorrection.GROUP_SPAN),SessionStore.state.value.rows).filter{a->a.jumps.any{it.after.at==p.at}}
            }.getOrDefault(emptyList())}.distinctBy{it.jumps.firstOrNull()?.after?.at}
        }
    }
    val historical=remember(data.pack,raw,custom.events,loadedWindow,homeCorrections,data.notices){
        val p=data.pack;val w=loadedWindow
        if(p==null||w==null)emptyList()else HomePresentation.recent(p,raw.orEmpty(),custom.events,w,homeCorrections,data.notices)
    }
    var selected by remember(data.pack){mutableStateOf<EventFocus?>(null)}
    val pack=data.pack
    if(pack!=null)selected?.let{EventInspectorDialog(pack,it){selected=null}}
    HomeOverviewContent(data,historical,raw!=null&&custom.loaded,
        error||custom.error!=null||archive.error!=null,onDevices,onBattery,onEnergy,onCharge,onRide,onAlarms,onInstrument,onOverlay,{selected=it},onNotices,onDeviceFocus,onCurves)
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
@Composable internal fun HomeOverviewContent(data:HomeData,historical:List<HomeNotice>,historyReady:Boolean,historyError:Boolean,
    onDevices:()->Unit,onBattery:()->Unit,onEnergy:()->Unit,onCharge:()->Unit,onRide:()->Unit,onAlarms:()->Unit,onInstrument:()->Unit,onOverlay:()->Unit,onEvent:(EventFocus)->Unit,onNotices:()->Unit=onAlarms,onDeviceFocus:(String)->Unit={onDevices()},onCurves:()->Unit={}){
    val b=data.battery
    val live=b!=null
    val snapshot=data.snapshot?.takeIf{!live}
    val shown=b?:snapshot?.battery
    val display=data.display
    val p=data.prefs
    val liveBadge=DevicePresentation.bms(data.d,live)
    val current=remember(b,data.d.reminders){HomePresentation.active(b,data.d.reminders)}
    val extraNotices=remember(data.notices,data.pack){data.notices.filter{it.pack==data.pack&&it.open&&it.kind in setOf(NoticeKind.RANGE_LOW,NoticeKind.DEVICE_LINK)}.take(2)}
    val soc=if(display!=null)display.soc else shown?.soc?.toDouble()
    val socTone=MetricColorEngine.soc(soc,b?.soc?.toDouble(),!live||display?.offline==true,b?.protection?.let{it!=0L}==true,dynamicMetricColors())
    val tone=if(live)MetricTone.NORMAL else MetricTone.MUTED
    val currentRide=data.trip?.takeIf{live&&it.pack==data.pack}
    val charging=data.liveCharge?.takeIf{live&&it.pack==data.pack}
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)){
        // Center the vehicle title on the screen when space permits, otherwise
        // clamp it between the left title and the fixed-size device/bell actions.
        BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min=48.dp)){
            val leftWidth=48.dp*LocalDensity.current.fontScale.coerceAtLeast(1f)
            val rightWidth=DeviceStatusGroupWidth+48.dp
            val nameWidth=minOf(160.dp,(maxWidth-leftWidth-rightWidth).coerceAtLeast(0.dp))
            val x=((maxWidth-nameWidth)/2).coerceIn(leftWidth,(maxWidth-rightWidth-nameWidth).coerceAtLeast(leftWidth))
            Text("首页",fontSize=20.sp,fontWeight=FontWeight.Bold,modifier=Modifier.align(Alignment.CenterStart))
            Row(Modifier.align(Alignment.CenterStart).offset(x=x).width(nameWidth).heightIn(min=40.dp)
                    .testTag("home-device-status").clickable(onClick=onDevices),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center){
                Text(data.vehicleTitle,fontSize=13.sp,fontWeight=FontWeight.Medium,maxLines=1,
                    overflow=TextOverflow.Ellipsis,textAlign=TextAlign.Center,modifier=Modifier.weight(1f))
                if(data.multiVehicle)Text("⌄",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(Modifier.align(Alignment.CenterEnd),verticalAlignment=Alignment.CenterVertically){
                DeviceStatusIcons(data.d,data.vehicle,live,onDeviceFocus,"home-connection")
                HomeBell(onNotices,data.unread)
            }
        }
        HomeCard("电池提醒","home-alerts"){
            DeviceLink(if(live&&current.isEmpty())"电池未见告警" else if(live)"当前异常 · ${current.size} 项" else "离线 · 当前异常未知",tag="home-live-alerts",onClick=onAlarms)
            current.take(2).forEach{HomeNoticeRow(it,onAlarms)}
            if(current.size>2)TextButton(onClick=onAlarms){Text("查看其余 ${current.size-2} 项")}
            // Keep genuine BMS link failures visible after removing the duplicate status block.
            if(liveBadge.tone==DeviceTone.WARNING&&extraNotices.none{it.kind==NoticeKind.DEVICE_LINK&&it.title.contains("BMS",ignoreCase=true)})
                HomeNoticeRow(HomeNotice("BMS 连接异常",data.d.status,MetricTone.ORANGE)){onDeviceFocus("bms")}
            extraNotices.forEach{n->HomeNoticeRow(HomeNotice(n.title,n.detail,MetricTone.ORANGE),onNotices)}
            if(historyError)HomeSmall("历史事件读取或保存异常，请检查日志",MetricTone.ORANGE)
            if(historical.isNotEmpty()){
                HomeSmall("近7天提醒")
                historical.forEach{n->HomeNoticeRow(n){n.focus?.let(onEvent)?:onAlarms()}}
            }else if(data.pack!=null)HomeSmall(if(historyReady)"近7天无历史提醒" else if(historyError)"历史提醒暂不可用" else "正在读取历史提醒…")
        }
        CapacityHomePrompt(data.pack,live,p.ratedAh)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            Button(onClick=onInstrument,modifier=Modifier.weight(1f).testTag("home-instrument")){Text("实时仪表",fontSize=13.sp)}
            Button(onClick=onCurves,modifier=Modifier.weight(1f).testTag("home-live-curves")){Text("实时曲线",fontSize=13.sp)}
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            OutlinedButton(onClick=onDevices,modifier=Modifier.weight(1f),contentPadding=PaddingValues(horizontal=6.dp,vertical=2.dp)){Text("连接设备",fontSize=12.sp)}
            OutlinedButton(onClick=onOverlay,enabled=data.d.active||data.d.overlay,modifier=Modifier.weight(1f),contentPadding=PaddingValues(horizontal=6.dp,vertical=2.dp)){Text(if(data.d.overlay)"关悬浮" else "悬浮窗",fontSize=12.sp)}
        }
        HomeCard("电池概况","home-battery",onBattery){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Column(Modifier.weight(1f)){
                    Text((if(display?.estimated==true&&soc!=null)"≈" else "")+homeNum(soc,if(display?.estimated==true)1 else 0)+"%",fontSize=30.sp,fontWeight=FontWeight.Bold,color=metricToneColor(socTone))
                    HomeSmall(homeNum(if(display!=null)display.remaining else shown?.remaining)+" / "+homeNum(if(display!=null)display.capacity else shown?.capacity)+" Ah")
                }
                Column(Modifier.weight(1f),horizontalAlignment=Alignment.End){
                    Text(homeNum(data.range,0)+" km",fontSize=26.sp,fontWeight=FontWeight.Bold,color=metricToneColor(socTone),maxLines=1)
                    HomeSmall("估算续航")
                }
            }
            if(soc!=null)LinearProgressIndicator(progress={(soc/100).toFloat().coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth(),color=metricToneColor(socTone))
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                Text("可用估算能量 "+homeNum(display?.usableWh(p)?.div(1000),2)+" kWh",fontSize=12.sp,color=metricToneColor(socTone))
                if(display?.offline==true||!live)HomeSmall(if(shown!=null)"离线快照" else "暂无数据")
            }
            HomeSmall(listOfNotNull(display?.source,display?.confidence?.label,(display?.at?:snapshot?.capturedAt)?.let{"更新 "+homeTime(it)}).joinToString(" · ").ifEmpty{"等待有效电池数据"})
            if(!live)HomeSmall("非实时数据，续航仅供参考。")
            if(display?.estimated==true&&b!=null&&(b.soc<=20||b.protection!=0L))HomeSmall("BMS ${b.soc}% · 安全优先",MetricTone.ORANGE)
        }
        HomeCard(if(live)"电池实时概况" else if(snapshot!=null)"电池历史快照" else "电池实时概况","home-live-metrics",onBattery){
            if(!live)HomeSmall(snapshot?.let{"离线 · "+homeTime(it.capturedAt)}?:"未连接 · 暂无实测")
            Row(Modifier.fillMaxWidth()){
                HomeMetric("总电压",homeNum(shown?.voltage,2)+" V",Modifier.weight(1f),tone)
                HomeMetric("电流",homeNum(shown?.current,1)+" A",Modifier.weight(1f),tone)
                HomeMetric("功率",homeNum(shown?.power?.div(1000.0),2)+" kW",Modifier.weight(1f),tone)
            }
            Row(Modifier.fillMaxWidth()){
                val temp=shown?.temperatures?.maxOrNull()
                HomeMetric("电池温度",homeNum(temp?.toDouble(),0)+" °C",Modifier.weight(1f),tone)
                HomeMetric("MOS 温度",homeNum(shown?.mos?.toDouble(),0)+" °C",Modifier.weight(1f),tone)
                HomeMetric("电芯压差",homeNum(shown?.delta?.toDouble(),0)+" mV",Modifier.weight(1f),if(live&&Reminder.DELTA in data.d.reminders)MetricTone.ORANGE else tone)
            }
        }
        if(charging!=null){
            HomeCard(if(charging.evidence?.chargeProof?.phase==ChargePhase.PAUSED)"充入暂停 · 待确认" else "本次充入记录","home-charge-active",onCharge){
                HomeSmall("电池侧实测 · 非电网账单")
                Row(Modifier.fillMaxWidth()){
                    HomeMetric("已充入",homeNum(charging.chargeAh,2)+" Ah",Modifier.weight(1f))
                    HomeMetric("实测电量",homeNum(charging.chargeWh/1000,3)+" kWh",Modifier.weight(1f))
                    HomeMetric("有效时长",homeDuration(charging.seconds),Modifier.weight(1f))
                }
                HomeSmall("SOC ${charging.startSoc}% → ${charging.endSoc}% · 来源见详情")
            }
        }else if(currentRide!=null){
            HomeCard("本次骑行","home-ride-active",onRide){
                Row(Modifier.fillMaxWidth()){
                    HomeMetric(if(data.speedEstimated)"预估时速" else "实时车速",homeNum(data.speed,0)+" km/h",Modifier.weight(1f))
                    HomeMetric("电池功率",homeNum(b?.power?.div(1000.0),2)+" kW",Modifier.weight(1f))
                    HomeMetric("行程里程",homeNum(currentRide.km,2)+" km",Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth()){
                    HomeMetric("净耗电量",homeNum(currentRide.netWh/1000,3)+" kWh",Modifier.weight(1f))
                    HomeMetric("平均电耗",homeNum(currentRide.consumption,1)+" Wh/km",Modifier.weight(1f))
                }
                currentRide.samplingLabel?.let{HomeSmall(it,MetricTone.ORANGE)}
            }
        }else{
            val now=System.currentTimeMillis()
            val day=Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
            val today=remember(data.rows,data.pack,day){HomePresentation.rideTotals(data.rows,data.pack,now)}
            HomeCard("今日骑行","home-ride-summary",onRide){
                if(!data.history.loaded||data.history.error!=null)HomeSmall(data.history.error?:"正在读取历史…")
                else if(data.pack==null)HomeSmall("尚未选择电池")
                else if(today.first.isEmpty())HomeSmall("今日暂无已记录骑行")
                else{
                    val totals=today.second
                    Row(Modifier.fillMaxWidth()){
                        HomeMetric("记录里程",homeNum(totals.km,2)+" km",Modifier.weight(1f))
                        HomeMetric("净耗电量",homeNum((totals.discharged-totals.returned)/1000,3)+" kWh",Modifier.weight(1f))
                        HomeMetric("有效平均电耗",homeNum(totals.whPerKm,1)+" Wh/km",Modifier.weight(1f))
                    }
                    HomeSmall("${today.first.size} 次 · 已记录"+if(today.first.any{it.estimatedMetrics})" · 含部分采样" else "")
                }
                val last=SessionStats.displayRide(data.pack,null,data.rows)
                last?.let{HomeSmall("最近骑行 "+homeTime(it.end)+" · "+homeNum(it.km,2)+" km")}
            }
            val recent=remember(data.rows,data.pack,data.bills,data.links){
                if(data.pack==null)null else ChargeContinuity.group(data.rows.filter{it.pack==data.pack},data.links,data.bills.keys).firstOrNull{it.kind==SessionKind.CHARGE&&it.qualified}
            }
            HomeCard("最近充入记录","home-charge-summary",onCharge){
                if(!data.history.loaded||data.history.error!=null)HomeSmall(data.history.error?:"正在读取历史…")
                else if(recent==null)HomeSmall("暂无已记录充入")
                else{
                    val bill=data.bills[recent.id]
                    HomeSmall(homeTime(recent.end)+" · "+if(bill!=null)"已确认外部充电" else "充入来源以详情为准")
                    Row(Modifier.fillMaxWidth()){
                        HomeMetric("实测充入",homeNum(recent.chargeAh,2)+" Ah",Modifier.weight(1f))
                        HomeMetric("电池侧电量",homeNum(recent.chargeWh/1000,3)+" kWh",Modifier.weight(1f))
                        HomeMetric("实付费用",bill?.actualPaid?.let{"¥"+homeNum(it,2)}?:"—",Modifier.weight(1f))
                    }
                    HomeSmall("有效时长 "+homeDuration(recent.seconds)+" · SOC ${recent.startSoc}% → ${recent.endSoc}%")
                    if(recent.gapEnd||recent.evidence?.chargeProof?.let{it.gaps>0||it.inferred}==true)HomeSmall("含未知 / 推定续接 · 详见记录",MetricTone.ORANGE)
                }
            }
        }
        DeviceLink("查看动态续航与能量",tag="home-energy",onClick=onEnergy)

        if(data.d.overlayStatus.isNotEmpty())HomeSmall(data.d.overlayStatus)
    }
}
