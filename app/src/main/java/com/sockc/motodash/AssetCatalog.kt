package com.sockc.motodash

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow

/** UI-facing snapshot. Never substitutes a viewed battery for the active connection. */
internal data class AssetCatalog(
    val vehicles:List<VehicleAsset>,val batteries:List<BatteryAsset>,val devices:List<DeviceAsset>,
    val installations:List<BatteryInstallation>,val bindings:List<DeviceBinding>,val selection:AssetSelection,
    val emptyDeletable:Set<AssetRef> = emptySet(),val cloudIdentities:Map<AssetId,String> = emptyMap()
){
    val revision:String get()=MessageDigest.getInstance("SHA-256").digest(copy(emptyDeletable=emptySet()).toString().let{if(cloudIdentities.isEmpty())it.removeSuffix(", cloudIdentities={})")+")" else it}.toByteArray(Charsets.UTF_8))
        .joinToString(""){"%02x".format(it.toInt() and 255)}
    fun installed(vehicle:AssetId)=installations.singleOrNull{it.vehicle==vehicle&&it.slot=="main"&&it.until==null}
    fun installedOn(battery:AssetId)=installations.singleOrNull{it.battery==battery&&it.until==null}
    fun bound(device:AssetId)=bindings.singleOrNull{it.device==device&&it.until==null}
    fun name(ref:AssetRef)=when(ref.kind){
        AssetKind.VEHICLE->vehicles.firstOrNull{it.id==ref.id}?.name
        AssetKind.BATTERY->batteries.firstOrNull{it.id==ref.id}?.name
        AssetKind.DEVICE->devices.firstOrNull{it.id==ref.id}?.name
    }?:"未知资产"
    companion object{
        fun read(repo:AssetRepository):AssetCatalog{
            val vehicles=repo.vehicles();val batteries=repo.batteries();val devices=repo.devices()
            val refs=vehicles.map{AssetRef(AssetKind.VEHICLE,it.id)}+batteries.map{AssetRef(AssetKind.BATTERY,it.id)}+devices.map{AssetRef(AssetKind.DEVICE,it.id)}
            return AssetCatalog(vehicles,batteries,devices,repo.installations(),repo.bindings(),repo.selection(),refs.filter(repo::canDeleteEmpty).toSet(),repo.cloudIdentities())
        }
    }
}
internal sealed interface AssetCommand{
    data class AddVehicle(val value:VehicleAsset):AssetCommand
    data class ImportCloudVehicle(val value:VehicleAsset,val identity:String):AssetCommand
    data class ClaimCloudVehicle(val id:AssetId,val identity:String):AssetCommand
    data class AddBattery(val value:BatteryAsset):AssetCommand
    data class AddDevice(val value:DeviceAsset):AssetCommand
    data class Rename(val ref:AssetRef,val name:String):AssetCommand
    data class EditVehicle(val value:VehicleAsset):AssetCommand
    data class EditBattery(val value:BatteryAsset):AssetCommand
    data class EditDevice(val value:DeviceAsset):AssetCommand
    data class SelectVehicle(val id:AssetId):AssetCommand
    data class MonitorBattery(val id:AssetId?):AssetCommand
    data class ViewBattery(val id:AssetId?):AssetCommand
    data class Install(val vehicle:AssetId,val battery:AssetId,val replace:AssetId?=null,val confirmedCompatible:Boolean=false):AssetCommand
    data class Detach(val relation:AssetId):AssetCommand
    data class Bind(val device:AssetId,val owner:AssetRef,val replace:AssetId?=null):AssetCommand
    data class Unbind(val relation:AssetId):AssetCommand
    data class DeleteEmpty(val ref:AssetRef):AssetCommand
    data class Archive(val ref:AssetRef):AssetCommand
    data class Restore(val ref:AssetRef):AssetCommand
}
internal data class AssetConnectionTargets(val bmsAddress:String?,val vehicleAddress:String?,val vehicleName:String?){
    companion object{
        fun from(t:CaptureTopology,c:AssetCatalog)=AssetConnectionTargets(t.bms?.address,t.vehicle?.address,c.vehicles.firstOrNull{it.id==t.selection.vehicle}?.name)
    }
}
/** Draft mutation transaction. Caller owns the stopped-service fence. A stale UI
 * snapshot, invalid relation or voltage mismatch rolls back all asset changes. */
internal object AssetCatalogTransaction{
    fun apply(db:SQLiteDatabase,expected:String,command:AssetCommand,at:Long,stopped:Boolean,
        after:(AssetCatalog,AssetConnectionTargets)->Unit={_,_->}):AssetCatalog{
        require(stopped||command is AssetCommand.ViewBattery){"请先停车并停止监控"}
        AssetRules.time(at)
        check(!db.inTransaction())
        db.beginTransaction()
        try{
            val repo=AssetRepository(db,true)
            val before=AssetCatalog.read(repo)
            require(before.revision==expected){"资产已变化，请刷新后重试"}
            val sel=before.selection
            when(command){
                is AssetCommand.AddVehicle->repo.createVehicle(command.value.copy(createdAt=at))
                is AssetCommand.ImportCloudVehicle->{
                    require(AssetRules.validPack(command.identity)&&command.identity !in before.cloudIdentities.values){"该云端车辆已存在于车辆档案（含归档）"}
                    repo.createVehicle(command.value.copy(createdAt=at));AssetCloudIdentity.bind(db,command.value.id,command.identity)
                }
                is AssetCommand.ClaimCloudVehicle->{
                    require(sel.vehicle==command.id&&AssetRules.validPack(command.identity)){"当前车辆已改变"}
                    val existing=before.cloudIdentities[command.id]
                    require(existing==null||existing==command.identity){"该档案已经关联其他云端车辆"}
                    require(before.cloudIdentities.none{it.key!=command.id&&it.value==command.identity}){"该云端车辆已存在"}
                    if(existing==null)AssetCloudIdentity.bind(db,command.id,command.identity)
                }
                is AssetCommand.AddBattery->repo.createBattery(command.value.copy(createdAt=at))
                is AssetCommand.AddDevice->repo.createDevice(command.value.copy(createdAt=at))
                is AssetCommand.Rename->repo.rename(command.ref,command.name,at)
                is AssetCommand.EditVehicle->repo.editVehicle(command.value,at)
                is AssetCommand.EditBattery->repo.editBattery(command.value,at)
                is AssetCommand.EditDevice->repo.editDevice(command.value,at)
                is AssetCommand.ViewBattery->repo.select(sel.copy(viewedBattery=command.id))
                is AssetCommand.SelectVehicle->{
                    require(before.vehicles.any{it.id==command.id&&it.archivedAt==null})
                    val battery=before.installed(command.id)?.battery
                    repo.select(AssetSelection(command.id,battery,battery))
                }
                is AssetCommand.MonitorBattery->{
                    val installation=command.id?.let(before::installedOn)
                    require(installation==null||installation.vehicle==sel.vehicle){"该电池已安装在其他车辆"}
                    repo.select(sel.copy(monitoredBattery=command.id,viewedBattery=command.id?:sel.viewedBattery))
                }
                is AssetCommand.Install->{
                    val v=before.vehicles.single{it.id==command.vehicle&&it.archivedAt==null}
                    val b=before.batteries.single{it.id==command.battery&&it.archivedAt==null}
                    require(before.installedOn(b.id)==null){"该电池已安装"}
                    require(v.nominalMv==null||b.nominalMv==null||v.nominalMv==b.nominalMv){"标称电压不匹配"}
                    require(command.confirmedCompatible){"请确认车辆与电池实际兼容"}
                    val old=before.installed(v.id)
                    require(old?.id==command.replace){"安装关系已变化"}
                    if(old==null)repo.install(BatteryInstallation(vehicle=v.id,battery=b.id,from=at))
                    else repo.replaceBattery(old.id,b.id,at)
                    if(sel.vehicle==v.id&&(sel.monitoredBattery==old?.battery||sel.monitoredBattery==null))
                        repo.select(sel.copy(monitoredBattery=b.id,viewedBattery=if(sel.viewedBattery==old?.battery||sel.viewedBattery==null)b.id else sel.viewedBattery))
                }
                is AssetCommand.Detach->{
                    val old=before.installations.single{it.id==command.relation&&it.until==null}
                    repo.detach(old.id,at)
                    if(sel.monitoredBattery==old.battery)repo.select(sel.copy(monitoredBattery=null))
                }
                is AssetCommand.Bind->{
                    val d=before.devices.single{it.id==command.device&&it.archivedAt==null}
                    require(before.bound(d.id)==null){"设备已绑定"}
                    require(AssetRules.ownerAllowed(d.kind,command.owner.kind))
                    val old=before.bindings.singleOrNull{it.owner==command.owner&&it.slot=="main"&&it.until==null&&
                        before.devices.single{device->device.id==it.device}.kind==d.kind}
                    require(old?.id==command.replace){"绑定关系已变化"}
                    if(old==null)repo.bind(DeviceBinding(device=d.id,owner=command.owner,from=at))
                    else repo.replaceDevice(old.id,d.id,at)
                }
                is AssetCommand.Unbind->repo.unbind(command.relation,at)
                is AssetCommand.DeleteEmpty->repo.deleteEmpty(command.ref,at)
                is AssetCommand.Archive->{
                    // Archived history may still be viewed; active installations
                    // and bindings require explicit removal, not silent detach.
                    require(command.ref.id!=sel.vehicle&&command.ref.id!=sel.monitoredBattery){"请先切换当前监控资产"}
                    repo.archive(command.ref,at)
                }
                is AssetCommand.Restore->repo.restore(command.ref,at)
            }
            val next=AssetCatalog.read(repo)
            val topology=CaptureTopology.resolve(repo,at)
            after(next,AssetConnectionTargets.from(topology,next))
            db.setTransactionSuccessful()
            return next
        }finally{db.endTransaction()}
    }
}
internal object AssetCatalogService{
    val revision=MutableStateFlow(0L)
    fun available()=AssetRuntimeCutover.active&&AssetActivationPolicy.READY&&AssetCaptureRuntime.ENABLED&&AssetMigration.RUNTIME_ENABLED
    fun read(c:Context):AssetCatalog?{
        if(!available())return null
        return SessionStore.backupAccess(c){d->
            if(!AssetHistoryIndex.exists(d,"asset_migration_run"))return@backupAccess null
            if(!d.rawQuery("SELECT state FROM asset_migration_run WHERE id=1",null).use{it.moveToFirst()&&it.getString(0)=="VERIFIED"})return@backupAccess null
            AssetProjectionCache.install(d)
            AssetCatalog.read(AssetRepository(d))
        }
    }
    suspend fun apply(c:Context,expected:String,command:AssetCommand):Result<AssetCatalog>{
        // Real commands remain closed until migration, backup and switch
        // acceptance. View changes cannot wake hardware even when later enabled.
        if(!available())return Result.failure(IllegalStateException("资产管理尚未通过正式启用验收"))
        return AssetSwitchCoordinator.apply(c,expected,command).onSuccess{revision.value++}
    }
}

