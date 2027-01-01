package com.sockc.motodash

import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import kotlin.math.roundToLong

/** Pure UI admission is conservative; the actual mutation still verifies the
 * real AA connection, stopped services, sessions, revision, fence and DB journal. */
internal fun vehicleEditorIdle(d:Dashboard,vehicle:VehicleState)=!d.active&&!vehicle.active&&!d.aaConnected&&
    !d.recording&&!MonitorService.manualRide.value&&!AutoWake.carVisible.value&&!AssetOperationFence.blocksConnections()

@Composable internal fun VehicleAddChoices(manual:()->Unit,cloud:()->Unit,close:()->Unit){
    AlertDialog(onDismissRequest=close,title={Text("添加车辆")},text={
        Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
            DeviceLink("手动添加","名称、型号、电压、累计里程",tag="vehicle-add-manual",onClick=manual)
            DeviceLink("从小牛云端导入","已授权车辆 · 不自动绑定硬件",tag="vehicle-add-cloud",onClick=cloud)
        }
    },confirmButton={TextButton(close){Text("取消")}})
}

@Composable internal fun VehicleHistoryMileage(vehicle:VehicleAsset){
    val c=LocalContext.current
    val rev by AssetCatalogService.revision.collectAsState()
    val mileage by produceState<Double?>(null,vehicle,rev){
        value=withContext(Dispatchers.IO){runCatching{val source=SessionStore.assetHistory(c);source.index.mileage(source.records,vehicle)}.getOrNull()}
    }
    Text("累计里程："+(mileage?.let{homeNum(it,1)+" km"}?:"待核验"),fontSize=12.sp)
}

@Composable internal fun HomeVehicleChooser(data:HomeData,onClose:()->Unit,onManagement:(String)->Unit){
    val c=LocalContext.current
    val catalog=data.catalog
    val stopped=vehicleEditorIdle(data.d,data.vehicle)
    val work=rememberCoroutineScope()
    var add by remember{mutableStateOf(false)}
    var manual by remember{mutableStateOf(false)}
    var cloud by remember{mutableStateOf(false)}
    var selected by remember{mutableStateOf<AssetId?>(null)}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf<String?>(null)}
    fun apply(command:AssetCommand,newId:AssetId?=null){
        val snap=catalog?:return
        if(!stopped||busy)return
        busy=true;error=null
        work.launch{
            val result=AssetCatalogService.apply(c,snap.revision,command)
            busy=false
            result.onSuccess{onClose();if(newId!=null)onManagement("asset-detail:"+newId.value)}
                .onFailure{error=it.message?:"操作未完成，请到车辆管理恢复"}
        }
    }
    AlertDialog(onDismissRequest={if(!busy)onClose()},title={
        Row(verticalAlignment=Alignment.CenterVertically){
            Text("选择车辆",fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
            TextButton({onClose();onManagement("assets")},enabled=!busy,modifier=Modifier.testTag("home-vehicle-management")){Text("车辆管理")}
        }
    },text={
        Column(Modifier.heightIn(max=350.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(4.dp)){
            if(catalog==null){
                Text(data.vehicleTitle,style=MaterialTheme.typography.titleMedium)
                Text("当前单车 · "+if(data.vehicle.connected||data.battery!=null)"已连接" else "未连接",fontSize=12.sp)
                Text("添加其他车辆前，请在车辆管理完成本机迁移、安装关系和备份核验。不会强制切换。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }else{
                val vehicles=catalog.vehicles.filter{it.archivedAt==null}.sortedByDescending{it.id==catalog.selection.vehicle}
                vehicles.forEach{item->
                    val current=item.id==catalog.selection.vehicle
                    val art=rememberHomeAppearance(item.id)
                    Row(Modifier.fillMaxWidth().heightIn(min=64.dp).clickable(enabled=!current&&stopped&&!busy){selected=item.id}.testTag("home-vehicle-row-"+item.id.value),
                        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        HomeVehicleArt(item.id,art,58.dp,Modifier.size(58.dp,52.dp))
                        Column(Modifier.weight(1f)){
                            Text(item.name,maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.Medium)
                            Text(catalog.installed(item.id)?.let{catalog.name(AssetRef(AssetKind.BATTERY,it.battery))}?: "未安装电池",fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                            Text(if(current){if(data.vehicle.connected||data.battery!=null)"当前 · 已连接" else "当前 · 离线"}else "备用 · 未监控",color=MaterialTheme.colorScheme.onSurfaceVariant,fontSize=11.sp)
                        }
                        if(current)Text("✓",color=MaterialTheme.colorScheme.primary,modifier=Modifier.testTag("home-vehicle-selected"))else Text("›")
                    }
                }
                if(!stopped)Text("请停车、结束充电并断开车机及监控后切换或添加。",color=MaterialTheme.colorScheme.onSurfaceVariant,fontSize=11.sp)
            }
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=12.sp)}
        }
    },confirmButton={
        TextButton({if(catalog==null){onClose();onManagement("assets")}else add=true},enabled=!busy&&(catalog==null||stopped),modifier=Modifier.testTag("home-vehicle-add")){Text("＋ 添加车辆")}
    },dismissButton={TextButton(onClose,enabled=!busy){Text("关闭")}})
    selected?.let{id->
        AlertDialog(onDismissRequest={selected=null},title={Text("切换当前车辆？")},text={Text("先结束当前监控和车机会话。仅由现有资产切换协调器核验连接、更新配置，原历史不会转移。")},
            confirmButton={TextButton({selected=null;apply(AssetCommand.SelectVehicle(id))},enabled=stopped&&!busy){Text("确认切换")}},dismissButton={TextButton({selected=null}){Text("取消")}})
    }
    if(add)VehicleAddChoices({add=false;manual=true},{add=false;cloud=true},{add=false})
    if(manual&&catalog!=null)AssetEditor(AssetKind.VEHICLE,catalog,null,emptyList(),{manual=false}){cmd->
        if(cmd is AssetCommand.AddVehicle){manual=false;apply(cmd,cmd.value.id)}
    }
    if(cloud&&catalog!=null)CloudVehicleImportDialog(catalog,stopped&&!busy,{cloud=false}){cmd->cloud=false;apply(cmd,cmd.value.id)}
}

/** Only a user-opened dialog can query the already-authorized HTTPS bridge.
 * Import creates a standalone profile and permanent duplicate marker. It
 * never copies a control/read token or installs a/BMS/BLE by inference. */
@Composable internal fun CloudVehicleImportDialog(catalog:AssetCatalog,allowed:Boolean,close:()->Unit,onImport:(AssetCommand.ImportCloudVehicle)->Unit){
    val c=LocalContext.current
    val revision by AssetCatalogService.revision.collectAsState()
    val visible by MonitorService.phoneVisible.collectAsState()
    val currentAllowed by rememberUpdatedState(allowed&&visible)
    var server by remember{mutableStateOf("")}
    var token by remember{mutableStateOf("")}
    var choices by remember{mutableStateOf<List<NiuCloudVehicle>>(emptyList())}
    var picked by remember{mutableStateOf<NiuCloudVehicle?>(null)}
    var details by remember{mutableStateOf<NiuCloudRead?>(null)}
    var name by remember{mutableStateOf("")}
    var verified by remember{mutableStateOf(false)}
    var useKm by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf<String?>(null)}
    val currentRevision by rememberUpdatedState(revision)
    val work=rememberCoroutineScope()
    fun still(rev:Long)=currentAllowed&&currentRevision==rev&&AssetCatalogService.available()&&
        vehicleEditorIdle(MonitorService.data.value,VehicleProbeService.state.value)
    LaunchedEffect(Unit){
        val old=withContext(Dispatchers.IO){
            val d=MonitorService.data.value
            val scope=NiuCloudScope.resolve(c,catalog,UnifiedEnergy.pack(d))
            scope?.let{NiuCloudStore.read(c,it){false}}?:scope?.let{AssetCloudIdentity.originalLegacyScope(c,it)}?.let{NiuCloudStore.read(c,it){false}}
        }
        if(old!=null&&server.isEmpty()&&token.isEmpty()){server=old.endpoint.substringBefore("/motodash/v1/status");token=old.token}
    }
    var job by remember{mutableStateOf<Job?>(null)}
    LaunchedEffect(allowed,visible,revision){if(!allowed||!visible){job?.cancel();verified=false}}
    fun reset(){choices=emptyList();picked=null;details=null;verified=false;useKm=false;error=null}
    fun launchRead(select:NiuCloudVehicle?){
        val endpoint=NiuCloudPolicy.validEndpoint(server)?:return
        val secret=token
        val rev=revision
        if(busy||!still(rev)||!NiuCloudPolicy.validToken(secret))return
        busy=true;error=null;verified=false
        job=work.launch{
            try{
                val deadline=SystemClock.elapsedRealtime()+30_000
                suspend fun <T> pending(call:suspend ()->T):T{
                    for(i in 0..3){
                        if(!still(rev))throw CancellationException()
                        try{return call()}catch(e:NiuCloudFailure){
                            val wait=NiuCloudPolicy.pendingDelaySeconds(e.retry,i+1)*1000L
                            if(!e.pending||i==3||SystemClock.elapsedRealtime()+wait>deadline)throw e
                            delay(wait)
                        }
                    };throw IllegalStateException("待刷新")
                }
                if(select==null){
                    val result=pending{NiuCloudClient.vehicles(endpoint,secret)}
                    if(still(rev))choices=result
                }else{
                    val key=AssetCloudIdentity.hash(endpoint,select.id)
                    val duplicate=withContext(Dispatchers.IO){key in catalog.cloudIdentities.values||NiuCloudStore.boundIdentity(c,key)}
                    if(duplicate){error="该云端车辆已存在于本机档案或已有绑定";return@launch}
                    val result=pending{NiuCloudClient.fetch(endpoint,secret,select.id)}
                    require(result.cloudVehicle==select.id)
                    if(still(rev)){details=result;name=select.name.ifBlank{select.model.ifBlank{"小牛车辆"}}.take(120)}
                }
            }catch(e:CancellationException){throw e}
            catch(e:Exception){error=(e as? NiuCloudFailure)?.kind?:"查询失败，请核对 HTTPS 及车辆身份"}
            finally{busy=false}
        }
    }
    val endpoint=NiuCloudPolicy.validEndpoint(server)
    val km=cloudTotalKm(details)?.takeIf{it.isFinite()&&it in 0.0..10_000_000.0&&details?.mileageQueriedAt!=null}
    AlertDialog(onDismissRequest=close,title={Text("从小牛云端导入")},text={
        Column(Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(4.dp)){
            Text("仅查询已授权的车辆；新建独立档案，不自动继承控车凭据。",fontSize=12.sp)
            OutlinedTextField(server,{server=it;reset()},label={Text("HTTPS 服务器地址")},enabled=!busy,singleLine=true)
            OutlinedTextField(token,{token=it;reset()},label={Text("现有只读访问凭据")},visualTransformation=PasswordVisualTransformation(),enabled=!busy,singleLine=true)
            OutlinedButton({launchRead(null)},enabled=allowed&&!busy&&endpoint!=null&&NiuCloudPolicy.validToken(token),modifier=Modifier.testTag("asset-import-list")){Text(if(busy)"查询中…" else "获取车辆列表")}
            if(choices.isNotEmpty())Text("选择本人已授权车辆",fontSize=12.sp)
            choices.forEach{v->
                val duplicate=endpoint?.let{AssetCloudIdentity.hash(it,v.id) in catalog.cloudIdentities.values}==true
                FilterChip(picked==v,{picked=v;details=null;verified=false;useKm=false;launchRead(v)},enabled=!busy&&!duplicate,
                    label={Text(v.name.ifBlank{v.model}.take(80)+(if(duplicate)" · 已导入" else ""))},modifier=Modifier.fillMaxWidth())
            }
            details?.let{r->
                OutlinedTextField(name,{name=it;verified=false},label={Text("车辆名称")},singleLine=true)
                Text(r.model,style=MaterialTheme.typography.bodyMedium)
                if(km!=null)Row(verticalAlignment=Alignment.CenterVertically){
                    Checkbox(useKm,{useKm=it;verified=false})
                    Text("采用已核验累计里程 "+homeNum(km,3)+" km（请确认与实际仪表一致）",fontSize=12.sp)
                }else Text("累计里程未核验，将由本人后续手动填写。",fontSize=12.sp)
                Row(verticalAlignment=Alignment.CenterVertically){
                    Checkbox(verified,{verified=it},modifier=Modifier.testTag("asset-import-confirm-owner"))
                    Text("确认这辆车是本人要新增的独立车辆，不是现有档案；后续再安装电池、绑定硬件及云端服务。",fontSize=12.sp)
                }
            }
            error?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=12.sp)}
        }
    },confirmButton={TextButton({
        val r=details?:return@TextButton;val e=endpoint?:return@TextButton
        if(!still(revision)||!verified||busy)return@TextButton
        runCatching{
            AssetCommand.ImportCloudVehicle(VehicleAsset(name=AssetRules.name(name),brand="小牛",model=r.model.take(120),
                odometerBaselineMeters=km?.takeIf{useKm}?.times(1000)?.roundToLong(),createdAt=System.currentTimeMillis()),AssetCloudIdentity.hash(e,r.cloudVehicle))
        }.onSuccess{token="";onImport(it)}.onFailure{error="请检查车辆名称与确认信息"}
    },enabled=allowed&&!busy&&verified&&details!=null,modifier=Modifier.testTag("asset-import-save")){Text("建立车辆档案")}},dismissButton={TextButton(close){Text("取消")}})
}
