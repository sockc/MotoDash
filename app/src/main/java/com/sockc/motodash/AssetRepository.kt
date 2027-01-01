package com.sockc.motodash

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase

/**
 * RC1 repository deliberately has NO caller from UI, service startup, or collectors.
 * All mutators are transactions on the existing SessionStore DB worker.
 * The later migration may call this explicitly, not on app startup in RC1.
 */
internal object AssetStore{
    fun <T> withRepository(c:Context,block:(AssetRepository)->T):T=SessionStore.backupAccess(c){d->
        AssetSchema.prepare(d)
        block(AssetRepository(d))
    }
}
internal class AssetRepository(private val db:SQLiteDatabase,private val insideMigration:Boolean=false){
    private fun <T> tx(block:()->T):T{
        if(insideMigration){check(db.inTransaction());return block()}
        check(!db.inTransaction()){"Asset write requires its own transaction"}
        db.beginTransaction()
        try{val r=block();db.setTransactionSuccessful();return r}finally{db.endTransaction()}
    }
    private fun values(vararg rows:Pair<String,Any?>)=ContentValues().apply{rows.forEach{(k,v)->
        when(v){null->putNull(k);is String->put(k,v);is Int->put(k,v);is Long->put(k,v);is AssetId->put(k,v.value);else->error("Unsupported asset field")}
    }}
    private fun table(type:AssetKind)=when(type){AssetKind.VEHICLE->"asset_vehicles";AssetKind.BATTERY->"asset_batteries";AssetKind.DEVICE->"asset_devices"}
    private fun exists(ref:AssetRef,live:Boolean=false):Boolean=db.rawQuery("SELECT 1 FROM "+table(ref.kind)+" WHERE id=?"+(if(live)" AND archived_ms IS NULL"else ""),arrayOf(ref.id.value)).use{it.moveToFirst()}
    private fun requireLive(ref:AssetRef){require(exists(ref,true)){"Asset missing or archived"}}
    private fun insert(table:String,v:ContentValues){check(db.insertOrThrow(table,null,v)!=-1L)}
    private fun requireAfterLifecycle(ref:AssetRef,at:Long){
        AssetRules.time(at)
        val last=db.rawQuery("SELECT MAX(at_ms) FROM asset_events WHERE asset_kind=? AND asset_id=?",arrayOf(ref.kind.name,ref.id.value)).use{q->q.moveToFirst();if(q.isNull(0))0L else q.getLong(0)}
        require(at>=last){"Asset lifecycle time moved backwards"}
    }
    private fun event(kind:String,ref:AssetRef,at:Long,related:AssetId?=null,relation:AssetId?=null){
        insert("asset_events",values("id" to AssetId.new(),"kind" to kind,"asset_kind" to ref.kind.name,"asset_id" to ref.id,"related_id" to related,"relation_id" to relation,"at_ms" to AssetRules.time(at)))
    }
    fun createVehicle(v:VehicleAsset):AssetId=tx{
        require(v.archivedAt==null)
        insert("asset_vehicles",values("id" to v.id,"name" to AssetRules.name(v.name),"brand" to AssetRules.text(v.brand),"model" to AssetRules.text(v.model),"nominal_mv" to v.nominalMv,
            "odometer_baseline_m" to v.odometerBaselineMeters,"created_ms" to AssetRules.time(v.createdAt)))
        event("CREATE",AssetRef(AssetKind.VEHICLE,v.id),v.createdAt);v.id
    }
    fun createBattery(v:BatteryAsset):AssetId=tx{
        require(v.archivedAt==null)
        insert("asset_batteries",values("id" to v.id,"name" to AssetRules.name(v.name),"brand" to AssetRules.text(v.brand),"model" to AssetRules.text(v.model),"chemistry" to AssetRules.text(v.chemistry),
            "nominal_mv" to v.nominalMv,"rated_mah" to v.ratedMah,"nominal_wh" to v.nominalWh,"series" to v.series,"parallel" to v.parallel,
            "manufactured_ms" to v.manufacturedAt,"enabled_ms" to v.enabledAt,"created_ms" to AssetRules.time(v.createdAt)))
        event("CREATE",AssetRef(AssetKind.BATTERY,v.id),v.createdAt);v.id
    }
    fun createDevice(v:DeviceAsset):AssetId=tx{
        require(v.archivedAt==null&&AssetRules.validAddress(v.normalizedAddress))
        val identity=v.verifiedIdentity?.let{AssetRules.text(it,256).also{key->require(key.isNotEmpty())}}
        insert("asset_devices",values("id" to v.id,"kind" to v.kind.name,"name" to AssetRules.name(v.name),"protocol" to AssetRules.text(v.protocol),
            "bluetooth_address" to v.normalizedAddress,"verified_identity" to identity,"created_ms" to AssetRules.time(v.createdAt)))
        event("CREATE",AssetRef(AssetKind.DEVICE,v.id),v.createdAt);v.id
    }
    private fun Cursor.str(name:String)=getString(getColumnIndexOrThrow(name))
    private fun Cursor.longOrNull(name:String):Long?=getColumnIndexOrThrow(name).let{if(isNull(it))null else getLong(it)}
    private fun Cursor.intOrNull(name:String):Int?=longOrNull(name)?.toInt()
    private fun Cursor.asset(name:String):AssetId?=getColumnIndexOrThrow(name).let{if(isNull(it))null else AssetId.parse(getString(it))}
    private fun Cursor.textOrNull(name:String):String?=getColumnIndexOrThrow(name).let{if(isNull(it))null else getString(it)}
    private fun <T> read(sql:String,args:Array<String>?=null,decode:(Cursor)->T):List<T>{
        val out=mutableListOf<T>();db.rawQuery(sql,args).use{while(it.moveToNext())out.add(decode(it))};return out
    }
    fun rename(ref:AssetRef,name:String,at:Long)=tx{
        requireLive(ref);requireAfterLifecycle(ref,at)
        check(db.update(table(ref.kind),values("name" to AssetRules.name(name)),"id=?",arrayOf(ref.id.value))==1)
        event("EDIT",ref,at)
    }
    fun editVehicle(v:VehicleAsset,at:Long)=tx{
        val old=vehicles().single{it.id==v.id}
        require(v.createdAt==old.createdAt&&v.archivedAt==old.archivedAt&&v.odometerBaselineMeters==old.odometerBaselineMeters)
        val ref=AssetRef(AssetKind.VEHICLE,v.id);requireLive(ref);requireAfterLifecycle(ref,at)
        if(v.nominalMv!=old.nominalMv)require(installations().none{it.vehicle==v.id&&it.until==null})
        check(db.update("asset_vehicles",values("name" to AssetRules.name(v.name),"brand" to AssetRules.text(v.brand),"model" to AssetRules.text(v.model),"nominal_mv" to v.nominalMv),"id=?",arrayOf(v.id.value))==1)
        event("EDIT",ref,at)
    }
    fun editBattery(v:BatteryAsset,at:Long)=tx{
        val old=batteries().single{it.id==v.id}
        require(v.createdAt==old.createdAt&&v.archivedAt==old.archivedAt)
        val ref=AssetRef(AssetKind.BATTERY,v.id);requireLive(ref);requireAfterLifecycle(ref,at)
        if(v.nominalMv!=old.nominalMv||v.ratedMah!=old.ratedMah||v.series!=old.series||v.parallel!=old.parallel||v.chemistry!=old.chemistry)
            require(installations().none{it.battery==v.id&&it.until==null}&&selection().monitoredBattery!=v.id){"先拆卸并停止监控再修改电池规格"}
        check(db.update("asset_batteries",values("name" to AssetRules.name(v.name),"brand" to AssetRules.text(v.brand),"model" to AssetRules.text(v.model),
            "chemistry" to AssetRules.text(v.chemistry),"nominal_mv" to v.nominalMv,"rated_mah" to v.ratedMah,"nominal_wh" to v.nominalWh,
            "series" to v.series,"parallel" to v.parallel,"manufactured_ms" to v.manufacturedAt,"enabled_ms" to v.enabledAt),"id=?",arrayOf(v.id.value))==1)
        event("EDIT",ref,at)
    }
    fun editDevice(v:DeviceAsset,at:Long)=tx{
        val old=devices().single{it.id==v.id}
        require(v.createdAt==old.createdAt&&v.archivedAt==old.archivedAt&&v.kind==old.kind&&v.normalizedAddress==old.normalizedAddress&&v.verifiedIdentity==old.verifiedIdentity){"设备身份不可修改；更换请重新绑定"}
        val ref=AssetRef(AssetKind.DEVICE,v.id);requireLive(ref);requireAfterLifecycle(ref,at)
        require(v.protocol==old.protocol||bindings().none{it.device==v.id&&it.until==null})
        check(db.update("asset_devices",values("name" to AssetRules.name(v.name),"protocol" to AssetRules.text(v.protocol)),"id=?",arrayOf(v.id.value))==1)
        event("EDIT",ref,at)
    }
    fun vehicles():List<VehicleAsset> =read("SELECT * FROM asset_vehicles ORDER BY created_ms,id"){q->
        VehicleAsset(q.asset("id")!!,q.str("name"),q.str("brand"),q.str("model"),q.intOrNull("nominal_mv"),q.longOrNull("odometer_baseline_m"),q.longOrNull("created_ms")!!,q.longOrNull("archived_ms"))
    }
    fun batteries():List<BatteryAsset> =read("SELECT * FROM asset_batteries ORDER BY created_ms,id"){q->
        BatteryAsset(q.asset("id")!!,q.str("name"),q.str("brand"),q.str("model"),q.str("chemistry"),q.intOrNull("nominal_mv"),q.intOrNull("rated_mah"),q.intOrNull("nominal_wh"),
            q.intOrNull("series"),q.intOrNull("parallel"),q.longOrNull("manufactured_ms"),q.longOrNull("enabled_ms"),q.longOrNull("created_ms")!!,q.longOrNull("archived_ms"))
    }
    fun devices():List<DeviceAsset> =read("SELECT * FROM asset_devices ORDER BY created_ms,id"){q->
        DeviceAsset(q.asset("id")!!,HardwareKind.valueOf(q.str("kind")),q.str("name"),q.str("protocol"),q.textOrNull("bluetooth_address"),q.textOrNull("verified_identity"),q.longOrNull("created_ms")!!,q.longOrNull("archived_ms"))
    }
    private fun deviceKind(id:AssetId)=db.rawQuery("SELECT kind FROM asset_devices WHERE id=?",arrayOf(id.value)).use{require(it.moveToFirst());HardwareKind.valueOf(it.getString(0))}
    private fun installation(q:Cursor)=BatteryInstallation(q.asset("id")!!,q.asset("vehicle_id")!!,q.asset("battery_id")!!,q.str("slot"),q.longOrNull("from_ms")!!,q.longOrNull("until_ms"))
    private fun binding(q:Cursor):DeviceBinding{
        val owner=q.asset("vehicle_id")?.let{AssetRef(AssetKind.VEHICLE,it)}?:AssetRef(AssetKind.BATTERY,q.asset("battery_id")!!)
        return DeviceBinding(q.asset("id")!!,q.asset("device_id")!!,owner,q.str("slot"),q.longOrNull("from_ms")!!,q.longOrNull("until_ms"))
    }
    fun installations():List<BatteryInstallation> = read("SELECT * FROM asset_installations ORDER BY from_ms,id",decode=::installation)
    fun bindings():List<DeviceBinding> = read("SELECT * FROM asset_bindings ORDER BY from_ms,id",decode=::binding)
    fun installedAt(vehicle:AssetId,at:Long):List<BatteryInstallation> = read("SELECT * FROM asset_installations WHERE vehicle_id=? AND from_ms<=? AND (until_ms IS NULL OR until_ms>?) ORDER BY slot",arrayOf(vehicle.value,at.toString(),at.toString()),::installation)
    private fun installImpl(v:BatteryInstallation):AssetId{
        require(v.until==null);AssetRules.time(v.from)
        requireLive(AssetRef(AssetKind.VEHICLE,v.vehicle));requireLive(AssetRef(AssetKind.BATTERY,v.battery))
        requireAfterLifecycle(AssetRef(AssetKind.VEHICLE,v.vehicle),v.from);requireAfterLifecycle(AssetRef(AssetKind.BATTERY,v.battery),v.from)
        insert("asset_installations",values("id" to v.id,"vehicle_id" to v.vehicle,"battery_id" to v.battery,"slot" to AssetRules.slot(v.slot),"from_ms" to v.from))
        event("INSTALL",AssetRef(AssetKind.VEHICLE,v.vehicle),v.from,v.battery,v.id)
        event("INSTALL",AssetRef(AssetKind.BATTERY,v.battery),v.from,v.vehicle,v.id)
        return v.id
    }
    fun install(v:BatteryInstallation):AssetId=tx{installImpl(v)}
    private fun detachImpl(id:AssetId,at:Long):BatteryInstallation{
        val old=read("SELECT * FROM asset_installations WHERE id=?",arrayOf(id.value),::installation).single()
        require(old.until==null&&at>old.from)
        requireAfterLifecycle(AssetRef(AssetKind.VEHICLE,old.vehicle),at);requireAfterLifecycle(AssetRef(AssetKind.BATTERY,old.battery),at)
        check(db.update("asset_installations",values("until_ms" to at),"id=? AND until_ms IS NULL",arrayOf(id.value))==1)
        event("DETACH",AssetRef(AssetKind.VEHICLE,old.vehicle),at,old.battery,id)
        event("DETACH",AssetRef(AssetKind.BATTERY,old.battery),at,old.vehicle,id)
        return old
    }
    fun detach(id:AssetId,at:Long)=tx{detachImpl(id,at);Unit}
    /** Atomic replacement: invalid or already installed replacement rolls back the old detach. */
    fun replaceBattery(old:AssetId,newBattery:AssetId,at:Long):AssetId=tx{
        val prior=detachImpl(old,at);require(prior.battery!=newBattery)
        installImpl(BatteryInstallation(vehicle=prior.vehicle,battery=newBattery,slot=prior.slot,from=at))
    }
    private fun bindImpl(v:DeviceBinding):AssetId{
        require(v.until==null);AssetRules.time(v.from)
        requireLive(AssetRef(AssetKind.DEVICE,v.device));requireLive(v.owner)
        requireAfterLifecycle(AssetRef(AssetKind.DEVICE,v.device),v.from);requireAfterLifecycle(v.owner,v.from)
        val kind=deviceKind(v.device);require(AssetRules.ownerAllowed(kind,v.owner.kind))
        insert("asset_bindings",values("id" to v.id,"device_id" to v.device,"kind" to kind.name,"slot" to AssetRules.slot(v.slot),"from_ms" to v.from,
            "vehicle_id" to v.owner.id.takeIf{v.owner.kind==AssetKind.VEHICLE},"battery_id" to v.owner.id.takeIf{v.owner.kind==AssetKind.BATTERY}))
        event("BIND",v.owner,v.from,v.device,v.id)
        event("BIND",AssetRef(AssetKind.DEVICE,v.device),v.from,v.owner.id,v.id)
        return v.id
    }
    fun bind(v:DeviceBinding):AssetId=tx{bindImpl(v)}
    private fun unbindImpl(id:AssetId,at:Long):DeviceBinding{
        val old=read("SELECT * FROM asset_bindings WHERE id=?",arrayOf(id.value),::binding).single()
        require(old.until==null&&at>old.from)
        requireAfterLifecycle(AssetRef(AssetKind.DEVICE,old.device),at);requireAfterLifecycle(old.owner,at)
        check(db.update("asset_bindings",values("until_ms" to at),"id=? AND until_ms IS NULL",arrayOf(id.value))==1)
        event("UNBIND",old.owner,at,old.device,id)
        event("UNBIND",AssetRef(AssetKind.DEVICE,old.device),at,old.owner.id,id)
        return old
    }
    fun unbind(id:AssetId,at:Long)=tx{unbindImpl(id,at);Unit}
    fun replaceDevice(old:AssetId,newDevice:AssetId,at:Long):AssetId=tx{
        val prior=unbindImpl(old,at);require(prior.device!=newDevice&&deviceKind(prior.device)==deviceKind(newDevice))
        bindImpl(DeviceBinding(device=newDevice,owner=prior.owner,slot=prior.slot,from=at))
    }
    fun selection():AssetSelection=read("SELECT * FROM asset_selection WHERE id=1"){q->AssetSelection(q.asset("vehicle_id"),q.asset("monitored_battery_id"),q.asset("viewed_battery_id"))}.single()
    /** Selection NEVER updates installation/binding or starts hardware. Archived packs may still be viewed. */
    fun select(v:AssetSelection)=tx{
        v.vehicle?.let{requireLive(AssetRef(AssetKind.VEHICLE,it))}
        v.monitoredBattery?.let{requireLive(AssetRef(AssetKind.BATTERY,it))}
        v.viewedBattery?.let{require(exists(AssetRef(AssetKind.BATTERY,it)))}
        check(db.update("asset_selection",values("vehicle_id" to v.vehicle,"monitored_battery_id" to v.monitoredBattery,"viewed_battery_id" to v.viewedBattery),"id=1",null)==1)
    }
    /** Empty means no recorded lifecycle except creation, no current selection
     * and no reference of any kind. Historical assets are archive-only. */
    fun cloudIdentities()=AssetCloudIdentity.read(db)
    fun canDeleteEmpty(ref:AssetRef):Boolean{
        if(!exists(ref,true))return false
        val id=ref.id.value
        val events=db.rawQuery("SELECT kind,asset_kind,asset_id FROM asset_events WHERE asset_id=? OR related_id=?",arrayOf(id,id)).use{q->
            q.moveToFirst()&&q.getString(0)=="CREATE"&&q.getString(1)==ref.kind.name&&q.getString(2)==id&&!q.moveToNext()
        }
        if(!events)return false
        val refs=mapOf(
            "asset_selection" to listOf("vehicle_id","monitored_battery_id","viewed_battery_id"),
            "asset_installations" to listOf("vehicle_id","battery_id"),
            "asset_bindings" to listOf("vehicle_id","battery_id","device_id"),
            "asset_legacy_pack_aliases" to listOf("battery_id","device_id"),
            "asset_record_owners" to listOf("vehicle_id","battery_id","device_id"),
            "asset_capture_scopes" to listOf("vehicle_id","battery_id","device_id"),
            "asset_migration_refs" to listOf("vehicle_id","battery_id","device_id"),
            "asset_migration_packs" to listOf("device_id"),
            "asset_migration_run" to listOf("vehicle_id","battery_id","vehicle_device_id","battery_device_id"),
            "asset_vehicle_profiles" to listOf("vehicle_id"),"asset_cloud_identities" to listOf("vehicle_id"))
        return refs.none{(table,cols)->AssetHistoryIndex.exists(db,table)&&db.rawQuery("SELECT 1 FROM "+table+" WHERE "+cols.joinToString(" OR "){"$it=?"}+" LIMIT 1",Array(cols.size){id}).use{it.moveToFirst()}}
    }
    fun deleteEmpty(ref:AssetRef,at:Long)=tx{
        require(canDeleteEmpty(ref)){"已有历史、配置或关联；只能归档"}
        requireAfterLifecycle(ref,at)
        insert("asset_empty_tombstones",values("asset_id" to ref.id,"asset_kind" to ref.kind.name,"deleted_ms" to AssetRules.time(at)))
        check(db.delete(table(ref.kind),"id=?",arrayOf(ref.id.value))==1)
        event("DELETE_EMPTY",ref,at)
    }
    fun archive(ref:AssetRef,at:Long)=tx{
        requireLive(ref);requireAfterLifecycle(ref,at)
        check(db.update(table(ref.kind),values("archived_ms" to AssetRules.time(at)),"id=? AND archived_ms IS NULL",arrayOf(ref.id.value))==1)
        event("ARCHIVE",ref,at)
    }
    fun restore(ref:AssetRef,at:Long)=tx{
        val archived=db.rawQuery("SELECT archived_ms FROM "+table(ref.kind)+" WHERE id=?",arrayOf(ref.id.value)).use{q->require(q.moveToFirst()&&!q.isNull(0));q.getLong(0)}
        require(at>=archived);requireAfterLifecycle(ref,at)
        check(db.update(table(ref.kind),values("archived_ms" to null),"id=? AND archived_ms IS NOT NULL",arrayOf(ref.id.value))==1)
        event("RESTORE",ref,at)
    }
    private fun alias(q:Cursor)=LegacyPackAlias(q.asset("id")!!,q.str("legacy_pack"),q.asset("battery_id"),q.asset("device_id"),q.longOrNull("from_ms")!!,q.longOrNull("until_ms"),OwnershipConfidence.valueOf(q.str("confidence")),q.str("evidence"))
    fun addLegacyAlias(a:LegacyPackAlias):AssetId=tx{
        require(AssetRules.validPack(a.pack));AssetRules.interval(a.from,a.until)
        require(a.confidence!=OwnershipConfidence.CONFIRMED||(a.battery!=null&&a.device!=null&&a.from>0))
        // Legacy hash is evidence only. An alias must be time-bounded or closed before reuse.
        val prior=read("SELECT * FROM asset_legacy_pack_aliases WHERE id=?",arrayOf(a.id.value),::alias).singleOrNull()
        if(prior!=null){require(prior==a);return@tx a.id}
        val evidence=AssetRules.text(a.evidence,1024).also{require(it.isNotEmpty())}
        insert("asset_legacy_pack_aliases",values("id" to a.id,"legacy_pack" to a.pack,"battery_id" to a.battery,"device_id" to a.device,"from_ms" to a.from,"until_ms" to a.until,"confidence" to a.confidence.name,"evidence" to evidence))
        a.id
    }
    fun closeLegacyAlias(id:AssetId,at:Long)=tx{
        check(db.update("asset_legacy_pack_aliases",values("until_ms" to AssetRules.time(at)),"id=? AND until_ms IS NULL",arrayOf(id.value))==1)
    }
    /** Unconfirmed overlap is deliberately not returned as a verified identity. */
    fun legacyAt(pack:String,at:Long):LegacyPackAlias?{
        require(AssetRules.validPack(pack));require(at>=0)
        val rows=read("SELECT * FROM asset_legacy_pack_aliases WHERE legacy_pack=? AND from_ms<=? AND (until_ms IS NULL OR until_ms>?)",arrayOf(pack,at.toString(),at.toString()),::alias)
        return rows.singleOrNull()?.takeIf{it.confidence==OwnershipConfidence.CONFIRMED}
    }
    private fun owned(q:Cursor)=RecordOwnership(AssetRecordType.valueOf(q.str("record_type")),q.str("original_key"),q.asset("vehicle_id"),q.asset("battery_id"),q.asset("device_id"),OwnershipConfidence.valueOf(q.str("confidence")),q.longOrNull("observed_ms")!!)
    fun ownership(type:AssetRecordType,key:String):RecordOwnership?=read("SELECT * FROM asset_record_owners WHERE record_type=? AND original_key=?",arrayOf(type.name,key),::owned).singleOrNull()
    /** Exactly-once attachment of attribution; repeated identical replay is harmless, conflicting replay fails closed. */
    fun rememberOwnership(v:RecordOwnership)=tx{
        require(v.originalKey.isNotBlank()&&v.originalKey.length<=8192);AssetRules.time(v.observedAt)
        val prior=ownership(v.type,v.originalKey)
        if(prior!=null){require(prior==v){"Conflicting historical attribution"};return@tx}
        if(v.confidence==OwnershipConfidence.CONFIRMED)when(v.type){
            AssetRecordType.RIDE,AssetRecordType.RANGE_MODEL->require(v.vehicle!=null&&v.battery!=null)
            AssetRecordType.CHARGE,AssetRecordType.HEALTH,AssetRecordType.ENGINE_MODEL->require(v.battery!=null)
            AssetRecordType.TELEMETRY,AssetRecordType.CELL,AssetRecordType.RAW_BMS_EVENT,AssetRecordType.CORRECTION,AssetRecordType.COUNTER->require(v.battery!=null&&v.device!=null)
            AssetRecordType.NOTICE->require(v.vehicle!=null||v.battery!=null||v.device!=null)
        }
        if(v.confidence==OwnershipConfidence.CONFIRMED&&v.type==AssetRecordType.RIDE){
            require(installedAt(v.vehicle!!,v.observedAt).any{it.battery==v.battery}){"Ride identity requires recorded installation"}
        }
        if(v.confidence==OwnershipConfidence.CONFIRMED&&v.type in setOf(AssetRecordType.TELEMETRY,AssetRecordType.CELL,AssetRecordType.RAW_BMS_EVENT,AssetRecordType.CORRECTION,AssetRecordType.COUNTER)){
            val at=v.observedAt.toString()
            require(db.rawQuery("SELECT 1 FROM asset_bindings WHERE battery_id=? AND device_id=? AND kind='BMS' AND from_ms<=? AND (until_ms IS NULL OR until_ms>?)",arrayOf(v.battery!!.value,v.device!!.value,at,at)).use{it.moveToFirst()}){"BMS record identity requires recorded binding"}
        }
        insert("asset_record_owners",values("record_type" to v.type.name,"original_key" to v.originalKey,"vehicle_id" to v.vehicle,"battery_id" to v.battery,"device_id" to v.device,"confidence" to v.confidence.name,"observed_ms" to v.observedAt))
    }
}
