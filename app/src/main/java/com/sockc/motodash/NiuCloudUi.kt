package com.sockc.motodash

import android.content.Context
import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Revalidate the service state at completion as well as on Compose cancellation.
 * A newly started BMS monitor can veto even before the next UI recomposition. */
internal fun cloudAdmitted(c:Context,scope:NiuCloudScope,revision:Long):Boolean{
    val d=MonitorService.data.value
    if(!MonitorService.phoneVisible.value||NiuCloudPolicy.blocks(d,UnifiedEnergy.live(d,UnifiedEnergy.pack(d),SystemClock.elapsedRealtime())!=null,MonitorService.hasConnectionTarget.value))return false
    if(AssetCatalogService.revision.value!=revision||AssetOperationFence.blocksConnections()||AssetControlledMigration.connectionBlocked(c))return false
    // Revision is only a fence, not identity. Recheck the exact selected installation
    // and monitored battery from the current immutable capture projection.
    return NiuCloudScope.current(c,d)==scope&&AssetCatalogService.revision.value==revision&&!AssetOperationFence.blocksConnections()
}
@Composable internal fun rememberNiuCloudBinding(s:NiuCloudScope?):NiuCloudBinding?{
    val c=LocalContext.current
    val revision by NiuCloudStore.revision.collectAsState()
    val value by produceState<Pair<Long,NiuCloudBinding?>?>(null,s,revision){
        value=revision to withContext(Dispatchers.IO){
            if(s==null)return@withContext null
            fun currentScope():Boolean{
                return NiuCloudScope.current(c,MonitorService.data.value)==s
            }
            if(!currentScope())return@withContext null
            NiuCloudStore.read(c,s,::currentScope)?.also{NiuCloudRuntime.restore(c,it)}
        }
    }
    return value?.takeIf{it.first==revision}?.second?.takeIf{it.matches(s)}
}
@Composable internal fun rememberNiuCloudHome(scope:NiuCloudScope?,bmsBlocked:Boolean):HomeCloudPresentation?{
    val c=LocalContext.current
    val target by MonitorService.hasConnectionTarget.collectAsState()
    val phaseFlow=remember{MonitorService.data.map{it.bmsLink}.distinctUntilChanged()}
    val phase by phaseFlow.collectAsState(initial=MonitorService.data.value.bmsLink)
    val blocked=bmsBlocked||(if(phase==BmsLinkState.UNSPECIFIED)target else phase.blocksCloud)
    val visible by MonitorService.phoneVisible.collectAsState()
    val catalogRevision by AssetCatalogService.revision.collectAsState()
    val binding=rememberNiuCloudBinding(scope)
    val states by NiuCloudRuntime.states.collectAsState()
    var wasBlocked by remember(scope){mutableStateOf(false)}
    var retreatWall by remember(scope){mutableLongStateOf(0L)}
    var retreatElapsed by remember(scope){mutableLongStateOf(0L)}
    val currentAllowed by rememberUpdatedState(visible&&!blocked&&scope!=null&&binding!=null)
    LaunchedEffect(scope,binding,visible,blocked,catalogRevision){
        if(blocked){wasBlocked=true;return@LaunchedEffect}
        if(wasBlocked){
            // A previous cloud charging report is not a new observation after a BMS
            // connection. SOC may fall back immediately; animation waits for a
            // report from this genuinely offline interval.
            retreatWall=System.currentTimeMillis()
            retreatElapsed=SystemClock.elapsedRealtime()
            wasBlocked=false
        }
        val b=binding?:return@LaunchedEffect
        val s=scope?:return@LaunchedEffect
        if(!visible||!b.automatic)return@LaunchedEffect
        val hold=if(retreatElapsed>0L)(retreatElapsed+15_000L-SystemClock.elapsedRealtime()).coerceAtLeast(0L)else 0L
        delay(maxOf(1200L,hold))
        val expectedRevision=catalogRevision
        fun admitted()=currentAllowed&&cloudAdmitted(c,s,expectedRevision)
        while(admitted()){
            val due=NiuCloudRuntime.due(b)
            if(due==Long.MAX_VALUE)break
            if(due>0)delay(due)
            if(!admitted())break
            NiuCloudRuntime.request(c,b,::admitted)
            NiuCloudRuntime.awaitIdle(b)
            if(NiuCloudRuntime.due(b)==0L)delay(1000L)
        }
    }
    val shown=if(visible&&!blocked&&binding!=null)NiuCloudRuntime.presentation(binding,states[binding.generation])else null
    return shown?.let{p->
        if(wasBlocked||!HomeCloudChargePolicy.afterRetreat(p.charge,retreatWall))
            p.copy(charge=p.charge.copy(cached=true)) else p
    }
}

internal fun cloudClock(at:Long?)=at?.let{SimpleDateFormat("MM-dd HH:mm:ss",Locale.getDefault()).format(Date(it))}?:"—"
internal fun cloudAge(at:Long?)=at?.let{val age=System.currentTimeMillis()-it;if(age<0)"未知"else "${age/60000} 分 ${(age/1000)%60} 秒"}?:"未知"
internal fun cloudDuration(ms:Long?)=ms?.takeIf{it>=0}?.let{if(it<1000)"${it} ms" else String.format(Locale.ROOT,"%.2f 秒",it/1000.0)}?:"—"
internal fun cloudRefreshError(code:String?)=when(code){"upstream_unavailable"->"上游暂不可用";"upstream_retry"->"上游退避中";"refresh_pending"->"等待更新";"upstream_auth"->"上游授权失效";"vehicle_changed"->"车辆归属变化";else->"—"}
internal fun cloudFlag(v:Boolean?,yes:String,no:String)=when(v){true->yes;false->no;null->"—"}
internal fun cloudValue(v:Number?,suffix:String="")=v?.let{"$it$suffix"}?:"—"

internal fun cloudRawMetric(raw:Double?,km:Double?=null):String{
    fun clean(n:Double)=java.math.BigDecimal.valueOf(n).stripTrailingZeros().toPlainString()
    return when{km!=null->clean(km)+" km";raw!=null->clean(raw)+"（单位待核对）";else->"—"}
}
internal fun cloudKm(value:Double?):String=value?.takeIf{it.isFinite()&&it>=0}?.let{
    java.math.BigDecimal.valueOf(it).setScale(2,java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()+" km"
}?:"—"
internal fun cloudRideTime(seconds:Long?):String=seconds?.takeIf{it>=0}?.let{
    if(it>=3600) "${it/3600}小时${it%3600/60}分${it%60}秒" else "${it/60}分${it%60}秒"
}?:"—"
internal fun cloudTotalKm(read:NiuCloudRead?)=read?.mileageTotalKm?:read?.mileageTotalRaw?.takeIf{read.mileageProvenance=="ride_stats_raw"}?.div(1000.0)
@Composable private fun CloudSection(title:String,content:@Composable ColumnScope.()->Unit){
    Card(Modifier.fillMaxWidth(),shape=MaterialTheme.shapes.large,
        colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surfaceVariant.copy(alpha=.72f))){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
            Text(title,style=MaterialTheme.typography.titleSmall)
            content()
        }
    }
}
@Composable private fun CloudMetricGrid(items:List<Pair<String,String>>,color:androidx.compose.ui.graphics.Color){
    items.chunked(2).forEach{row->
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)){
            row.forEach{(label,value)->
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                    Text(label,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(value,style=MaterialTheme.typography.titleMedium,color=color)
                }
            }
            if(row.size==1)Spacer(Modifier.weight(1f))
        }
    }
}
@Composable internal fun NiuCloudVehicleSummary(read:NiuCloudRead?,cached:Boolean,slot:String?,soc:Int?,source:String,bound:Boolean,run:VehicleRunDisplay?=null){
    val now=System.currentTimeMillis()
    val stale=rememberCloudTimestampStale(read?.reportAt,HomeHudSocPolicy.FRESH_MS,cached)
    val historical=stale||run?.historical==true||run?.state==VehicleRunState.UNKNOWN
    val muted=MaterialTheme.colorScheme.onSurfaceVariant
    val color=if(historical)muted else MaterialTheme.colorScheme.onSurface
    val socTone=when(source){
        "BMS 实时"->androidx.compose.ui.graphics.Color(0xff28b98a)
        "云端"->androidx.compose.ui.graphics.Color(0xff479bdd)
        else->muted
    }
    val runTitle=run?.state?.title?:cloudFlag(read?.acc,"通电","未通电")
    val link=if(!bound)"未绑定" else if(read==null)"等待数据" else if(historical)"历史车况" else "已绑定"
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Column(Modifier.weight(1f)){
                Text(read?.model?.takeIf{it.isNotBlank()}?:"云端车辆",style=MaterialTheme.typography.titleLarge,modifier=Modifier.testTag("cloud-overview-title"))
                Text(if(read==null)link else "$link · 上报 ${cloudClock(read.reportAt)}",style=MaterialTheme.typography.bodySmall,color=muted)
            }
            Surface(shape=MaterialTheme.shapes.small,color=MaterialTheme.colorScheme.secondaryContainer){
                Text(runTitle,Modifier.padding(horizontal=9.dp,vertical=5.dp),style=MaterialTheme.typography.labelMedium,color=color)
            }
        }
        CloudSection("动力电池"){
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f)){
                    Text("当前电量 · $source",style=MaterialTheme.typography.labelMedium,color=muted)
                    Text(soc?.let{"$it%"}?:"—",style=MaterialTheme.typography.headlineLarge,color=socTone,modifier=Modifier.testTag("cloud-hero-soc"))
                }
                Column(Modifier.weight(1f)){
                    Text("云端预计续航",style=MaterialTheme.typography.labelMedium,color=muted)
                    Text(cloudKm(read?.rangeRaw),style=MaterialTheme.typography.titleMedium,color=color)
                }
            }
            LinearProgressIndicator(progress={(soc?:0).coerceIn(0,100)/100f},modifier=Modifier.fillMaxWidth(),color=socTone,trackColor=MaterialTheme.colorScheme.surface)
            if(read!=null)CloudMetricGrid(buildList{
                if(read.a?.connected==true||slot=="A")add("A 仓" to cloudValue(read.a?.soc,"%"))
                if(read.b?.connected==true||slot=="B"||read.b?.soc!=null)add("B 仓" to cloudValue(read.b?.soc,"%"))
                add("中控电量" to cloudValue(read.controllerSoc,"%"))
            },color)
        }
        CloudSection("车辆状态"){
            CloudMetricGrid(buildList{
                add("车辆在线" to cloudFlag(read?.online,"在线","离线"))
                add("车锁" to cloudFlag(read?.locked,"已锁定","未锁定"))
                add("充电" to cloudFlag(read?.charging,"充电中","未充电"))
                add("车辆状态" to runTitle)
                read?.frontRaw?.let{add("前胎压原值" to cloudRawMetric(it))}
                read?.rearRaw?.let{add("后胎压原值" to cloudRawMetric(it))}
            },color)
        }
        CloudSection("云端骑行统计"){
            val rideStamp=read?.mileageQueriedAt
            val rideColor=if(rideStamp==null||now-rideStamp !in 0L..7_200_000L)muted else MaterialTheme.colorScheme.onSurface
            CloudMetricGrid(buildList{
                add("累计里程" to cloudKm(cloudTotalKm(read)))
                add("最近骑行距离" to cloudKm(read?.lastRideDistanceM?.div(1000.0)))
                add("最近骑行耗时" to cloudRideTime(read?.lastRideDurationSeconds))
                read?.mileageTodayKm?.let{add("今日里程" to cloudKm(it))}
            },rideColor)
            Text(rideStamp?.let{"查询："+cloudClock(it)+" · 云端历史统计"}?:"暂无骑行统计 · 可在 Telegram 查询骑行统计后刷新车况",style=MaterialTheme.typography.bodySmall,color=muted)
        }
        if(read!=null)CloudSection("数据来源与时间"){
            Text("NIU-Monitor · "+if(cached)"本机历史缓存" else if(read.serverCacheHit==true)"服务器缓存" else "云端快照",style=MaterialTheme.typography.bodySmall,color=muted)
            Text("车辆上报：${cloudClock(read.reportAt)} · ${cloudAge(read.reportAt)}",style=MaterialTheme.typography.bodySmall)
            Text("电池上报：${cloudClock(read.compartment(slot?:"A")?.reportedAt)}"+if(read.compartment(slot?:"A")?.reportedAt==null)" · 同车况快照参考" else "",style=MaterialTheme.typography.bodySmall)
            Text("查询：${cloudClock(read.queryAt)} · ${cloudDuration(read.clientResponseMs)}",style=MaterialTheme.typography.bodySmall)
            if(read.mileageTotalRaw!=null||read.mileageTodayRaw!=null||read.mileageTotalKm!=null||read.mileageTodayKm!=null)
                Text("里程来源：${read.mileageProvenance?:"未知"} · 上报 ${cloudClock(read.mileageReportedAt)} · 查询 ${cloudClock(read.mileageQueriedAt)}",style=MaterialTheme.typography.bodySmall)
            if(read.serverRefreshing==true)Text("服务器正在更新 · 保留快照",style=MaterialTheme.typography.bodySmall)
            read.serverRefreshError?.let{Text(cloudRefreshError(it),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)}
            run?.let{Text(it.detail(),style=MaterialTheme.typography.bodySmall,color=muted,modifier=Modifier.testTag("cloud-run-state"))}
        }
    }
}
@Composable internal fun NiuCloudDetails(scope:NiuCloudScope?,bmsBlocked:Boolean,live:Boolean){
    val c=LocalContext.current
    val target by MonitorService.hasConnectionTarget.collectAsState()
    val d by MonitorService.data.collectAsState()
    val blocked=bmsBlocked||NiuCloudPolicy.blocks(d,live,target)
    val visible by MonitorService.phoneVisible.collectAsState()
    val catalogRevision by AssetCatalogService.revision.collectAsState()
    val binding=rememberNiuCloudBinding(scope)
    val states by NiuCloudRuntime.states.collectAsState()
    val state=binding?.let{states[it.generation]}
    val read=state?.read
    val pack=if(AssetCaptureRuntime.ENABLED)UnifiedEnergy.pack(d)else d.pack?:d.chosen?.let(SessionStore::pack)
    val raw=UnifiedEnergy.live(d,UnifiedEnergy.pack(d),SystemClock.elapsedRealtime()).takeIf{live}
    val stored by produceState<Pair<String?,OfflineBattery?>?>(null,scope,pack,live,d.bmsFamily){
        value=pack to if(scope!=null&&pack!=null&&!live)withContext(Dispatchers.IO){BatterySnapshotStore.read(c,pack,d.bmsFamily)}else null
    }
    val allowed=scope!=null&&!blocked&&visible
    val currentAllowed by rememberUpdatedState(allowed)
    var showEditor by remember(scope){mutableStateOf(false)}
    var unlink by remember(scope){mutableStateOf(false)}
    var refresh by remember(scope){mutableIntStateOf(0)}
    var handledRefresh by remember(scope){mutableIntStateOf(0)}
    var manualRunning by remember(scope){mutableStateOf(false)}
    var automatic by remember(binding){mutableStateOf(binding?.automatic?:true)}
    var interval by remember(binding){mutableStateOf((binding?.interval?:60).toString())}
    var note by remember(scope){mutableStateOf<String?>(null)}
    val work=rememberCoroutineScope()
    // Display the shared monotonic cooldown locally; no network polling.
    val manualHold by produceState(0L,binding,state,visible){
        val b=binding?:return@produceState
        while(visible){
            value=NiuCloudRuntime.due(b,true)
            if(value==0L||value==Long.MAX_VALUE)break
            delay(minOf(value,1000L))
        }
        if(!visible)value=0L
    }
    if(scope==null){
        Text("请先确认当前车辆与安装电池；旧版需保存原车和 BMS 连接。",fontSize=12.sp)
        return
    }
    LaunchedEffect(refresh,binding,allowed,catalogRevision){
        val b=binding?:return@LaunchedEffect
        if(refresh<=handledRefresh)return@LaunchedEffect
        handledRefresh=refresh
        if(!allowed)return@LaunchedEffect
        val expectedRevision=catalogRevision
        manualRunning=true
        try{
            val deadline=SystemClock.elapsedRealtime()+30_000L
            fun admitted()=currentAllowed&&cloudAdmitted(c,scope,expectedRevision)
            repeat(4){index->
                if(!admitted())return@LaunchedEffect
                val due=NiuCloudRuntime.due(b,true)
                if(due==Long.MAX_VALUE||due>0&&SystemClock.elapsedRealtime()+due>deadline)return@LaunchedEffect
                if(due>0)delay(due)
                if(!admitted())return@LaunchedEffect
                NiuCloudRuntime.request(c,b,::admitted,manual=true)
                NiuCloudRuntime.awaitIdle(b)
                if(!NiuCloudRuntime.pending(b)||index==3||SystemClock.elapsedRealtime()>=deadline)return@LaunchedEffect
            }
        }finally{manualRunning=false}
    }
    var expanded by remember(scope){mutableStateOf(false)}
    var configExpanded by remember(scope){mutableStateOf(false)}
    var controlsExpanded by remember(scope){mutableStateOf(false)}
    Column(Modifier.fillMaxWidth().testTag("niu-cloud-details"),verticalArrangement=Arrangement.spacedBy(6.dp)){
        val soc=NiuCloudRuntime.soc(binding,state)
        val older=stored?.takeIf{!live&&it.first==pack}?.second?.takeIf{it.battery.family==d.bmsFamily}
        val shown=HomeHudSocPolicy.select(raw?.soc,blocked,scope.vehicle,scope.battery,soc,older?.battery?.soc,older?.capturedAt,System.currentTimeMillis(),scope.witness.takeIf{scope.vehicle==null})
        val socStale=rememberHudSocStale(shown)
        val source=when(shown.source){HomeHudSocSource.BMS->"BMS 实时";HomeHudSocSource.CLOUD->if(socStale)"云端历史/未知时间" else "云端";HomeHudSocSource.HISTORY->"BMS 历史";HomeHudSocSource.NONE->"无有效电量"}
        val control=binding?.let{rememberControlLocal(it)}
        val cloudCharge=NiuCloudRuntime.presentation(binding,state)?.charge
        val run=rememberVehicleRunDisplay(binding,read,state?.vehicleEvidenceUncertain!=false,control?.receipt,d,cloudCharge=cloudCharge,
            cloudChargeAllowed=HomeCloudChargePolicy.eligible(cloudCharge,scope,System.currentTimeMillis(),blocked,NiuControlPolicy.localConflict(d,SystemClock.elapsedRealtime(),VehicleMotion.assess(SystemClock.elapsedRealtime()).possibleMotion())))
        NiuCloudVehicleSummary(read,state?.cached==true,binding?.slot,shown.percent,source,binding!=null,run)
        if(shown.source==HomeHudSocSource.BMS)Text("BMS 更新：${cloudClock(System.currentTimeMillis()-(SystemClock.elapsedRealtime()-d.batteryAt).coerceAtLeast(0))}",fontSize=11.sp)
        if(shown.source==HomeHudSocSource.HISTORY)Text("BMS 历史采样：${cloudClock(older?.capturedAt)}",fontSize=11.sp)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            Button({showEditor=true},enabled=allowed,modifier=Modifier.weight(1f).testTag("cloud-bind")){Text(if(binding==null)"绑定服务器" else "重新核验")}
            OutlinedButton({refresh++},enabled=allowed&&binding!=null&&!manualRunning&&state?.busy!=true&&state?.authPaused!=true&&manualHold==0L,modifier=Modifier.weight(1f).testTag("cloud-refresh")){Text(if(manualRunning||state?.busy==true)"查询中" else "刷新")}
        }
        if(blocked)Text("BMS 优先 · 已暂停云端查询",fontSize=12.sp,color=MaterialTheme.colorScheme.primary)
        else if(manualHold in 1L until Long.MAX_VALUE)Text("服务器退避 · "+((manualHold+999L)/1000L)+" 秒后可刷新",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.testTag("cloud-manual-hold"))

        if(state?.refreshPending==true)Text("服务器正在异步更新 · ${if(read!=null)"暂保留原快照" else "等待首个快照"}",fontSize=12.sp,color=MaterialTheme.colorScheme.tertiary,modifier=Modifier.testTag("cloud-refresh-pending"))
        Text("上次响应：${cloudDuration(state?.responseMs)}",fontSize=11.sp,modifier=Modifier.testTag("cloud-response-duration"))
        if(binding!=null){
            HorizontalDivider()
            TextButton({configExpanded=!configExpanded},modifier=Modifier.fillMaxWidth().testTag("cloud-config-toggle")){Text("查询与车辆绑定  "+if(configExpanded)"−" else "+")}
            if(configExpanded){

            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text("自动刷新（仅首页离线）",Modifier.weight(1f),fontSize=13.sp)
                Switch(automatic,{v->automatic=v;work.launch{val ok=withContext(Dispatchers.IO){NiuCloudStore.update(c,NiuCloudBinding(binding.generation,binding.scope,binding.endpoint,binding.token,binding.cloudVehicle,binding.slot,v,binding.interval))};if(!ok){automatic=!v;note="保存失败"}}})
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                OutlinedTextField(interval,{interval=it.filter(Char::isDigit).take(4)},label={Text("间隔（秒）")},singleLine=true,modifier=Modifier.weight(1f))
                TextButton({val n=interval.toIntOrNull()?.takeIf{it in 60..1800}?:return@TextButton
                    work.launch{val ok=withContext(Dispatchers.IO){NiuCloudStore.update(c,NiuCloudBinding(binding.generation,binding.scope,binding.endpoint,binding.token,binding.cloudVehicle,binding.slot,automatic,n))};note=if(ok)"已保存" else "保存失败"}},enabled=interval.toIntOrNull()?.let{it in 60..1800}==true){Text("保存")}
            }
            Text("当前映射：${binding.slot} 仓 · 更换电池需重新核验",fontSize=12.sp)
            TextButton({unlink=true}){Text("解除云端绑定")}
                Text("只读服务 · "+if(scope.vehicle==null)"当前连接" else "当前资产",fontSize=11.sp)
            }
            HorizontalDivider()
            TextButton({controlsExpanded=!controlsExpanded},modifier=Modifier.fillMaxWidth().testTag("cloud-controls-toggle")){Text("控车授权  "+if(controlsExpanded)"−" else "+")}
            if(controlsExpanded)NiuControlSettings(binding,catalogRevision)
        }
        val next=if(state?.authPaused==true)"需重新授权/核验" else if(state==null||state.nextElapsed==0L)"—" else ((binding?.let{NiuCloudRuntime.due(it)}?:0L)/1000).toString()+" 秒"
        val report=listOf("MotoDash V0.37 RC7 · 云端诊断","电量来源：$source","查询次数：${state?.requests?:0}","绑定/测试：${state?.bindingRequests?:0}","手动：${state?.manualRequests?:0}","自动：${state?.automaticRequests?:0}","失败：${state?.failures?:0}","迟到/取消：${state?.rejected?:0}","重复请求合并：${state?.coalesced?:0}", "客户端上次响应：${cloudDuration(state?.responseMs)}","服务器更新中：${state?.refreshPending==true}",
            "服务器缓存命中：${cloudFlag(read?.serverCacheHit,"是","否")}","服务器缓存时间：${cloudClock(read?.serverCachedAt)}","服务器缓存年龄：${cloudAge(read?.serverCachedAt)}","服务器更新状态：${cloudRefreshError(read?.serverRefreshError)}",
            "车辆上报时间：${cloudClock(read?.reportAt)}","电池独立上报时间：${cloudClock(read?.compartment(binding?.slot?:"A")?.reportedAt)}","查询时间：${cloudClock(read?.queryAt)}","数据年龄（电池上报或同车况快照）：${cloudAge(read?.snapshotSocAt(binding?.slot?:"A"))}",
            "最近错误：${state?.lastError?:"—"}","下一允许查询：$next","暂停原因：${if(blocked)"BMS 优先" else "详情页不自动刷新"}").joinToString("\n")

        HorizontalDivider()
        TextButton({expanded=!expanded},modifier=Modifier.fillMaxWidth().testTag("cloud-diagnostic-toggle")){Text("诊断信息  "+if(expanded)"−" else "+")}
        if(expanded){
            Text(report,fontSize=11.sp)
            OutlinedButton({copyDeviceReport(c,"MotoDash 云端诊断",report)},modifier=Modifier.fillMaxWidth()){Text("复制脱敏诊断")}
        }
        state?.lastError?.let{Text(it,fontSize=12.sp,color=MaterialTheme.colorScheme.error)}
        note?.let{Text(it,fontSize=12.sp)}
    }
    if(showEditor)NiuCloudBindingEditor(scope,binding,allowed,catalogRevision,{showEditor=false})
    if(unlink)AlertDialog(onDismissRequest={unlink=false},title={Text("解除云端绑定？")},text={Text("只删除当前车辆的服务器配置和本机读取凭据，不影响车辆及历史记录。")},
        confirmButton={TextButton({unlink=false;work.launch{
            val target=binding?:return@launch
            val done=runCatching{
                val identity=AssetCloudIdentity.hash(target.endpoint,target.cloudVehicle)
                if(target.scope.vehicle!=null){
                    val catalog=withContext(Dispatchers.IO){AssetCatalogService.read(c)}?:error("资产尚未核验")
                    require(catalog.selection.vehicle==target.scope.vehicle){"当前车辆已切换"}
                    if(catalog.cloudIdentities[target.scope.vehicle]!=identity)
                        AssetCatalogService.apply(c,catalog.revision,AssetCommand.ClaimCloudVehicle(target.scope.vehicle,identity)).getOrThrow()
                }
                withContext(Dispatchers.IO){NiuCloudStore.removeBinding(c,target)}
            }.getOrDefault(false)
            if(done)NiuCloudRuntime.clear(target)else note="解除失败：请先安全停车、停止监控并核对当前车辆"
        }}){Text("解除")}},
        dismissButton={TextButton({unlink=false}){Text("取消")}})
}
@Composable private fun NiuCloudBindingEditor(scope:NiuCloudScope,old:NiuCloudBinding?,allowed:Boolean,catalogRevision:Long,close:()->Unit){
    val c=LocalContext.current
    val draft=remember(scope){NiuCloudDraft.read(c,scope)}
    var server by remember(scope){mutableStateOf(old?.endpoint?.substringBefore("/motodash/v1/status")?:draft?.optString("server").orEmpty())}
    var token by remember(scope){mutableStateOf("")}
    var slot by remember(scope){mutableStateOf(old?.slot?:"A")}
    var vehicles by remember(scope){mutableStateOf<List<NiuCloudVehicle>>(emptyList())}
    var picked by remember(scope){mutableStateOf<String?>(null)}
    var tested by remember(scope){mutableStateOf<NiuCloudRead?>(null)}
    var confirmed by remember(scope){mutableStateOf(false)}
    var error by remember(scope){mutableStateOf<String?>(null)}
    var busy by remember(scope){mutableStateOf(false)}
    var testNonce by remember(scope){mutableIntStateOf(0)}
    var attempts by remember(scope){mutableIntStateOf(0)}
    var failures by remember(scope){mutableIntStateOf(0)}
    var handledTest by remember(scope){mutableIntStateOf(0)}
    var retryAt by remember(scope){mutableLongStateOf(0L)}
    LaunchedEffect(retryAt){
        if(retryAt>0L){delay((retryAt-SystemClock.elapsedRealtime()).coerceAtLeast(0L));retryAt=0L}
    }
    LaunchedEffect(allowed){if(!allowed){tested=null;confirmed=false;vehicles=emptyList();picked=null}}
    val currentAllowed by rememberUpdatedState(allowed)
    val work=rememberCoroutineScope()
    LaunchedEffect(scope,old,allowed){
        if(old==null&&allowed&&server.isEmpty()&&token.isEmpty()){
            val prior=withContext(Dispatchers.IO){runCatching{AssetCloudIdentity.originalLegacyScope(c,scope)?.let{NiuCloudStore.read(c,it){false}}}.getOrNull()}
            if(currentAllowed&&server.isEmpty()&&token.isEmpty()&&prior!=null){
                server=prior.endpoint.substringBefore("/motodash/v1/status");token=prior.token
            }
        }
    }
    LaunchedEffect(testNonce,allowed,catalogRevision){
        if(testNonce<=handledTest)return@LaunchedEffect
        handledTest=testNonce
        if(!allowed||retryAt>SystemClock.elapsedRealtime())return@LaunchedEffect
        val expectedRevision=catalogRevision
        val endpoint=NiuCloudPolicy.validEndpoint(server)?:return@LaunchedEffect
        if(!NiuCloudPolicy.validToken(token))return@LaunchedEffect
        busy=true;tested=null;confirmed=false;error=null
        val deadline=SystemClock.elapsedRealtime()+30_000L
        suspend fun <T> pendingRead(fetch:suspend ()->T):T{
            for(i in 0 until 4){
                if(!currentAllowed||!cloudAdmitted(c,scope,expectedRevision))throw CancellationException()
                attempts++
                try{return fetch()}catch(f:NiuCloudFailure){
                    val wait=NiuCloudPolicy.pendingDelaySeconds(f.retry,i+1)*1000L
                    if(!f.pending||i==3||SystemClock.elapsedRealtime()+wait>deadline)throw f
                    error="服务器正在更新 · 等待 ${wait/1000} 秒"
                    delay(wait)
                }
            }
            throw IllegalStateException("pending")
        }
        try{
            if(picked==null){
                val list=pendingRead{NiuCloudClient.vehicles(endpoint,token)}
                if(!currentAllowed||!cloudAdmitted(c,scope,expectedRevision)){error="已暂停：BMS/资产状态变化";return@LaunchedEffect}
                vehicles=list
                picked=list.singleOrNull()?.id
                if(picked==null)return@LaunchedEffect
            }
            if(!currentAllowed||!cloudAdmitted(c,scope,expectedRevision)){error="已暂停：BMS/资产状态变化";return@LaunchedEffect}
            val id=picked?:return@LaunchedEffect
            val r=pendingRead{NiuCloudClient.fetch(endpoint,token,id)}
            error=null
            if(r.cloudVehicle!=id){error="云端车辆身份不一致";picked=null;vehicles=emptyList()}
            else if(currentAllowed&&cloudAdmitted(c,scope,expectedRevision))tested=r else error="已暂停：BMS/资产状态变化"
        }catch(e:CancellationException){throw e}
        catch(e:Exception){
            val f=e as? NiuCloudFailure
            if(f?.pending!=true)failures++
            if(f!=null&&(f.pending||f.kind=="接口限流/退避"||f.retry!=null)){
                val wait=if(f.pending)maxOf(NiuCloudPolicy.pendingDelaySeconds(f.retry,1),f.retry?.coerceIn(1,3600)?:0)
                    else NiuCloudPolicy.delaySeconds(1,f.retry)
                retryAt=SystemClock.elapsedRealtime()+wait*1000L
            }
            error=if(f?.pending==true)"服务器仍在更新 · 等待退避后重试" else f?.kind?:"连接失败"
        }
        finally{busy=false}
    }
    AlertDialog(onDismissRequest=close,title={Text("绑定云端车辆")},text={
        Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(5.dp)){
            Text("请输入 NIU-Monitor HTTPS 地址与独立只读凭据。不会登录小牛或发送控车指令。",fontSize=12.sp)
            OutlinedTextField(server,{server=it;tested=null;confirmed=false;vehicles=emptyList();picked=null},label={Text("HTTPS 服务器地址")},singleLine=true,enabled=!busy,modifier=Modifier.testTag("cloud-server"))
            OutlinedTextField(token,{token=it;tested=null;confirmed=false;vehicles=emptyList();picked=null},label={Text("只读访问凭据")},singleLine=true,enabled=!busy,visualTransformation=PasswordVisualTransformation(),modifier=Modifier.testTag("cloud-token"))
            OutlinedButton({testNonce++},enabled=allowed&&!busy&&retryAt==0L&&NiuCloudPolicy.validEndpoint(server)!=null&&NiuCloudPolicy.validToken(token),modifier=Modifier.fillMaxWidth().testTag("cloud-test")){Text(if(busy)"测试中…" else if(retryAt>0L)"服务器退避中" else if(picked!=null)"读取所选车辆" else "连接测试")}
            if(vehicles.size>1){
                Text("选择已核验车主车辆",fontSize=12.sp)
                vehicles.forEach{v->FilterChip(picked==v.id,{picked=v.id;tested=null;confirmed=false},enabled=!busy,label={Text((v.name+" · "+v.model).take(80))},modifier=Modifier.fillMaxWidth())}
            }
            tested?.let{r->
                Text("已连接：${r.model} · 上报 ${cloudClock(r.reportAt)}",fontSize=12.sp)
                Text("响应 ${cloudDuration(r.clientResponseMs)} · 服务器缓存 ${cloudFlag(r.serverCacheHit,"命中","新读取")} · 原查询 ${cloudClock(r.queryAt)}",fontSize=11.sp)
                Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                    listOf("A","B").forEach{s->FilterChip(slot==s,{slot=s;confirmed=false},label={Text("$s 仓 ${cloudValue(r.compartment(s)?.soc,"%")}")},enabled=r.compartment(s)?.connected==true)}
                }
                Row(verticalAlignment=Alignment.CenterVertically){Checkbox(confirmed,{confirmed=it},enabled=r.compartment(slot)?.soc!=null)
                    Text("我已核对该云端车辆及所选仓与当前安装电池一致",fontSize=12.sp)}
            }
            Text("绑定/测试 $attempts · 失败 $failures",fontSize=12.sp)
            error?.let{Text(it,fontSize=12.sp,color=MaterialTheme.colorScheme.error)}
            if(!allowed)Text("BMS 连接/前台状态变化，测试已暂停。",fontSize=12.sp)
        }
    },confirmButton={
        TextButton({
            val r=tested?:return@TextButton
            val endpoint=NiuCloudPolicy.validEndpoint(server)?:return@TextButton
            if(!currentAllowed||!cloudAdmitted(c,scope,catalogRevision))return@TextButton
            val binding=NiuCloudBinding(UUID.randomUUID().toString(),scope,endpoint,token,r.cloudVehicle,slot,old?.automatic?:draft?.optBoolean("automatic",true)?:true,old?.interval?:draft?.optInt("interval",60)?:60)
            busy=true
            work.launch{val ok=runCatching {
                val identity=AssetCloudIdentity.hash(endpoint,r.cloudVehicle)
                var acceptedRevision=catalogRevision
                val catalog=withContext(Dispatchers.IO){
                    require(cloudAdmitted(c,scope,catalogRevision))
                    val prior=AssetCloudIdentity.originalLegacyScope(c,scope)?.let{NiuCloudStore.read(c,it){false}}
                    val sameLegacy=prior!=null&&AssetCloudIdentity.hash(prior.endpoint,prior.cloudVehicle)==identity
                    require(!NiuCloudStore.alreadyBound(c,endpoint,r.cloudVehicle,scope.key,sameLegacy))
                    require(AssetCloudIdentity.permitsBinding(c,scope.vehicle,identity))
                    AssetCatalogService.read(c)
                }
                if(scope.vehicle!=null){
                    require(catalog!=null&&catalog.selection.vehicle==scope.vehicle)
                    if(catalog.cloudIdentities[scope.vehicle]!=identity){
                        AssetCatalogService.apply(c,catalog.revision,AssetCommand.ClaimCloudVehicle(scope.vehicle,identity)).getOrThrow()
                        acceptedRevision=AssetCatalogService.revision.value
                    }
                }
                withContext(Dispatchers.IO){
                    NiuCloudStore.replace(c,binding,old?.generation){
                        cloudAdmitted(c,scope,acceptedRevision)&&
                        (scope.vehicle==null||NiuCloudScope.resolve(c,AssetCatalogService.read(c),UnifiedEnergy.pack(MonitorService.data.value))==scope)
                    }
                }
            }.getOrDefault(false)
                busy=false
                if(ok){NiuCloudRuntime.clear(old);NiuCloudRuntime.seed(c,binding,r,attempts,failures);token="";close()}else error="保存失败：车辆可能已在其他档案绑定，请核对后再试"}
        },enabled=!busy&&allowed&&confirmed&&tested?.cloudVehicle==picked&&tested?.compartment(slot)?.soc!=null){Text("确认绑定")}
    },dismissButton={TextButton(close){Text("取消")}})
}
