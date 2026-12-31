package com.sockc.motodash

import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale

/** Exercises the real restored catalog, journal and capture attribution without
 * touching preferences, opening Bluetooth or inserting synthetic raw history. */
internal object AssetReleaseRehearsal {
    private data class Kit(val vehicle:VehicleAsset,val battery:BatteryAsset,val bms:DeviceAsset,val ble:DeviceAsset)
    private fun originalFingerprint(db:SQLiteDatabase,excluded:List<String>):String {
        val digest=MessageDigest.getInstance("SHA-256")
        for(name in listOf("asset_record_owners","asset_migration_refs","asset_migration_packs","asset_legacy_pack_aliases")){
            val spec=AssetBackupMetadata.specs.single{it.name==name}
            val where=if(name=="asset_record_owners"&&excluded.isNotEmpty())" WHERE original_key NOT IN ("+excluded.joinToString(","){"?"}+")" else ""
            val args=if(where.isEmpty())null else excluded.toTypedArray()
            digest.update((name+"\n").toByteArray(Charsets.UTF_8))
            db.rawQuery("SELECT "+spec.cols.joinToString(",")+" FROM "+name+where+" ORDER BY "+spec.pk.joinToString(","),args).use{q->
                while(q.moveToNext()){
                    val row=JSONArray()
                    for(i in spec.cols.indices)row.put(if(q.isNull(i))JSONObject.NULL else q.getString(i))
                    digest.update((row.toString()+"\n").toByteArray(Charsets.UTF_8))
                }
            }
        }
        return digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    }

    fun verify(db:SQLiteDatabase,now:Long) {
        val initial=AssetCatalog.read(AssetRepository(db))
        val original=originalFingerprint(db,emptyList())
        var catalog=initial
        var at=now+1
        fun apply(command:AssetCommand,stopped:Boolean=true,journal:Boolean=false){
            catalog=AssetCatalogTransaction.apply(db,catalog.revision,command,at++,stopped){c,t->
                if(journal)AssetSwitchJournal.write(db,c,t)
            }
        }
        val used=initial.devices.mapNotNull{it.normalizedAddress}.toMutableSet()
        var serial=1
        fun address():String {
            while(true){
                val suffix=serial++
                val candidate=String.format(Locale.ROOT,"02:35:00:%02X:%02X:%02X",(suffix shr 16) and 255,(suffix shr 8) and 255,suffix and 255)
                if(used.add(candidate))return candidate
            }
        }
        fun kit(label:String):Kit {
            val v=VehicleAsset(name="隔离验收车 "+label,nominalMv=72000,createdAt=at)
            val b=BatteryAsset(name="隔离验收电池 "+label,nominalMv=72000,ratedMah=135000,createdAt=at)
            val d=DeviceAsset(name="隔离验收 BMS "+label,kind=HardwareKind.BMS,bluetoothAddress=address(),createdAt=at)
            val ble=DeviceAsset(name="隔离验收原车 "+label,kind=HardwareKind.VEHICLE_BLE,bluetoothAddress=address(),createdAt=at)
            apply(AssetCommand.AddVehicle(v));apply(AssetCommand.AddBattery(b))
            apply(AssetCommand.AddDevice(d));apply(AssetCommand.AddDevice(ble))
            apply(AssetCommand.Install(v.id,b.id,confirmedCompatible=true))
            apply(AssetCommand.Bind(d.id,AssetRef(AssetKind.BATTERY,b.id)))
            apply(AssetCommand.Bind(ble.id,AssetRef(AssetKind.VEHICLE,v.id)))
            return Kit(v,b,d,ble)
        }
        val a=kit("A");val b=kit("B")
        fun topology()=CaptureTopology.resolve(AssetRepository(db),at)
        fun rejected(command:AssetCommand,stopped:Boolean=true,revision:String=catalog.revision){
            check(runCatching{AssetCatalogTransaction.apply(db,revision,command,at++,stopped)}.isFailure)
            check(AssetCatalog.read(AssetRepository(db))==catalog)
        }
        rejected(AssetCommand.SelectVehicle(a.vehicle.id),false)
        rejected(AssetCommand.SelectVehicle(a.vehicle.id),revision=initial.revision)
        rejected(AssetCommand.Install(b.vehicle.id,a.battery.id,confirmedCompatible=true))
        fun select(k:Kit){
            apply(AssetCommand.SelectVehicle(k.vehicle.id),journal=true)
            val t=topology()
            check(t.selection.vehicle==k.vehicle.id&&t.selection.monitoredBattery==k.battery.id)
            check(t.bms?.scope?.device==k.bms.id&&t.bms?.address==k.bms.normalizedAddress)
            check(t.vehicle?.scope?.device==k.ble.id&&t.vehicle?.address==k.ble.normalizedAddress&&t.canRide)
            val intent=checkNotNull(AssetSwitchJournal.read(db))
            check(intent.pending&&intent.revision==catalog.revision&&intent.targets==AssetConnectionTargets.from(t,catalog))
            check(runCatching{AssetSwitchJournal.acknowledge(db,initial.revision)}.isFailure)
            check(AssetSwitchJournal.read(db)==intent)
            AssetSwitchJournal.acknowledge(db,intent.revision)
            check(AssetSwitchJournal.read(db)==intent.copy(pending=false))
        }
        val originalProfiles=initial.vehicles.associate{it.id to AssetVehicleProfiles.read(db,it.id)}
        val pa=JSONObject().put("settings",JSONObject().put("aa_anim_standby_theme","HALO").put("aa_anim_charge_theme","RING")).put("images",JSONObject()).toString()
        val pb=JSONObject().put("settings",JSONObject().put("aa_anim_standby_theme","DIGITAL").put("aa_anim_charge_theme","BAR")).put("images",JSONObject()).toString()
        AssetVehicleProfiles.save(db,a.vehicle.id,pa,at++)
        // Leave B initially unconfigured: never copy A's or the migrated profile.
        check(AssetVehicleProfiles.read(db,b.vehicle.id)==null)
        AssetVehicleProfiles.save(db,b.vehicle.id,pb,at++)
        select(a)
        val ta=topology()
        val router=AssetCaptureRouter(ta)
        val tokenA=checkNotNull(router.connect(CaptureSource.BMS,a.bms.id,a.bms.normalizedAddress,at++))
        val speedA=checkNotNull(router.connect(CaptureSource.VEHICLE_BLE,a.ble.id,a.ble.normalizedAddress,at++))
        check(router.paired(checkNotNull(router.stamp(tokenA,at)),checkNotNull(router.stamp(speedA,at))))
        AssetCaptureRegistry.register(db,tokenA.scope,at++)
        fun record(token:CaptureToken,kind:SessionKind):Pair<SessionRecord,CaptureSession>{
            val start=at++
            val pin=checkNotNull(router.beginSession(AssetId.new().value,kind,checkNotNull(router.stamp(token,start)),start))
            val row=SessionRecord(pin.id,token.scope.storageKey,kind,start,at++,startSoc=90,maxDelta=5,maxTemp=20)
            AssetBackupMetadata.transaction(db){AssetCaptureRegistry.rememberSession(db,row,pin)}
            return row to pin
        }
        val (rideA,pinA)=record(tokenA,SessionKind.RIDE)
        apply(AssetCommand.ViewBattery(b.battery.id),stopped=false)
        check(topology().selection.viewedBattery==b.battery.id&&ta.sameCapture(topology()))
        check(router.transition(topology())&&router.stamp(tokenA,at)!=null)
        rejected(AssetCommand.MonitorBattery(b.battery.id))
        rejected(AssetCommand.SelectVehicle(b.vehicle.id),false)
        check(router.finish(pinA.id)==pinA)
        select(b)
        check(router.transition(topology()))
        check(router.stamp(tokenA,at)==null&&router.stamp(speedA,at)==null)
        check(router.connect(CaptureSource.BMS,a.bms.id,a.bms.normalizedAddress,at)==null)
        val tokenB=checkNotNull(router.connect(CaptureSource.BMS,b.bms.id,b.bms.normalizedAddress,at++))
        check(tokenA.scope.storageKey!=tokenB.scope.storageKey)
        AssetCaptureRegistry.register(db,tokenB.scope,at++)
        val (chargeB,pinB)=record(tokenB,SessionKind.CHARGE)
        check(!router.transition(ta))
        check(router.finish(pinB.id)==pinB)
        select(a)
        check(router.transition(topology())&&router.stamp(tokenB,at)==null)
        val reconnected=checkNotNull(router.connect(CaptureSource.BMS,a.bms.id,a.bms.normalizedAddress,at++))
        check(reconnected.scope==tokenA.scope&&reconnected!=tokenA)
        val index=AssetHistoryIndex.read(db)
        val ride=index.session(rideA);val charge=index.session(chargeB)
        check(ride.confirmed&&ride.vehicle==a.vehicle.id&&ride.battery==a.battery.id&&ride.device==a.bms.id)
        check(charge.confirmed&&charge.vehicle==null&&charge.battery==b.battery.id&&charge.device==b.bms.id)
        check(AssetHistoryFilter(vehicle=a.vehicle.id,battery=a.battery.id).matches(ride))
        check(!AssetHistoryFilter(battery=a.battery.id).matches(charge)&&!AssetHistoryFilter(battery=b.battery.id).matches(ride))
        check(AssetModelKeys.engine(a.battery.id)!=AssetModelKeys.engine(b.battery.id))
        check(AssetModelKeys.range(a.vehicle.id,a.battery.id)!=AssetModelKeys.range(b.vehicle.id,b.battery.id))
        check(originalFingerprint(db,listOf(rideA.id,chargeB.id))==original){"原始历史归属或来源引用发生变化"}
        check(originalProfiles.all{(id,raw)->AssetVehicleProfiles.read(db,id)==raw})
        check(AssetVehicleProfiles.read(db,a.vehicle.id)==pa&&AssetVehicleProfiles.read(db,b.vehicle.id)==pb)
        check(AssetVehicleProfiles.decode(pa).settings!=AssetVehicleProfiles.decode(pb).settings)
        // Synthetic owner rows exist only in this restored scratch database;
        // no session/checkpoint row was invented in the raw historical tables.
    }
}
