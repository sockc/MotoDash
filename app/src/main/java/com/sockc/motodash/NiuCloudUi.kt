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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Revalidate the service state at completion as well as on Compose cancellation.
 * A newly started BMS monitor can veto even before the next UI recomposition. */
internal fun cloudAdmitted(c:Context,scope:NiuCloudScope,revision:Long):Boolean{
    val d=MonitorService.data.value
    if(!MonitorService.phoneVisible.value||MonitorService.hasConnectionTarget.value||NiuCloudPolicy.blocks(d,UnifiedEnergy.live(d,UnifiedEnergy.pack(d),SystemClock.elapsedRealtime())!=null))return false
    if(AssetCatalogService.revision.value!=revision||AssetOperationFence.blocksConnections()||AssetControlledMigration.connectionBlocked(c))return false
    val pack=if(AssetCaptureRuntime.ENABLED)UnifiedEnergy.pack(d)else d.pack?:d.chosen?.let(SessionStore::pack)
    return if(scope.vehicle==null)NiuCloudScope.resolve(c,null,pack)==scope
        else AssetCaptureRuntime.ENABLED&&AssetRuntimeCutover.usesAssetPaths
}
@Composable internal fun rememberNiuCloudBinding(s:NiuCloudScope?):NiuCloudBinding?{
    val c=LocalContext.current
    val revision by NiuCloudStore.revision.collectAsState()
    val value by produceState<Pair<Long,NiuCloudBinding?>?>(null,s,revision){
        value=revision to withContext(Dispatchers.IO){
            if(s==null)return@withContext null
            fun currentScope():Boolean{
                val d=MonitorService.data.value
                val pack=if(AssetCaptureRuntime.ENABLED)UnifiedEnergy.pack(d)else d.pack?:d.chosen?.let(SessionStore::pack)
                val catalog=if(s.vehicle!=null)AssetCatalogService.read(c)else null
                return NiuCloudScope.resolve(c,catalog,pack)==s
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
    val blocked=bmsBlocked||target
    val visible by MonitorService.phoneVisible.collectAsState()
    val catalogRevision by AssetCatalogService.revision.collectAsState()
    val binding=rememberNiuCloudBinding(scope)
    val states by NiuCloudRuntime.states.collectAsState()
    var wasBlocked by remember(scope){mutableStateOf(false)}
    val currentAllowed by rememberUpdatedState(visible&&!blocked&&scope!=null&&binding!=null)
    LaunchedEffect(scope,binding,visible,blocked,catalogRevision){
        if(blocked){wasBlocked=true;return@LaunchedEffect}
        val b=binding?:return@LaunchedEffect
        val s=scope?:return@LaunchedEffect
        if(!visible||!b.automatic)return@LaunchedEffect
        if(wasBlocked){delay(15_000L);wasBlocked=false}else delay(1200L)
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
    return if(visible&&!blocked&&binding!=null)NiuCloudRuntime.presentation(binding,states[binding.generation])else null
}

internal fun cloudClock(at:Long?)=at?.let{SimpleDateFormat("MM-dd HH:mm:ss",Locale.getDefault()).format(Date(it))}?:"—"
internal fun cloudAge(at:Long?)=at?.let{val age=System.currentTimeMillis()-it;if(age<0)"未知"else "${age/60000} 分 ${(age/1000)%60} 秒"}?:"未知"
internal fun cloudDuration(ms:Long?)=ms?.takeIf{it>=0}?.let{if(it<1000)"${it} ms" else String.format(Locale.ROOT,"%.2f 秒",it/1000.0)}?:"—"
internal fun cloudRefreshError(code:String?)=when(code){"upstream_unavailable"->"上游暂不可用";"upstream_retry"->"上游退避中";"refresh_pending"->"等待更新";"upstream_auth"->"上游授权失效";"vehicle_changed"->"车辆归属变化";else->"—"}
internal fun cloudFlag(v:Boolean?,yes:String,no:String)=when(v){true->yes;false->no;null->"—"}
internal fun cloudValue(v:Number?,suffix:String="")=v?.let{"$it$suffix"}?:"—"

@Composable internal fun NiuCloudDetails(scope:NiuCloudScope?,bmsBlocked:Boolean,live:Boolean){
    val c=LocalContext.current
    val target by MonitorService.hasConnectionTarget.collectAsState()
    val blocked=bmsBlocked||target
    val visible by MonitorService.phoneVisible.collectAsState()
    val catalogRevision by AssetCatalogService.revision.collectAsState()
    val binding=rememberNiuCloudBinding(scope)
    val states by NiuCloudRuntime.states.collectAsState()
    val state=binding?.let{states[it.generation]}
    val read=state?.read
    val d by MonitorService.data.collectAsState()
    val pack=if(AssetCaptureRuntime.ENABLED)UnifiedEnergy.pack(d)else d.pack?:d.chosen?.let(SessionStore::pack)
    val raw=UnifiedEnergy.live(d,UnifiedEnergy.pack(d),SystemClock.elapsedRealtime()).takeIf{live}
    val stored by produceState<OfflineBattery?>(null,scope,pack,live){value=if(scope!=null&&pack!=null&&!live)withContext(Dispatchers.IO){BatterySnapshotStore.read(c,pack)}else null}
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
    Column(Modifier.fillMaxWidth().testTag("niu-cloud-details"),verticalArrangement=Arrangement.spacedBy(7.dp)){
        Text("仅通过 NIU-Monitor 只读服务器获取车况。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Text(if(scope.vehicle==null)"旧版当前连接 · 更换车辆/保护板需重新绑定" else "当前车辆及安装电池 · 已核对资产关系",fontSize=12.sp)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            Button({showEditor=true},enabled=allowed,modifier=Modifier.weight(1f).testTag("cloud-bind")){Text(if(binding==null)"绑定服务器" else "重新核验")}
            OutlinedButton({refresh++},enabled=allowed&&binding!=null&&!manualRunning&&state?.busy!=true&&state?.authPaused!=true,modifier=Modifier.weight(1f).testTag("cloud-refresh")){Text(if(manualRunning||state?.busy==true)"查询中" else "刷新")}
        }
        if(blocked)Text("BMS 优先 · 已暂停云端查询",fontSize=12.sp,color=MaterialTheme.colorScheme.primary)
        if(binding!=null){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text("自动刷新（仅首页离线）",Modifier.weight(1f),fontSize=13.sp)
                Switch(automatic,{v->automatic=v;work.launch{val ok=withContext(Dispatchers.IO){NiuCloudStore.update(c,NiuCloudBinding(binding.generation,binding.scope,binding.endpoint,binding.token,binding.cloudVehicle,binding.slot,v,binding.interval))};if(!ok){automatic=!v;note="保存失败"}}})
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                OutlinedTextField(interval,{interval=it.filter(Char::isDigit).take(4)},label={Text("间隔（秒）")},singleLine=true,modifier=Modifier.weight(1f))
                TextButton({val n=interval.toIntOrNull()?.takeIf{it in 60..1800}?:return@TextButton
                    work.launch{val ok=withContext(Dispatchers.IO){NiuCloudStore.update(c,NiuCloudBinding(binding.generation,binding.scope,binding.endpoint,binding.token,binding.cloudVehicle,binding.slot,automatic,n))};note=if(ok)"已保存" else "保存失败"}},enabled=interval.toIntOrNull()?.let{it in 60..1800}==true){Text("保存")}
            }
            Text("已确认 ${binding.slot} 仓映射",fontSize=12.sp)
            TextButton({unlink=true}){Text("解除云端绑定")}
        }
        if(read!=null){
            Text("云端车况 · ${read.model}",fontSize=16.sp)
            val data=listOf("在线状态" to cloudFlag(read.online,"在线","离线"),"ACC" to cloudFlag(read.acc,"通电","未通电"),"车锁" to cloudFlag(read.locked,"已锁定","未锁定"),
                "充电" to cloudFlag(read.charging,"是","否"),"A 仓电量" to cloudValue(read.a?.soc,"%"),"B 仓电量" to cloudValue(read.b?.soc,"%"),
                "中控电量" to cloudValue(read.controllerSoc,"%"),"云端续航原值" to cloudValue(read.rangeRaw),
                "前轮胎压原值" to cloudValue(read.frontRaw),"后轮胎压原值" to cloudValue(read.rearRaw))
            data.forEach{(k,v)->Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text(k,fontSize=13.sp);Text(v,fontSize=13.sp)}}
            Text("车辆上报：${cloudClock(read.reportAt)} · ${cloudAge(read.reportAt)}",fontSize=12.sp)
            Text("电池独立上报：${cloudClock(read.compartment(binding?.slot?:"A")?.reportedAt)}"+(if(read.compartment(binding?.slot?:"A")?.reportedAt==null)" · 未提供；同车况快照参考" else ""),fontSize=12.sp)
            if(state?.cached==true)Text("本机历史缓存",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Text("原始云端查询：${cloudClock(read.queryAt)}",fontSize=12.sp)
            Text("服务器缓存：${when(read.serverCacheHit){true->"命中";false->"新读取";null->"旧接口未提供"}} · ${cloudClock(read.serverCachedAt)}（${cloudAge(read.serverCachedAt)}）",fontSize=12.sp)
            if(read.serverRefreshing==true&&state?.refreshPending!=true)Text("该快照返回时服务器正在更新",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            if(read.serverRefreshError!=null)Text("服务器更新状态：${cloudRefreshError(read.serverRefreshError)} · 保留原快照",fontSize=12.sp,color=MaterialTheme.colorScheme.tertiary)
        }else Text("暂无已核实车况",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        if(state?.refreshPending==true)Text("服务器正在异步更新 · ${if(read!=null)"暂保留原快照" else "等待首个快照"}",fontSize=12.sp,color=MaterialTheme.colorScheme.tertiary,modifier=Modifier.testTag("cloud-refresh-pending"))
        Text("上次客户端响应：${cloudDuration(state?.responseMs)}",fontSize=12.sp,modifier=Modifier.testTag("cloud-response-duration"))
        val soc=NiuCloudRuntime.soc(binding,state)
        val older=stored?.takeIf{!live}
        val shown=HomeHudSocPolicy.select(raw?.soc,blocked,scope.vehicle,scope.battery,soc,older?.battery?.soc,older?.capturedAt,System.currentTimeMillis(),scope.witness.takeIf{scope.vehicle==null})
        val source=when(shown.source){HomeHudSocSource.BMS->"BMS 实时";HomeHudSocSource.CLOUD->if(shown.stale(System.currentTimeMillis()))"云端历史/未知时间" else "云端";HomeHudSocSource.HISTORY->"BMS 历史";HomeHudSocSource.NONE->"无有效电量"}
        Text("当前电量来源：$source · "+(shown.percent?.let{"$it%"}?:"—"),fontSize=13.sp)
        if(shown.source==HomeHudSocSource.BMS)Text("BMS 更新：${cloudClock(System.currentTimeMillis()-(SystemClock.elapsedRealtime()-d.batteryAt).coerceAtLeast(0))}",fontSize=12.sp)
        if(shown.source==HomeHudSocSource.HISTORY)Text("BMS 历史采样：${cloudClock(older?.capturedAt)}",fontSize=12.sp)
        val next=if(state?.authPaused==true)"需重新授权/核验" else if(state==null||state.nextElapsed==0L)"—" else ((binding?.let{NiuCloudRuntime.due(it)}?:0L)/1000).toString()+" 秒"
        val report=listOf("MotoDash 云端 RC7.2","电量来源：$source","查询次数：${state?.requests?:0}","绑定/测试：${state?.bindingRequests?:0}","手动：${state?.manualRequests?:0}","自动：${state?.automaticRequests?:0}","失败：${state?.failures?:0}","迟到/取消：${state?.rejected?:0}","重复请求合并：${state?.coalesced?:0}", "客户端上次响应：${cloudDuration(state?.responseMs)}","服务器更新中：${state?.refreshPending==true}",
            "服务器缓存命中：${cloudFlag(read?.serverCacheHit,"是","否")}","服务器缓存时间：${cloudClock(read?.serverCachedAt)}","服务器缓存年龄：${cloudAge(read?.serverCachedAt)}","服务器更新状态：${cloudRefreshError(read?.serverRefreshError)}",
            "车辆上报时间：${cloudClock(read?.reportAt)}","电池独立上报时间：${cloudClock(read?.compartment(binding?.slot?:"A")?.reportedAt)}","查询时间：${cloudClock(read?.queryAt)}","数据年龄（电池上报或同车况快照）：${cloudAge(read?.snapshotSocAt(binding?.slot?:"A"))}",
            "最近错误：${state?.lastError?:"—"}","下一允许查询：$next","暂停原因：${if(blocked)"BMS 优先" else "详情页不自动刷新"}").joinToString("\n")
        Text("查询 ${state?.requests?:0} · 绑定 ${state?.bindingRequests?:0} · 手动 ${state?.manualRequests?:0} · 自动 ${state?.automaticRequests?:0}",fontSize=12.sp)
        Text("失败 ${state?.failures?:0} · 拒绝 ${state?.rejected?:0} · 合并 ${state?.coalesced?:0}",fontSize=12.sp)
        if(binding!=null)NiuControlSettings(binding,catalogRevision)
        if(state!=null)Text("下次允许查询：$next",fontSize=12.sp)
        state?.lastError?.let{Text(it,fontSize=12.sp,color=MaterialTheme.colorScheme.error)}
        note?.let{Text(it,fontSize=12.sp)}
        OutlinedButton({copyDeviceReport(c,"MotoDash 云端诊断",report)},modifier=Modifier.fillMaxWidth()){Text("复制脱敏诊断")}
    }
    if(showEditor)NiuCloudBindingEditor(scope,binding,allowed,catalogRevision,{showEditor=false})
    if(unlink)AlertDialog(onDismissRequest={unlink=false},title={Text("解除云端绑定？")},text={Text("只删除当前车辆的服务器配置和本机读取凭据，不影响车辆及历史记录。")},
        confirmButton={TextButton({unlink=false;work.launch{if(withContext(Dispatchers.IO){binding!=null&&NiuCloudStore.removeBinding(c,binding)})NiuCloudRuntime.clear(binding)}}){Text("解除")}},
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
    LaunchedEffect(allowed){if(!allowed){tested=null;confirmed=false;vehicles=emptyList();picked=null}}
    val currentAllowed by rememberUpdatedState(allowed)
    val work=rememberCoroutineScope()
    LaunchedEffect(testNonce,allowed,catalogRevision){
        if(testNonce<=handledTest)return@LaunchedEffect
        handledTest=testNonce
        if(!allowed)return@LaunchedEffect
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
        catch(e:Exception){val f=e as? NiuCloudFailure;if(f?.pending!=true)failures++;error=if(f?.pending==true)"服务器仍在更新 · 稍后点当前步骤重试" else f?.kind?:"连接失败"}
        finally{busy=false}
    }
    AlertDialog(onDismissRequest=close,title={Text("绑定云端车辆")},text={
        Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(5.dp)){
            Text("请输入 NIU-Monitor HTTPS 地址与独立只读凭据。不会登录小牛或发送控车指令。",fontSize=12.sp)
            OutlinedTextField(server,{server=it;tested=null;confirmed=false;vehicles=emptyList();picked=null},label={Text("HTTPS 服务器地址")},singleLine=true,enabled=!busy,modifier=Modifier.testTag("cloud-server"))
            OutlinedTextField(token,{token=it;tested=null;confirmed=false;vehicles=emptyList();picked=null},label={Text("只读访问凭据")},singleLine=true,enabled=!busy,visualTransformation=PasswordVisualTransformation(),modifier=Modifier.testTag("cloud-token"))
            OutlinedButton({testNonce++},enabled=allowed&&!busy&&NiuCloudPolicy.validEndpoint(server)!=null&&NiuCloudPolicy.validToken(token),modifier=Modifier.fillMaxWidth().testTag("cloud-test")){Text(if(busy)"测试中…" else if(picked!=null)"读取所选车辆" else "连接测试")}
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
            work.launch{val ok=withContext(Dispatchers.IO){NiuCloudStore.replace(c,binding,old?.generation){cloudAdmitted(c,scope,catalogRevision)}}
                busy=false
                if(ok){NiuCloudRuntime.clear(old);NiuCloudRuntime.seed(c,binding,r,attempts,failures);token="";close()}else error="保存凭据失败"}
        },enabled=!busy&&allowed&&confirmed&&tested?.cloudVehicle==picked&&tested?.compartment(slot)?.soc!=null){Text("确认绑定")}
    },dismissButton={TextButton(close){Text("取消")}})
}
