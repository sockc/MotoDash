package com.sockc.motodash

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** Asset supplement to the existing MotoDashStream, not a separate statistics
 * database. Exact typed rows, fixed allowlist, deterministic keys. The receipt,
 * switch intent, Root grants, NIU authorization and global rate budgets are
 * device-local and deliberately excluded. */
internal object AssetBackupMetadata{
    internal data class Spec(val name:String,val cols:List<String>,val pk:List<String>,val types:String,val archive:Boolean=false)
    private fun s(name:String,cols:String,pk:String,types:String,archive:Boolean=false)=Spec(name,cols.split(" "),pk.split(" "),types,archive).also{require(it.cols.size==types.length)}
    val specs=listOf(
        s("asset_vehicles","id name brand model nominal_mv odometer_baseline_m created_ms archived_ms","id","SSSSIIII"),
        s("asset_batteries","id name brand model chemistry nominal_mv rated_mah nominal_wh series parallel manufactured_ms enabled_ms created_ms archived_ms","id","SSSSSIIIIIIIII"),
        s("asset_devices","id kind name protocol bluetooth_address verified_identity created_ms archived_ms","id","SSSSSSII"),
        s("asset_installations","id vehicle_id battery_id slot from_ms until_ms","id","SSSSII"),
        s("asset_bindings","id device_id vehicle_id battery_id kind slot from_ms until_ms","id","SSSSSSII"),
        s("asset_events","id kind asset_kind asset_id related_id relation_id at_ms","id","SSSSSSI"),
        s("asset_empty_tombstones","asset_id asset_kind deleted_ms","asset_id","SSI"),
        s("asset_legacy_pack_aliases","id legacy_pack battery_id device_id from_ms until_ms confidence evidence","id","SSSSIISS"),
        s("asset_record_owners","record_type original_key vehicle_id battery_id device_id confidence observed_ms","record_type original_key","SSSSSSI"),
        s("asset_capture_scopes","storage_key source vehicle_id battery_id device_id binding_id installation_id created_ms","storage_key","SSSSSSSI"),
        s("asset_migration_refs","source original_key source_sha legacy_pack vehicle_id battery_id device_id confidence source_ms","original_key","SSSSSSSSI"),
        s("asset_migration_packs","legacy_pack device_id confidence","legacy_pack","SSS"),
        s(AssetLegacyRecovery.TABLE,"legacy_pack vehicle_id battery_id device_id before_ms confirmed_ms","legacy_pack","SSSSII"),
        s("asset_vehicle_profiles","vehicle_id payload updated_ms","vehicle_id","SSI"),
        s("asset_cloud_identities","vehicle_id identity_hash","vehicle_id","SS"),
        s("asset_selection","id vehicle_id monitored_battery_id viewed_battery_id","id","ISSS"),
        s("asset_counter_samples","pack at input output reset_flag conflict_flag","pack at","SIRRII",true),
        s(CounterEnergyLedger.TABLE,"pack start end kind period payload","pack start end kind","SIISIS",true)
    )
    data class Row(val table:String,val row:JSONArray){
        fun json()=JSONObject().put("asset_table",table).put("row",row)
    }
    fun parse(o:JSONObject):Row=Row(o.getString("asset_table"),o.getJSONArray("row")).also{values(it)}
    private fun spec(name:String)=specs.single{it.name==name}
    private fun values(r:Row):ContentValues{
        val t=spec(r.table)
        require(r.row.length()==t.cols.size)
        val v=ContentValues()
        t.cols.forEachIndexed{i,key->
            val raw=r.row.get(i)
            if(raw==JSONObject.NULL){v.putNull(key);return@forEachIndexed}
            when(t.types[i]){
                'S'->{require(raw is String&&raw.length<=(if(t.name=="asset_vehicle_profiles"&&key=="payload")AssetVehicleProfiles.MAX_PAYLOAD else 8192))
                    if(key.endsWith("_id")||key=="id")AssetId.parse(raw)
                    if(key in setOf("pack","legacy_pack","storage_key","source_sha","identity_hash"))require(AssetRules.validPack(raw))
                    v.put(key,raw)}
                'I'->{require(raw is Number&&raw.toDouble().isFinite()&&raw.toDouble()==raw.toLong().toDouble());v.put(key,raw.toLong())}
                'R'->{require(raw is Number&&raw.toDouble().isFinite()&&raw.toDouble()>=0);v.put(key,raw.toDouble())}
            }
        }
        require(t.pk.all{v.get(it)!=null})
        when(t.name){
            "asset_devices"->{HardwareKind.valueOf(v.getAsString("kind"));require(AssetRules.validAddress(v.getAsString("bluetooth_address")))}
            "asset_record_owners"->{AssetRecordType.valueOf(v.getAsString("record_type"));OwnershipConfidence.valueOf(v.getAsString("confidence"))}
            "asset_events","asset_empty_tombstones"->AssetKind.valueOf(v.getAsString("asset_kind"))
            "asset_vehicle_profiles"->AssetVehicleProfiles.decode(v.getAsString("payload"))
            CounterEnergyLedger.TABLE->{
                val row=CounterEnergyCodec.record(v.getAsString("payload"))
                require(row.pack==v.getAsString("pack")&&row.start==v.getAsLong("start")&&row.end==v.getAsLong("end")&&
                    row.kind.name==v.getAsString("kind")&&row.period==v.getAsLong("period"))
            }
            "asset_capture_scopes"->{
                val scope=CaptureScope(CaptureSource.valueOf(v.getAsString("source")),v.getAsString("vehicle_id")?.let{AssetId.parse(it)},
                    v.getAsString("battery_id")?.let{AssetId.parse(it)},v.getAsString("device_id")?.let{AssetId.parse(it)},v.getAsString("binding_id")?.let{AssetId.parse(it)},v.getAsString("installation_id")?.let{AssetId.parse(it)})
                require(scope.storageKey==v.getAsString("storage_key"))
            }
        }
        return v
    }
    fun hasCatalog(db:SQLiteDatabase)=specs.filter{!it.archive&&it.name!="asset_selection"}.map{it.name}.any{table->
        AssetHistoryIndex.exists(db,table)&&db.rawQuery("SELECT 1 FROM "+table+" LIMIT 1",null).use{it.moveToFirst()}
    }
    fun export(db:SQLiteDatabase,archive:Boolean,emit:(Row)->Unit){
        specs.filter{it.archive==archive}.forEach{t->
            if(!AssetHistoryIndex.exists(db,t.name))return@forEach
            if(t.name==AssetVehicleProfiles.TABLE){
                // Avoid a CursorWindow row containing a multi-megabyte wallpaper.
                db.rawQuery("SELECT vehicle_id,updated_ms FROM "+t.name+" ORDER BY vehicle_id",null).use{q->
                    while(q.moveToNext()){
                        val id=q.getString(0)
                        val payload=checkNotNull(AssetVehicleProfiles.read(db,AssetId.parse(id)))
                        emit(Row(t.name,JSONArray().put(id).put(payload).put(q.getLong(1))))
                    }
                }
                return@forEach
            }
            db.rawQuery("SELECT "+t.cols.joinToString(",")+" FROM "+t.name+" ORDER BY "+t.pk.joinToString(","),null).use{q->
                while(q.moveToNext()){
                    val a=JSONArray()
                    t.types.forEachIndexed{i,type->a.put(if(q.isNull(i))JSONObject.NULL else when(type){'S'->q.getString(i);'I'->q.getLong(i);else->q.getDouble(i)})}
                    emit(Row(t.name,a))
                }
            }
        }
    }
    private fun fingerprint(emitRows:((Row)->Unit)->Unit):String{
        val md=MessageDigest.getInstance("SHA-256")
        emitRows{r->md.update((r.json().toString()+"\n").toByteArray(Charsets.UTF_8))}
        return md.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    private fun occupied(db:SQLiteDatabase,table:String)=AssetHistoryIndex.exists(db,table)&&
        db.rawQuery("SELECT 1 FROM "+table+" LIMIT 1",null).use{it.moveToFirst()}
    private fun archiveFingerprint(db:SQLiteDatabase,table:String)=fingerprint{out->export(db,true){if(it.table==table)out(it)}}
    private fun incomingFingerprint(table:String,each:((Row)->Unit)->Unit)=fingerprint{out->each{if(it.table==table)out(it)}}
    private val emptyFingerprint get()=fingerprint{}
    fun compatible(db:SQLiteDatabase,archive:Boolean,each:((Row)->Unit)->Unit):Boolean{
        if(!archive)return !hasCatalog(db)||fingerprint{export(db,false,it)}==fingerprint{out->each{r->if(!spec(r.table).archive)out(r)}}
        // Counter observations retain the original exact-snapshot contract.
        // Older backups contain no RC6 ledger: preserve any existing rows.
        // New ledger imports are empty-destination or exact-repeat only.
        for(table in listOf("asset_counter_samples",CounterEnergyLedger.TABLE)){
            if(!occupied(db,table))continue
            val incoming=incomingFingerprint(table,each)
            if(table==CounterEnergyLedger.TABLE&&incoming==emptyFingerprint)continue
            if(archiveFingerprint(db,table)!=incoming)return false
        }
        return true
    }
    fun prepareSession(db:SQLiteDatabase){
        AssetSchema.prepare(db);AssetCaptureRegistry.prepare(db);AssetMigration.prepareMetadata(db);AssetVehicleProfiles.prepare(db);AssetCloudIdentity.prepare(db);AssetLegacyRecovery.prepare(db)
    }
    fun prepareArchive(db:SQLiteDatabase){AssetCounterIndex.prepare(db);CounterEnergyLedger.prepare(db)}
    /** Apply exactly a complete metadata snapshot, not an ambiguous merge.
     * Existing identical catalog is idempotent; different history is a conflict.
     * Caller performs preflight before touching raw rows and owns transaction. */
    fun applySession(db:SQLiteDatabase,each:((Row)->Unit)->Unit){
        check(db.inTransaction())
        val expected=fingerprint{out->each{r->if(!spec(r.table).archive)out(r)}}
        if(hasCatalog(db)){
            require(fingerprint{export(db,false,it)}==expected){"现有资产档案与备份冲突"}
            return
        }
        val archived=mutableListOf<Triple<String,String,Long>>()
        var selected=false
        var previous=-1
        each{r->
            val t=spec(r.table);if(t.archive)return@each
            val order=specs.indexOf(t);require(order>=previous);previous=order
            val v=values(r)
            if(t.name=="asset_selection"){
                require(!selected&&v.getAsInteger("id")==1);selected=true
                check(db.update(t.name,v,"id=1",null)==1)
            }else{
                if(t.name in setOf("asset_vehicles","asset_batteries","asset_devices")){
                    v.getAsLong("archived_ms")?.let{archived+=Triple(t.name,v.getAsString("id"),it)}
                    v.putNull("archived_ms")
                }
                db.insertOrThrow(t.name,null,v)
            }
        }
        require(selected){"资产选择记录缺失"}
        archived.forEach{(table,id,at)->check(db.update(table,ContentValues().apply{put("archived_ms",at)},"id=?",arrayOf(id))==1)}
        db.rawQuery("PRAGMA foreign_key_check",null).use{require(!it.moveToFirst())}
        // No current archive/selection conflicts or invented relation for any raw
        // asset owner. A transferred historical scope must retain its exact IDs.
        val catalog=AssetCatalog.read(AssetRepository(db))
        val ids=(catalog.vehicles.map{AssetRef(AssetKind.VEHICLE,it.id)}+catalog.batteries.map{AssetRef(AssetKind.BATTERY,it.id)}+catalog.devices.map{AssetRef(AssetKind.DEVICE,it.id)}).toSet()
        val tombstones=mutableSetOf<AssetRef>()
        db.rawQuery("SELECT asset_kind,asset_id FROM asset_empty_tombstones",null).use{q->while(q.moveToNext())tombstones+=AssetRef(AssetKind.valueOf(q.getString(0)),AssetId.parse(q.getString(1)))}
        db.rawQuery("SELECT asset_kind,asset_id,kind FROM asset_events",null).use{q->
            while(q.moveToNext()){
                val ref=AssetRef(AssetKind.valueOf(q.getString(0)),AssetId.parse(q.getString(1)))
                require(ref in ids||ref in tombstones&&q.getString(2) in setOf("CREATE","DELETE_EMPTY"))
            }
        }
        val confirmations=db.rawQuery("SELECT count(*) FROM "+AssetLegacyRecovery.TABLE,null).use{check(it.moveToFirst());it.getInt(0)}
        require(AssetLegacyRecovery.read(db).size==confirmations){"历史归属确认与原始来源不一致"}
        require(fingerprint{export(db,false,it)}==expected){"资产备份回读校验失败"}
    }
    fun applyArchive(db:SQLiteDatabase,each:((Row)->Unit)->Unit){
        check(db.inTransaction())
        require(compatible(db,true,each)){"累计计数来源冲突"}
        for(table in listOf("asset_counter_samples",CounterEnergyLedger.TABLE)){
            val expected=incomingFingerprint(table,each)
            if(expected==emptyFingerprint&&table==CounterEnergyLedger.TABLE)continue
            if(occupied(db,table))continue
            each{r->if(r.table==table){
                val v=values(r)
                db.insertOrThrow(table,null,v)
                // A portable ledger never carries local boot/process witness.
                // Any old live checkpoint must not be replayed over restored
                // durable evidence; discard only that runtime checkpoint.
                if(table==CounterEnergyLedger.TABLE)db.delete(CounterEnergyLedger.CHECKPOINT,"pack=?",arrayOf(v.getAsString("pack")))
            }}
            require(archiveFingerprint(db,table)==expected){"计数备份回读校验失败"}
        }
    }
    fun transaction(db:SQLiteDatabase,block:()->Unit){
        db.beginTransaction();try{block();db.setTransactionSuccessful()}finally{db.endTransaction()}
    }
    /** Full validation before live restore, including source scopes and raw
     * counter evidence. No files or credentials from this staging DB persist. */
    fun validate(each:((Row)->Unit)->Unit):AssetHistoryIndex{
        val session=SQLiteDatabase.create(null);val archive=SQLiteDatabase.create(null)
        try{
            prepareSession(session);prepareArchive(archive)
            transaction(session){applySession(session,each)}
            transaction(archive){applyArchive(archive,each)}
            // A self-consistent hash is not evidence that a physical source
            // matches its historical asset/binding. Validate all restored scope
            // relations independently of the selected vehicle.
            val repo=AssetRepository(session)
            val devices=repo.devices().associateBy{it.id}
            val bindings=repo.bindings().associateBy{it.id}
            val installations=repo.installations().associateBy{it.id}
            session.rawQuery("SELECT storage_key,created_ms FROM asset_capture_scopes",null).use{q->
                while(q.moveToNext()){
                    val key=q.getString(0);val at=q.getLong(1)
                    val scope=checkNotNull(AssetCaptureRegistry.read(session,key))
                    require(scope.storageKey==key)
                    val install=scope.installation?.let{requireNotNull(installations[it])}
                    if(install!=null){
                        require(install.vehicle==scope.vehicle&&install.battery==scope.battery&&at>=install.from&&(install.until==null||at<=install.until))
                    }else require(scope.vehicle==null)
                    if(scope.source==CaptureSource.GPS){
                        require(install!=null&&scope.device==null&&scope.binding==null)
                    }else{
                        val kind=when(scope.source){CaptureSource.BMS->HardwareKind.BMS;CaptureSource.VEHICLE_BLE->HardwareKind.VEHICLE_BLE;CaptureSource.CHARGER->HardwareKind.CHARGER;else->error("unknown source")}
                        val owner=if(kind==HardwareKind.VEHICLE_BLE)AssetRef(AssetKind.VEHICLE,requireNotNull(scope.vehicle))else AssetRef(AssetKind.BATTERY,requireNotNull(scope.battery))
                        val device=scope.device?.let{devices[it]};val binding=scope.binding?.let{bindings[it]}
                        require(device!=null&&device.kind==kind&&binding!=null&&binding.device==device.id&&binding.owner==owner&&
                            at>=binding.from&&(binding.until==null||at<=binding.until)){"备份采集来源与历史绑定不一致"}
                    }
                }
            }
            val index=AssetHistoryIndex.read(session)
            archive.rawQuery("SELECT pack,at FROM asset_counter_samples",null).use{q->
                while(q.moveToNext())require(index.containsEvidence(q.getString(0),q.getLong(1),q.getLong(1))){"计数样本缺少可信来源"}
            }
            CounterEnergyLedger.validate(archive,index)
            return index
        }finally{archive.close();session.close()}
    }
}
