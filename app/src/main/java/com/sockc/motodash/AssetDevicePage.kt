package com.sockc.motodash

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun HardwareKind.label()=when(this){
    HardwareKind.VEHICLE_BLE->"原车蓝牙";HardwareKind.BMS->"BMS 保护板";HardwareKind.CHARGER->"充电器"
    HardwareKind.METER->"计量模块";HardwareKind.TPMS->"胎压传感器";HardwareKind.ANDROID_AUTO->"Android Auto"
    HardwareKind.SENSOR->"传感器";HardwareKind.OTHER->"其他设备"
}
@Composable internal fun rememberAssetCatalog():AssetCatalog?{
    val c=LocalContext.current
    val revision by AssetCatalogService.revision.collectAsState()
    val result by produceState<AssetCatalog?>(null,c,revision){
        value=if(AssetCatalogService.available())withContext(Dispatchers.IO){runCatching{AssetCatalogService.read(c)}.getOrNull()}else null
    }
    return result.takeIf{AssetCatalogService.available()}
}
private fun AssetCatalog.status(ref:AssetRef):String=when(ref.kind){
    AssetKind.VEHICLE->{val v=vehicles.single{it.id==ref.id};if(v.archivedAt!=null)"已归档"else if(selection.vehicle==ref.id)"当前车辆"else "备用车辆"}
    AssetKind.BATTERY->{val b=batteries.single{it.id==ref.id};if(b.archivedAt!=null)"已归档"else listOfNotNull(
        "监控中".takeIf{selection.monitoredBattery==b.id},"正在查看".takeIf{selection.viewedBattery==b.id},
        installedOn(b.id)?.let{name(AssetRef(AssetKind.VEHICLE,it.vehicle))}?: "未装车").joinToString(" · ")}
    AssetKind.DEVICE->{val d=devices.single{it.id==ref.id};if(d.archivedAt!=null)"已归档"else bound(d.id)?.let{name(it.owner)}?:"未绑定"}
}
internal data class AssetDiscoveredDevice(val kind:HardwareKind,val name:String,val address:String,val familyHint:BmsFamily?=null)
@Composable internal fun AssetManagementLive(catalog:AssetCatalog,stopped:Boolean,onView:()->Unit={},discovered:List<AssetDiscoveredDevice> = emptyList(),initialVehicle:AssetId?=null){
    val c=LocalContext.current
    val scope=rememberCoroutineScope()
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf<String?>(null)}
    AssetManagementPanel(catalog,stopped&&!busy,discovered,initialVehicle){command->
        if(!busy){
            busy=true
            scope.launch{
                AssetCatalogService.apply(c,catalog.revision,command).onSuccess{
                    if(command is AssetCommand.ViewBattery)onView()
                }.onFailure{error=it.message?:"资产操作未完成"}
                busy=false
            }
        }
    }
    if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
    error?.let{message->AlertDialog(onDismissRequest={error=null},title={Text("资产操作")},text={Text(message)},confirmButton={TextButton({error=null}){Text("关闭")}})}
}
@Composable internal fun AssetManagementPanel(catalog:AssetCatalog,editable:Boolean,discovered:List<AssetDiscoveredDevice> = emptyList(),initialVehicle:AssetId?=null,onCommand:(AssetCommand)->Unit){
    var adding by rememberSaveable{mutableStateOf(false)}
    var form by remember{mutableStateOf<AssetKind?>(null)}
    var detail by remember(initialVehicle){mutableStateOf(initialVehicle?.takeIf{catalog.vehicles.any{v->v.id==it}}?.let{AssetRef(AssetKind.VEHICLE,it)})}
    var addVehicle by rememberSaveable{mutableStateOf(false)}
    var cloudImport by rememberSaveable{mutableStateOf(false)}
    var appearance by remember{mutableStateOf<AssetId?>(null)}
    var vehicleBle by remember{mutableStateOf<AssetId?>(null)}
    var edit by remember{mutableStateOf<AssetRef?>(null)}
    var chooseInstall by remember{mutableStateOf<AssetId?>(null)}
    var chooseBind by remember{mutableStateOf<AssetId?>(null)}
    var confirm by remember{mutableStateOf<Pair<String,AssetCommand>?>(null)}
    fun request(text:String,command:AssetCommand){confirm=text to command}
    fun select(ref:AssetRef){detail=ref}
    val v=catalog.vehicles.sortedWith(compareBy<VehicleAsset>{it.archivedAt!=null}.thenByDescending{it.id==catalog.selection.vehicle})
    val b=catalog.batteries.sortedWith(compareBy<BatteryAsset>{it.archivedAt!=null}.thenByDescending{it.id==catalog.selection.monitoredBattery}.thenByDescending{it.id==catalog.selection.viewedBattery})
    val devices=catalog.devices.sortedBy{it.archivedAt!=null}
    @Composable fun section(kind:String,title:String,refs:List<AssetRef>,archived:List<AssetRef>){
        DeviceCard(kind,title,DeviceBadge("${refs.size} 个",DeviceTone.IDLE)){
            if(refs.isEmpty())Text("暂无档案",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            refs.forEach{ref->DeviceLink(catalog.name(ref),catalog.status(ref),tag="asset-row-"+ref.id.value){select(ref)}}
            if(archived.isNotEmpty())DeviceDisclosure("已归档","${archived.size} 个"){
                archived.forEach{ref->DeviceLink(catalog.name(ref),"已归档"){select(ref)}}
            }
        }
    }
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Text("资产管理",fontWeight=FontWeight.SemiBold,fontSize=16.sp,modifier=Modifier.weight(1f))
        TextButton(onClick={adding=true},enabled=editable,modifier=Modifier.testTag("asset-add")){Text("＋ 添加")}
    }
    if(!editable)Text("监控中仅查看 · 停车并停止监控后可管理",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
    section("vehicle","车辆管理",v.filter{it.archivedAt==null}.map{AssetRef(AssetKind.VEHICLE,it.id)},v.filter{it.archivedAt!=null}.map{AssetRef(AssetKind.VEHICLE,it.id)})
    section("bms","电池管理",b.filter{it.archivedAt==null}.map{AssetRef(AssetKind.BATTERY,it.id)},b.filter{it.archivedAt!=null}.map{AssetRef(AssetKind.BATTERY,it.id)})
    section("aa","外接设备",devices.filter{it.archivedAt==null}.map{AssetRef(AssetKind.DEVICE,it.id)},devices.filter{it.archivedAt!=null}.map{AssetRef(AssetKind.DEVICE,it.id)})
    if(adding)AlertDialog(onDismissRequest={adding=false},title={Text("添加资产")},text={
        Column{listOf(AssetKind.VEHICLE to "车辆",AssetKind.BATTERY to "电池",AssetKind.DEVICE to "硬件设备").forEach{(kind,title)->
            DeviceLink(title){adding=false;if(kind==AssetKind.VEHICLE)addVehicle=true else form=kind}
        }}
    },confirmButton={TextButton({adding=false}){Text("取消")}})
    if(addVehicle)VehicleAddChoices({addVehicle=false;form=AssetKind.VEHICLE},{addVehicle=false;cloudImport=true},{addVehicle=false})
    if(cloudImport)CloudVehicleImportDialog(catalog,editable,{cloudImport=false}){cmd->cloudImport=false;onCommand(cmd)}
    (form?:edit?.kind)?.let{kind->AssetEditor(kind,catalog,edit,discovered,onDismiss={form=null;edit=null},onSave={cmd->form=null;edit=null;onCommand(cmd)})}
    detail?.let{ref->
        val archived=when(ref.kind){AssetKind.VEHICLE->v.singleOrNull{it.id==ref.id}?.archivedAt;AssetKind.BATTERY->b.singleOrNull{it.id==ref.id}?.archivedAt;AssetKind.DEVICE->devices.singleOrNull{it.id==ref.id}?.archivedAt}!=null
        AlertDialog(onDismissRequest={detail=null},title={Text(catalog.name(ref))},text={
            Column(Modifier.heightIn(max=380.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(3.dp)){
                Text(catalog.status(ref),fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                when(ref.kind){
                    AssetKind.VEHICLE->{
                        val vehicle=v.single{it.id==ref.id}
                        Text(listOf(vehicle.brand,vehicle.model,vehicle.nominalMv?.let{"${it/1000.0} V"}).filter{!it.isNullOrBlank()}.joinToString(" · "),fontSize=12.sp)
                        val installed=catalog.installed(ref.id)
                        Text("安装电池："+(installed?.let{catalog.name(AssetRef(AssetKind.BATTERY,it.battery))}?:"无"),fontSize=13.sp)
                        val owner=AssetRef(AssetKind.VEHICLE,ref.id)
                        val native=catalog.bindings.singleOrNull{it.owner==owner&&it.until==null&&catalog.devices.any{d->d.id==it.device&&d.kind==HardwareKind.VEHICLE_BLE}}
                        Text("原车蓝牙："+(native?.let{catalog.name(AssetRef(AssetKind.DEVICE,it.device))}?:"未绑定"),fontSize=12.sp)
                        installed?.let{relation->
                            val bms=catalog.bindings.singleOrNull{it.owner==AssetRef(AssetKind.BATTERY,relation.battery)&&it.until==null&&catalog.devices.any{d->d.id==it.device&&d.kind==HardwareKind.BMS}}
                            if(bms!=null)DeviceLink("BMS："+catalog.name(AssetRef(AssetKind.DEVICE,bms.device)),tag="asset-vehicle-bms"){detail=AssetRef(AssetKind.DEVICE,bms.device)}
                        }
                        VehicleHistoryMileage(vehicle)
                        if(ref.id in catalog.cloudIdentities)Text("已从云端导入 · 需核对实装电池后显式绑定只读服务",fontSize=12.sp)
                        Text("车辆图片、仪表、智能唤醒及云端设置按当前车辆独立保存。",fontSize=11.sp)
                        if(!archived){
                            DeviceLink("车辆图片及光效",tag="asset-appearance"){appearance=ref.id;detail=null}
                            OutlinedButton({vehicleBle=ref.id;detail=null},enabled=editable,modifier=Modifier.fillMaxWidth()){Text(if(native==null)"绑定已保存原车蓝牙" else "更换原车蓝牙")}
                            native?.let{OutlinedButton({request("解除原车蓝牙绑定？历史不受影响。",AssetCommand.Unbind(it.id));detail=null},enabled=editable,modifier=Modifier.fillMaxWidth()){Text("解绑原车蓝牙")}}
                        }
                        if(!archived){
                            OutlinedButton({request("切换当前车辆？",AssetCommand.SelectVehicle(ref.id));detail=null},enabled=editable&&ref.id!=catalog.selection.vehicle,modifier=Modifier.fillMaxWidth()){Text("设为当前车辆")}
                            OutlinedButton({chooseInstall=ref.id;detail=null},enabled=editable,modifier=Modifier.fillMaxWidth()){Text(if(installed==null)"安装电池" else "更换电池")}
                            installed?.let{OutlinedButton({request("记录电池拆卸？历史不会删除。",AssetCommand.Detach(it.id));detail=null},enabled=editable,modifier=Modifier.fillMaxWidth()){Text("拆卸电池")}}
                        }
                    }
                    AssetKind.BATTERY->{
                        val battery=b.single{it.id==ref.id}
                        Text(listOf(battery.chemistry,battery.nominalMv?.let{"${it/1000.0} V"},battery.ratedMah?.let{"${it/1000.0} Ah"},battery.series?.let{"${it}S"}).filter{!it.isNullOrBlank()}.joinToString(" · "),fontSize=12.sp)
                        OutlinedButton({onCommand(AssetCommand.ViewBattery(ref.id));detail=null},modifier=Modifier.fillMaxWidth().testTag("asset-view-battery")){Text("查看电池历史")}
                        if(!archived)OutlinedButton({request("切换监控电池？查看历史不会改变安装关系。",AssetCommand.MonitorBattery(ref.id));detail=null},enabled=editable&&ref.id!=catalog.selection.monitoredBattery,modifier=Modifier.fillMaxWidth()){Text("设为监控电池")}
                    }
                    AssetKind.DEVICE->{
                        val device=devices.single{it.id==ref.id}
                        Text(device.kind.label()+" · "+device.protocol.ifBlank{"协议待核验"},fontSize=12.sp)
                        val bind=catalog.bound(ref.id)
                        if(!archived){
                            if(bind==null)OutlinedButton({chooseBind=ref.id;detail=null},enabled=editable,modifier=Modifier.fillMaxWidth()){Text("绑定到资产")}
                            else OutlinedButton({request("解除绑定？原历史归属不会变化。",AssetCommand.Unbind(bind.id));detail=null},enabled=editable,modifier=Modifier.fillMaxWidth()){Text("解除绑定")}
                        }
                    }
                }
                if(!archived){
                    OutlinedButton({edit=ref;detail=null},enabled=editable,modifier=Modifier.fillMaxWidth()){Text("编辑档案")}
                    TextButton({request("归档该资产？历史仍可查看。",AssetCommand.Archive(ref));detail=null},enabled=editable){Text("归档")}
                    if(ref in catalog.emptyDeletable)TextButton({request("删除从未使用的空档案？不存在历史或关联；身份将保留删除标记，不会重复使用。",AssetCommand.DeleteEmpty(ref));detail=null},enabled=editable){Text("删除空档案",color=MaterialTheme.colorScheme.error)}
                }else OutlinedButton({request("恢复该资产档案？",AssetCommand.Restore(ref));detail=null},enabled=editable){Text("恢复档案")}
            }
        },confirmButton={TextButton({detail=null}){Text("关闭")}})
    }
    appearance?.let{id->
        val v1=catalog.vehicles.singleOrNull{it.id==id&&it.archivedAt==null}
        if(v1!=null)AlertDialog(onDismissRequest={appearance=null},title={Text("车辆外观")},text={
            Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState())){HomeVehicleAppearanceSettings(id,v1.name,MonitorService.data.value.aaConnected)}
        },confirmButton={TextButton({appearance=null}){Text("完成")}})
    }
    vehicleBle?.let{id->
        val owner=AssetRef(AssetKind.VEHICLE,id)
        val old=catalog.bindings.singleOrNull{it.owner==owner&&it.until==null&&catalog.devices.any{d->d.id==it.device&&d.kind==HardwareKind.VEHICLE_BLE}}
        val choices=devices.filter{it.kind==HardwareKind.VEHICLE_BLE&&it.archivedAt==null&&catalog.bound(it.id)==null&&it.bluetoothAddress!=null}
        AlertDialog(onDismissRequest={vehicleBle=null},title={Text("绑定原车蓝牙")},text={Column(Modifier.heightIn(max=300.dp).verticalScroll(rememberScrollState())){
            Text("只能选择未绑定且已确认属于此车的硬件。未保存硬件时，先停车扫描，在外接设备添加档案。",fontSize=12.sp)
            choices.forEach{d->DeviceLink(d.name,d.normalizedAddress?.takeLast(5)?:""){vehicleBle=null;request("确认该设备真实对应此车辆？",AssetCommand.Bind(d.id,owner,old?.id))}}
        }},confirmButton={TextButton({vehicleBle=null}){Text("关闭")}})
    }
    chooseInstall?.let{vehicle->
        val old=catalog.installed(vehicle)
        AlertDialog(onDismissRequest={chooseInstall=null},title={Text("选择电池")},text={Column(Modifier.heightIn(max=300.dp).verticalScroll(rememberScrollState())){
            val choices=b.filter{it.archivedAt==null&&catalog.installedOn(it.id)==null}
            if(choices.isEmpty())Text("没有未安装的可用电池")
            choices.forEach{battery->DeviceLink(battery.name,battery.nominalMv?.let{"${it/1000.0} V"}?:"未填写电压"){
                chooseInstall=null;request("确认车辆和电池实际兼容、已停车，并完成物理安装？此操作仅记录档案。",AssetCommand.Install(vehicle,battery.id,old?.id,true))
            }}
        }},confirmButton={TextButton({chooseInstall=null}){Text("取消")}})
    }
    chooseBind?.let{id->
        val device=devices.single{it.id==id}
        val refs=v.filter{it.archivedAt==null}.map{AssetRef(AssetKind.VEHICLE,it.id)}+b.filter{it.archivedAt==null}.map{AssetRef(AssetKind.BATTERY,it.id)}
        AlertDialog(onDismissRequest={chooseBind=null},title={Text("选择绑定资产")},text={Column(Modifier.heightIn(max=300.dp).verticalScroll(rememberScrollState())){
            refs.filter{AssetRules.ownerAllowed(device.kind,it.kind)}.forEach{ref->
                val old=catalog.bindings.singleOrNull{bind->bind.owner==ref&&bind.until==null&&bind.slot=="main"&&devices.single{it.id==bind.device}.kind==device.kind}
                DeviceLink(catalog.name(ref),if(old==null)"绑定" else "更换现有设备"){chooseBind=null;request("确认绑定的是真实对应硬件？更换后原历史仍保留。",AssetCommand.Bind(id,ref,old?.id))}
            }
        }},confirmButton={TextButton({chooseBind=null}){Text("取消")}})
    }
    confirm?.let{(message,command)->AlertDialog(onDismissRequest={confirm=null},title={Text("确认资产操作")},text={Text(message)},
        confirmButton={TextButton({confirm=null;onCommand(command)},enabled=editable){Text("确认")}},dismissButton={TextButton({confirm=null}){Text("取消")}})}
}
@Composable internal fun AssetEditor(kind:AssetKind,catalog:AssetCatalog,ref:AssetRef?,discovered:List<AssetDiscoveredDevice>,onDismiss:()->Unit,onSave:(AssetCommand)->Unit){
    val vehicle=catalog.vehicles.firstOrNull{it.id==ref?.id}
    val battery=catalog.batteries.firstOrNull{it.id==ref?.id}
    val device=catalog.devices.firstOrNull{it.id==ref?.id}
    var name by remember{mutableStateOf(ref?.let(catalog::name)?:"")}
    var brand by remember{mutableStateOf(vehicle?.brand?:battery?.brand?:"")}
    var model by remember{mutableStateOf(vehicle?.model?:battery?.model?:"")}
    var voltage by remember{mutableStateOf((vehicle?.nominalMv?:battery?.nominalMv)?.let{(it/1000.0).toString()}?:"")}
    var capacity by remember{mutableStateOf(battery?.ratedMah?.let{(it/1000.0).toString()}?:"")}
    var chemistry by remember{mutableStateOf(battery?.chemistry?:"")}
    var nominalEnergy by remember{mutableStateOf(battery?.nominalWh?.let{(it/1000.0).toString()}?:"")}
    var parallel by remember{mutableStateOf(battery?.parallel?.toString()?:"")}
    var odometer by remember{mutableStateOf(vehicle?.odometerBaselineMeters?.let{(it/1000.0).toString()}?:"")}
    fun dateText(t:Long?)=t?.let{java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()}?:""
    var manufactured by remember{mutableStateOf(dateText(battery?.manufacturedAt))}
    var enabledAt by remember{mutableStateOf(dateText(battery?.enabledAt))}
    var series by remember{mutableStateOf(battery?.series?.toString()?:"")}
    var hardware by remember{mutableStateOf(device?.kind?:HardwareKind.BMS)}
    var protocol by remember{mutableStateOf(device?.protocol?:"")}
    var family by remember{mutableStateOf(BmsDeviceProfile.family(device?.protocol.orEmpty())?:BmsFamily.ANT)}
    var jkVariant by remember{mutableStateOf(BmsDeviceProfile.variant(device?.protocol))}
    var address by remember{mutableStateOf(device?.bluetoothAddress?:"")}
    var error by remember{mutableStateOf<String?>(null)}
    fun scaled(raw:String)=raw.trim().takeIf{it.isNotEmpty()}?.let{val n=it.toDouble();require(n.isFinite()&&n>0&&n<1000000);(n*1000).toInt()}
    fun date(raw:String)=raw.trim().takeIf{it.isNotEmpty()}?.let{java.time.LocalDate.parse(it).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()}
    fun odometerMeters()=odometer.trim().takeIf{it.isNotEmpty()}?.let{val n=it.toDouble();require(n.isFinite()&&n>=0&&n<=10000000);(n*1000).toLong()}
    fun command():AssetCommand{
        val now=System.currentTimeMillis();val n=AssetRules.name(name)
        return when(kind){
            AssetKind.VEHICLE->if(vehicle==null)AssetCommand.AddVehicle(VehicleAsset(name=n,brand=brand,model=model,nominalMv=scaled(voltage),odometerBaselineMeters=odometerMeters(),createdAt=now))else AssetCommand.EditVehicle(vehicle.copy(name=n,brand=brand,model=model,nominalMv=scaled(voltage)))
            AssetKind.BATTERY->if(battery==null)AssetCommand.AddBattery(BatteryAsset(name=n,brand=brand,model=model,chemistry=chemistry,nominalMv=scaled(voltage),ratedMah=scaled(capacity),nominalWh=scaled(nominalEnergy),series=series.trim().takeIf{it.isNotEmpty()}?.toInt(),parallel=parallel.trim().takeIf{it.isNotEmpty()}?.toInt(),manufacturedAt=date(manufactured),enabledAt=date(enabledAt),createdAt=now))else AssetCommand.EditBattery(battery.copy(name=n,brand=brand,model=model,chemistry=chemistry,nominalMv=scaled(voltage),ratedMah=scaled(capacity),nominalWh=scaled(nominalEnergy),series=series.trim().takeIf{it.isNotEmpty()}?.toInt(),parallel=parallel.trim().takeIf{it.isNotEmpty()}?.toInt(),manufacturedAt=date(manufactured),enabledAt=date(enabledAt)))
            AssetKind.DEVICE->if(device==null)AssetCommand.AddDevice(DeviceAsset(kind=hardware,name=n,protocol=if(hardware==HardwareKind.BMS)BmsDeviceProfile.protocolFor(family,jkVariant) else protocol,bluetoothAddress=address.trim().takeIf{it.isNotEmpty()},createdAt=now))else AssetCommand.EditDevice(device.copy(name=n,protocol=protocol))
        }
    }
    AlertDialog(onDismissRequest=onDismiss,title={Text(if(ref==null)"添加档案" else "编辑档案")},text={
        Column(Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(3.dp)){
            OutlinedTextField(name,{name=it},label={Text("名称")},singleLine=true,modifier=Modifier.testTag("asset-editor-name"))
            if(kind!=AssetKind.DEVICE){
                OutlinedTextField(brand,{brand=it},label={Text("品牌（可选）")},singleLine=true)
                OutlinedTextField(model,{model=it},label={Text("型号（可选）")},singleLine=true)
                OutlinedTextField(voltage,{voltage=it},label={Text("标称电压 V")},singleLine=true)
                if(kind==AssetKind.VEHICLE)OutlinedTextField(odometer,{odometer=it},label={Text("已有累计里程 km")},singleLine=true,enabled=vehicle==null)
            }
            if(kind==AssetKind.BATTERY){
                OutlinedTextField(capacity,{capacity=it},label={Text("标称容量 Ah")},singleLine=true)
                OutlinedTextField(series,{series=it},label={Text("串数")},singleLine=true)
                OutlinedTextField(parallel,{parallel=it},label={Text("并数")},singleLine=true)
                OutlinedTextField(chemistry,{chemistry=it},label={Text("电芯类型")},singleLine=true)
                OutlinedTextField(nominalEnergy,{nominalEnergy=it},label={Text("标称能量 kWh")},singleLine=true)
                OutlinedTextField(manufactured,{manufactured=it},label={Text("生产日期 YYYY-MM-DD")},singleLine=true)
                OutlinedTextField(enabledAt,{enabledAt=it},label={Text("启用日期 YYYY-MM-DD")},singleLine=true)
            }
            if(kind==AssetKind.DEVICE){
                if(device==null&&discovered.isNotEmpty())DeviceDisclosure("从已扫描设备填写","请确认自己的硬件"){
                    discovered.distinctBy{it.kind to it.address}.forEach{candidate->DeviceLink(candidate.name,candidate.kind.label()+" · "+candidate.address.takeLast(5)){
                        hardware=candidate.kind;name=candidate.name;address=candidate.address;candidate.familyHint?.let{family=it;jkVariant=null}
                    }}
                }
                if(device==null)HardwareKind.entries.forEach{h->Row(verticalAlignment=Alignment.CenterVertically){RadioButton(hardware==h,{hardware=h});Text(h.label())}}
                else Text(device.kind.label())
                if(hardware==HardwareKind.BMS&&device==null){
                    Text("保护板品牌",fontSize=12.sp)
                    listOf(BmsFamily.ANT,BmsFamily.JBD,BmsFamily.JK).forEach{f->Row(verticalAlignment=Alignment.CenterVertically){
                        RadioButton(family==f,{family=f;jkVariant=null});Text(f.title)
                    }}
                    if(family==BmsFamily.JK){
                        Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                            FilterChip(jkVariant==null,{jkVariant=null},label={Text("自动核验",fontSize=11.sp)})
                            JkVariant.entries.forEach{v->FilterChip(jkVariant==v,{jkVariant=v},label={Text(if(v==JkVariant.JK02_24S)"24S" else "32S",fontSize=11.sp)})}
                        }
                    }
                    Text("实际连接时核验只读协议响应",fontSize=11.sp)
                }else OutlinedTextField(protocol,{protocol=it},label={Text("协议说明（可选）")},singleLine=true,enabled=hardware!=HardwareKind.BMS)
                OutlinedTextField(address,{address=it},label={Text("已验证蓝牙标识（可选）")},singleLine=true,enabled=device==null)
                Text("仅保存档案，不发送指令",fontSize=11.sp)
            }
            error?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=12.sp)}
        }
    },confirmButton={TextButton({runCatching{command()}.onSuccess(onSave).onFailure{error="请检查填写内容"}}){Text("保存")}},dismissButton={TextButton(onDismiss){Text("取消")}})
}
