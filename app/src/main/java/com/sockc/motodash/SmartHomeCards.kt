package com.sockc.motodash

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Presentation-only projections. In particular, a persisted open charge is not proof of a live
 * charging connection, and historical observations never feed the energy or range engines. */
internal object SmartHomeCardsPresentation {
    fun activeRide(data:HomeData):SessionRecord? =
        listOfNotNull(data.trip,data.d.tripLive,data.d.session).firstOrNull {
            data.pack!=null&&it.pack==data.pack&&it.kind==SessionKind.RIDE
        }

    fun activeCharge(data:HomeData):SessionRecord? =
        listOfNotNull(data.liveCharge,data.d.session).firstOrNull {
            data.pack!=null&&it.pack==data.pack&&it.kind==SessionKind.CHARGE&&it.evidence?.chargeProof?.open==true
        }

    fun chargeCheckpoint(data:HomeData):SessionRecord? {
        val latest=data.rows.filter{data.pack!=null&&it.pack==data.pack}.maxByOrNull{it.end}
        return latest?.takeIf{it.kind==SessionKind.CHARGE&&it.qualified&&it.evidence?.chargeProof?.open==true}
    }

    private fun scoped(data:HomeData,row:SessionRecord)=data.pack!=null&&(data.assetScoped||row.pack==data.pack)

    fun lastRide(data:HomeData):SessionRecord? {
        val activeIds=listOfNotNull(data.trip,data.d.tripLive,data.d.session).map{it.id}.toSet()
        return data.rows.filter{scoped(data,it)&&it.kind==SessionKind.RIDE&&it.qualified&&it.id !in activeIds}
            .maxWithOrNull(compareBy<SessionRecord>{it.end}.thenBy{it.start})
    }

    fun today(data:HomeData,now:Long)=SessionStats.day(
        data.rows.filter{scoped(data,it)&&it.kind==SessionKind.RIDE&&it.qualified}.distinctBy{it.id},now,false)
}

/** The same selected ride is used by the home cards and the full detail navigation. */
internal fun smartHomeLastRide(data:HomeData):SessionRecord?=SmartHomeCardsPresentation.lastRide(data)

private fun amount(n:Double?,unit:String,digits:Int=1):String =
    n?.takeIf{it.isFinite()}?.let{homeNum(it,digits)+" "+unit}?:"—"
private fun percent(n:Int?)=n?.takeIf{it in 0..100}?.let{"$it%"}?:"—"
private fun minutes(s:Double?)=amount(s?.takeIf{it>=0}?.div(60),"min",1)
private fun remaining(a:Double?)=amount(a,"Ah",2)
private fun pair(soc:Int?,ah:Double?)=percent(soc)+" · "+remaining(ah)
private fun source(data:HomeData):String = when{
    data.speed==null->"速度暂无有效数据"
    data.speedEstimated->"预估时速（不计入统计）"
    data.d.speedSource==SpeedSource.VEHICLE->"原车蓝牙"
    data.d.speedSource==SpeedSource.GPS->"GPS"
    data.d.speedSource==SpeedSource.FUSED->"融合定位"
    else->"速度来源待确认"
}
@Composable private fun CardNote(text:String,tone:MetricTone=MetricTone.MUTED){
    Text(text,fontSize=11.sp,color=metricToneColor(tone))
}
@Composable private fun HomeRecordCard(title:String,tag:String,action:()->Unit,content:@Composable ColumnScope.()->Unit){
    Card(Modifier.fillMaxWidth().testTag(tag).clickable(onClick=action),shape=RoundedCornerShape(14.dp),
        colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface)){
        Column(Modifier.fillMaxWidth().padding(horizontal=10.dp,vertical=7.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text(title,Modifier.weight(1f),fontSize=15.sp,fontWeight=FontWeight.SemiBold)
                Text("›",fontSize=18.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            content()
        }
    }
}
@Composable private fun HomeFields(vararg fields:Pair<String,String>){
    fields.toList().chunked(2).forEach{row->
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            row.forEach{(label,value)->
                Column(Modifier.weight(1f).padding(vertical=2.dp)){
                    Text(label,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(value,fontSize=14.sp,fontWeight=FontWeight.Medium)
                }
            }
            if(row.size==1)Spacer(Modifier.weight(1f))
        }
    }
}

@Composable internal fun SmartHomeRideCard(data:HomeData,showCore:Boolean=true,onRide:()->Unit){
    val record=SmartHomeCardsPresentation.activeRide(data)
    val b=data.battery
    HomeRecordCard("本次骑行","home-ride-active",onRide){
        // Current values and session accumulators are independent. A lost speed sample never
        // resets or replaces any accumulated metric.
        if(showCore)HomeFields(source(data) to amount(data.speed,"km/h",0),"电池功率" to amount(b?.power?.div(1000.0),"kW",2))
        if(record==null){CardNote("暂无活动骑行记录");return@HomeRecordCard}
        if(b==null)CardNote("BMS 实时数据未就绪 · 保留已记录的骑行数据",MetricTone.ORANGE)
        val t=RideStatistics.time(record)
        val measured=record.seconds.takeIf{it.isFinite()&&it>0}!=null
        HomeFields("记录里程" to amount(record.km.takeIf{measured},"km",2),
            "已记录时长" to minutes(t.observed),
            "有效配对移动" to minutes(t.moving),
            "已确认静止" to minutes(t.stationary),
            "速度未配对" to minutes(t.unpaired),
            "BMS 未观测" to minutes(t.bmsMissing),
            "平均移动时速" to amount(record.averageKmh,"km/h",1),
            "最高有效速度" to amount(record.maxSpeed.takeIf{measured&&it>0&&(record.estimatedSeconds?:0.0)==0.0},"km/h",0),
            "实测放出" to remaining(record.dischargeAh.takeIf{measured}),
            "实测回充" to remaining(record.chargeAh.takeIf{measured}),
            "实测净耗" to remaining(record.netAh.takeIf{measured}),
            "净耗电量" to amount(record.netWh.takeIf{measured}?.div(1000),"kWh",3),
            "净电耗" to amount(record.consumption,"Wh/km",1),
            "电效" to amount(record.kmPerAh,"km/Ah",2))
        record.samplingLabel?.let{CardNote(it,MetricTone.ORANGE)}
        CardNote("配对时间与实测量沿用骑行统计口径；未配对不视为静止。")
    }
}

private data class SmartHomeParkingEvidence(val observed:ParkingObservation?,val suspiciousCount:Int?)
private data class HomeParkingState(val recordId:String?=null,val loading:Boolean=false,
    val failure:Boolean=false,val evidence:SmartHomeParkingEvidence?=null)
private val LocalHomeParking=compositionLocalOf<HomeParkingState?>{null}

/** Only a bounded stored window is read. Depend on an actual current BMS sample bucket during
 * the five-minute observation window, rather than register a timer or prolong the connection. */
@Composable private fun rememberHomeParking(data:HomeData,record:SessionRecord?):HomeParkingState{
    val ctx=LocalContext.current
    if(record==null)return HomeParkingState()
    val others=remember(record.id,data.history.rows,data.d.session?.id,data.d.session?.start,data.d.tripLive?.id,data.d.tripLive?.start,data.trip?.id,data.trip?.start){
        (data.history.rows+data.rows+listOfNotNull(data.d.session,data.d.tripLive,data.trip)).distinctBy{it.id}
    }
    val limit=ParkingObservation.limit(record,others)
    val sampleAge=(android.os.SystemClock.elapsedRealtime()-data.d.batteryAt).takeIf{data.d.batteryAt>0&&it in 0..3000}
    val liveStamp=sampleAge?.let{System.currentTimeMillis()-it}?.takeIf{data.battery!=null&&record.pack==data.pack&&it>=record.end}
    val bucket=liveStamp?.let{((it-record.end)/60000).coerceIn(0,5)}?:-1
    val key=Triple(record.id,record.end,record.pack)
    var value by remember(key,limit,bucket){mutableStateOf<HomeParkingState>(HomeParkingState(record.id,true))}
    LaunchedEffect(key,limit,bucket){
        value=withContext(Dispatchers.IO){
            runCatching{
                if(limit<=record.end)SmartHomeParkingEvidence(null,null) else {
                    val window=HistoryWindow(record.end,limit)
                    val samples=mutableListOf<CanonicalLogSample>()
                    BmsArchiveStore.visitCanonicalTelemetry(ctx,record.pack,window){samples+=it}
                    val observed=ParkingObservation.find(record.end,limit,samples)
                    val suspicious=runCatching{
                        BmsArchiveStore.anomalies(ctx,record.pack,window,others,record.id,includeLive=false)
                            .sumOf{a->a.selectedJumps.count{it.likelyCalibration}}
                    }.getOrNull()
                    SmartHomeParkingEvidence(observed,suspicious)
                }
            }.fold({HomeParkingState(record.id,evidence=it)},{HomeParkingState(record.id,failure=true)})
        }
    }
    return value
}
@Composable internal fun SmartHomeParkingProvider(data:HomeData,showEvidence:Boolean=true,content:@Composable ()->Unit){
    val evidence=if(showEvidence)rememberHomeParking(data,smartHomeLastRide(data)) else HomeParkingState()
    CompositionLocalProvider(LocalHomeParking provides evidence){content()}
}
@Composable private fun parkingState(data:HomeData,record:SessionRecord?):HomeParkingState {
    val shared=LocalHomeParking.current
    return if(shared!=null&&shared.recordId==record?.id)shared else rememberHomeParking(data,record)
}
private fun parkingDifference(r:SessionRecord,p:ParkingObservation?):Double?=
    r.evidence?.lastAh?.takeIf{it.isFinite()}?.let{end->p?.last?.remaining?.minus(end)}

@Composable internal fun SmartHomeParkingCard(data:HomeData,onRide:()->Unit){
    val ride=smartHomeLastRide(data)
    val loaded=parkingState(data,ride)
    HomeRecordCard("停车后余量观察","home-parking",onRide){
        if(ride==null){CardNote("暂无可关联的已结束骑行");return@HomeRecordCard}
        CardNote(homeTime(ride.end)+" · 关联最近一次骑行")
        HomeFields("骑行开始 SOC / Ah" to pair(ride.startSoc,ride.evidence?.firstAh),
            "骑行结束 SOC / Ah" to pair(ride.endSoc,ride.evidence?.lastAh))
        val p=loaded.evidence?.observed
        when{
            loaded.loading->CardNote("读取已有停车采样…")
            loaded.failure->CardNote("停车采样读取失败",MetricTone.ORANGE)
            p==null->CardNote("未观测到连续有效停车采样，不补算。")
            else->{
                HomeFields("停车首次有效 SOC / Ah" to pair(p.first.soc,p.first.remaining),
                    "停车稳定后 SOC / Ah" to pair(p.last.soc,p.last.remaining),
                    "稳定后较骑行结束余量差" to remaining(parkingDifference(ride,p)),
                    "停车观察段余量差" to remaining(p.last.remaining-p.first.remaining),
                    "停车前/稳定后总压" to (amount(ride.evidence?.lastV,"V",2)+" → "+amount(p.last.voltage,"V",2)),
                    "停车观察段总压变化" to amount(p.last.voltage-p.first.voltage,"V",2))
                CardNote(homeTime(p.first.at)+" → "+homeTime(p.last.at)+" · ${p.samples} 个有效采样")
            }
        }
        loaded.evidence?.suspiciousCount?.takeIf{it>0}?.let{CardNote("疑似容量修正 $it 次 · 仅观测，不计入耗电",MetricTone.ORANGE)}
        CardNote("仅回看骑行结束后5分钟的已保存证据；余量差不是实测耗电。")
    }
}

@Composable internal fun SmartHomeChargeCard(data:HomeData,onCharge:()->Unit){
    val active=SmartHomeCardsPresentation.activeCharge(data)
    val record=active?:SmartHomeCardsPresentation.chargeCheckpoint(data)
    val paused=record?.evidence?.chargeProof?.phase==ChargePhase.PAUSED
    val b=data.battery
    val live=active!=null&&b!=null
    val c=LocalContext.current
    val rate=remember(c){c.getSharedPreferences("motodash",android.content.Context.MODE_PRIVATE).getString("electricity_price",null)
        ?.toDoubleOrNull()?.takeIf{it.isFinite()&&it in 0.0..1000.0}}
    HomeRecordCard(if(paused)"充入暂停 · 待确认" else "本次充入记录","home-charge-active",onCharge){
        if(record==null){CardNote("暂无已记录的活动充入会话");return@HomeRecordCard}
        val confirmed=record.id in data.bills
        CardNote(when{
            active==null->"历史检查点 · 当前充入状态待确认"
            !live->"实时数据过期 · 保留已记录的会话"
            confirmed->"已确认外部充电"
            else->"已观测充入会话 · 外部来源待确认"
        },if(live)MetricTone.MUTED else MetricTone.ORANGE)
        val partIds=ChargeContinuity.rawIds(record).toSet()
        val raw=(listOfNotNull(data.d.session)+data.rows).filter{it.pack==record.pack&&it.id in partIds}.distinctBy{it.id}
        val breakdown=remember(record,raw){ChargeContinuity.breakdown(record,raw.ifEmpty{listOf(record)})}
        val measured=record.seconds.isFinite()&&record.seconds>0
        val showLive=b.takeIf{live}
        HomeFields("充入功率" to amount(showLive?.power?.takeIf{it<0}?.let{-it/1000.0},"kW",2),
            "充入电流" to amount(showLive?.current?.takeIf{it<0}?.let{-it},"A",2),
            "开始 SOC / Ah" to pair(record.startSoc,record.evidence?.firstAh),
            (if(live)"当前 SOC / Ah" else "末次观测 SOC / Ah") to
                if(showLive!=null)pair(showLive.soc,showLive.remaining) else pair(record.endSoc,record.evidence?.lastAh),
            "实测充入" to amount(record.chargeAh.takeIf{measured},"Ah",3),
            "实测电量" to amount(record.chargeWh.takeIf{measured}?.div(1000),"kWh",3),
            "有效充电时长" to minutes(breakdown.measuredSeconds),
            "记录总历时" to minutes(breakdown.wallSeconds),
            "暂停时长" to minutes(breakdown.persistedPauseSeconds),
            "离线时长（已记录）" to minutes(breakdown.persistedOfflineSeconds),
            "未积分时间（含暂停/缺失）" to minutes(breakdown.missingSeconds),
            "计数恢复（非实测）" to amount(breakdown.recoveredAh,"Ah",3),
            "未验证计数参考" to amount(breakdown.referenceAh,"Ah",3),
            "未确认缺口" to (breakdown.unknownGaps.toString()+" 段").takeIf{breakdown.phase!=null}.orEmpty().ifBlank{"—"})
        val estimate=if(live&&!paused&&confirmed&&!data.speedEstimated&&data.speed?.let{it in 0.0..0.5}==true)
            ChargingEstimate.compute(showLive,data.speed,data.display) else null
        val eta=estimate?.constantCurrentMinutes?.let{"约 ${it/60}h ${it%60}min"}?:"—"
        val fee=rate?.let{v->record.chargeWh.takeIf{measured}?.div(1000)?.times(v)}
        HomeFields("按当前电流估算充满" to eta,"电池侧费用参考" to (fee?.let{"¥"+homeNum(it,2)}?:"—"))
        if(estimate!=null)CardNote("电流后期可能下降，预计时间仅参考。")
        if(!confirmed)CardNote("未确认来源不等同外部充电；骑行动能回收另见骑行记录。")
        CardNote("电池侧实测与计数恢复独立，不作为电网账单。")
    }
}

@Composable internal fun SmartHomeCapacityCard(data:HomeData,onCapacity:()->Unit){
    val pack=data.pack?:return
    val c=LocalContext.current
    val all by AdvancedStore.state.collectAsState()
    // Existing detector checkpoint after process restart; no activation or sample requests.
    LaunchedEffect(pack){withContext(Dispatchers.IO){AdvancedStore.load(c,pack)}}
    val run=all[pack]?.run?.takeIf{!it.finished}?:return
    val live=data.battery!=null
    val measured=run.totals.seconds.takeIf{it.isFinite()&&it>0}!=null
    HomeRecordCard(if(run.charge)"充电容量检测" else "放电容量检测","home-capacity-active",onCapacity){
        CardNote(if(live)"检测已开启 · 等待现有采集" else "检测保留 · 离线等待恢复",if(live)MetricTone.MUTED else MetricTone.ORANGE)
        val ratio=if(measured&&run.rated.isFinite()&&run.rated>0)run.netAh/run.rated*100 else null
        HomeFields("实测净容量" to remaining(run.netAh.takeIf{measured}),
            "占额定容量" to (ratio?.let{homeNum(it,1)+"%"}?:"—"),
            "开始 SOC / Ah" to pair(run.startSoc,run.startAh),
            "末次观测 SOC / Ah" to pair(run.endSoc,run.endAh),
            "实测时间覆盖率" to run.coverage.takeIf{run.end>run.start}?.let{homeNum(it*100,1)+"%"}.orEmpty().ifBlank{"—"},
            "未确认缺口" to (run.unresolvedGaps.toString()+" 段"))
        CardNote("未观测时段不补算 · 仅正常使用，无需刻意放电。")
    }
}

@Composable internal fun SmartHomeTodayCard(data:HomeData,onRide:()->Unit){
    val now=System.currentTimeMillis()
    val day=java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
    val rows=remember(data.rows,data.pack,data.assetScoped,day){SmartHomeCardsPresentation.today(data,now)}
    val totals=remember(rows){SessionStats.totals(rows)}
    val summary=remember(rows){RideStatistics.summarize(rows)}
    HomeRecordCard("今日骑行","home-ride-summary",onRide){
        if(!data.history.loaded||data.history.error!=null)CardNote(data.history.error?:"正在读取历史…")
        else if(data.pack==null)CardNote("尚未选择电池")
        else if(rows.isEmpty())CardNote("今日暂无已记录骑行")
        else{
            HomeFields("骑行次数" to "${rows.size} 次","累计里程" to amount(totals.km,"km",2),
                "累计净耗 Ah" to amount(summary.netAh,"Ah",2),
                "累计净耗 kWh" to amount((totals.discharged-totals.returned)/1000,"kWh",3),
                "有效平均电耗" to amount(totals.whPerKm,"Wh/km",1))
            if(summary.ahCount<rows.size)CardNote("净容量仅涵盖 ${summary.ahCount}/${rows.size} 条具有实测容量的记录",MetricTone.ORANGE)
            if(rows.any{it.estimatedMetrics})CardNote("含部分采样 · 详见历史记录",MetricTone.ORANGE)
        }
    }
}

@Composable internal fun SmartHomeRecentCard(data:HomeData,onRide:()->Unit){
    val r=smartHomeLastRide(data)
    val loaded=parkingState(data,r)
    HomeRecordCard("最近一次骑行","home-recent-ride",onRide){
        if(r==null){
            CardNote(if(!data.history.loaded)"正在读取历史…" else if(data.history.error!=null)"历史读取失败" else "暂无已保存骑行")
            return@HomeRecordCard
        }
        CardNote(homeTime(r.start)+" → "+homeTime(r.end))
        HomeFields("骑行里程" to amount(r.km,"km",2),
            "净耗容量" to remaining(r.netAh),
            "平均净电耗" to amount(r.consumption,"Wh/km",1),
            "开始 SOC / Ah" to pair(r.startSoc,r.evidence?.firstAh),
            "结束 SOC / Ah" to pair(r.endSoc,r.evidence?.lastAh),
            "停车稳定后较结束余量差" to remaining(parkingDifference(r,loaded.evidence?.observed)))
        when{
            loaded.loading->CardNote("读取已保存的停车观察…")
            loaded.failure->CardNote("停车观察读取失败",MetricTone.ORANGE)
            loaded.evidence?.observed==null->CardNote("停车容量变化未观测")
            else->CardNote("停车余量变化仅为观测差，不计入净耗")
        }
        r.samplingLabel?.let{CardNote(it,MetricTone.ORANGE)}
    }
}

/** Compact summary for a recent, qualified, persisted completion. No synthetic session. */
@Composable internal fun SmartHomeCompletionCard(record:SessionRecord,data:HomeData,onDetails:()->Unit){
    val charge=record.kind==SessionKind.CHARGE
    val measured=record.seconds.isFinite()&&record.seconds>0
    val c=LocalContext.current
    val rate=remember(c){c.getSharedPreferences("motodash",android.content.Context.MODE_PRIVATE).getString("electricity_price",null)?.toDoubleOrNull()?.takeIf{it.isFinite()&&it in 0.0..1000.0}}
    HomeRecordCard(if(charge)"本次充电总结" else "本次骑行总结",if(charge)"home-completed-charge" else "home-completed-ride",onDetails){
        CardNote(homeTime(record.end))
        if(charge){
            HomeFields("记录充入" to amount(record.chargeAh.takeIf{measured},"Ah",3),
                "记录电量" to amount(record.chargeWh.takeIf{measured}?.div(1000),"kWh",3),
                "有效时长" to minutes(record.seconds.takeIf{measured}),
                "电池侧费用参考" to (rate?.let{v->record.chargeWh.takeIf{measured}?.div(1000)?.times(v)}?.let{"¥"+homeNum(it,2)}?:"—"))
        }else{
            HomeFields("记录里程" to amount(record.km.takeIf{measured},"km",2),"有效时长" to minutes(record.seconds.takeIf{measured}),
                "实测净耗" to remaining(record.netAh.takeIf{measured}),"净耗电量" to amount(record.netWh.takeIf{measured}?.div(1000),"kWh",3))
        }
    }
}
