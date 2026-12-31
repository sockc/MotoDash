package com.sockc.motodash

import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Base64
import java.io.ByteArrayOutputStream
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

    /** Synthetic display-only fixture. This is serialized into the restored scratch
     * catalog, never written into the owner's wallpaper or preference files. */
    internal fun profileFixture(a:Boolean):String {
        fun jpeg(color:Int):String {
            val image=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888)
            return try {
                image.eraseColor(color)
                ByteArrayOutputStream().use{out->
                    check(image.compress(Bitmap.CompressFormat.JPEG,90,out))
                    Base64.encodeToString(out.toByteArray(),Base64.NO_WRAP)
                }
            }finally{image.recycle()}
        }
        val settings=JSONObject()
            .put("aa_anim_boot",a).put("aa_anim_standby",!a).put("aa_anim_charge",a)
            .put("aa_anim_standby_theme",if(a)"HALO" else "DIGITAL")
            .put("aa_anim_charge_theme",if(a)"RING" else "BAR")
            .put("aa_anim_rate",if(a)"LOW" else "STATIC")
            .put("aa_anim_wallpaper",a).put("aa_anim_random",!a)
            .put("aa_surface_theme",if(a)"day" else "night")
            .put("aa_dashboard_theme",if(a)"GT" else "CYBER")
            .put("aa_native_tabs",a)
            .put("aa_wall_brightness",if(a)10 else 35)
            .put("aa_wall_opacity",if(a)95 else 80)
             .put("aa_theme_GT_styled_wide",if(a)"CURRENT,AVERAGE,TRIP_DISTANCE,VOLTAGE,DELTA,TEMP" else "VOLTAGE,CURRENT,DELTA,TEMP,TRIP_AH,TRIP_EFF")
            .put("aa_theme_GT_styled_compact",if(a)"TRIP_DISTANCE,AVERAGE,CURRENT,TRIP_EFF" else "VOLTAGE,DELTA,REMAIN,TEMP")
            .put("aa_theme_CYBER_styled_wide",if(a)"VOLTAGE,CURRENT,DELTA,TEMP" else "REMAIN,TRIP_AH,TRIP_EFF,DELTA")
            .put("aa_theme_CYBER_styled_compact",if(a)"TRIP_DISTANCE,AVERAGE,CURRENT,TRIP_EFF" else "CURRENT,VOLTAGE,DELTA,TEMP")
        val images=JSONObject()
            .put("aa_wall_day.jpg",jpeg(if(a)Color.RED else Color.BLUE))
            .put("aa_wall_night.jpg",jpeg(if(a)Color.GREEN else Color.YELLOW))
        val automation=if(a)AssetAutomationSettings(phoneAuto=true,carAuto=false,phoneMode=BmsPhoneMode.SIGNAL,presenceThreshold=-68,presenceConfirm=4,presenceReboot=false,presenceAa=true)
            else AssetAutomationSettings(phoneAuto=false,carAuto=true,phoneMode=BmsPhoneMode.DIRECT,presenceThreshold=-82,presenceConfirm=8,presenceReboot=true,presenceAa=false)
        return JSONObject().put("settings",settings).put("images",images).put("automation",automation.encode()).toString()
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
        val pa=profileFixture(true);val pb=profileFixture(false)
        val aDisplay=AssetVehicleProfiles.decode(pa);val bDisplay=AssetVehicleProfiles.decode(pb)
        check(aDisplay.settings.keys==bDisplay.settings.keys&&aDisplay.settings!=bDisplay.settings)
        check(aDisplay.automation!=null&&bDisplay.automation!=null&&aDisplay.automation!=bDisplay.automation)
        check(aDisplay.images.keys==bDisplay.images.keys&&aDisplay.images.all{(k,v)->!v.contentEquals(bDisplay.images.getValue(k))})
        fun verifySelectedDisplay(k:Kit,expected:String){
            check(topology().selection.vehicle==k.vehicle.id)
            check(AssetVehicleProfiles.read(db,k.vehicle.id)==expected)
        }
        AssetVehicleProfiles.save(db,a.vehicle.id,pa,at++)
        // Leave B initially unconfigured: never copy A's or the migrated profile.
        check(AssetVehicleProfiles.read(db,b.vehicle.id)==null)
        AssetVehicleProfiles.save(db,b.vehicle.id,pb,at++)
        select(a)
        verifySelectedDisplay(a,pa)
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
        verifySelectedDisplay(b,pb)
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
        verifySelectedDisplay(a,pa)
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
