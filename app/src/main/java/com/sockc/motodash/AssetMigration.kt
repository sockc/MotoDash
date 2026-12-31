package com.sockc.motodash

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.AtomicFile
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

internal data class AssetMigrationReceipt(
    val run:AssetId,val manifest:LegacyManifest,val backupName:String,val vehicle:AssetId?,val battery:AssetId?,
    val vehicleDevice:AssetId?,val batteryDevice:AssetId?,val originalGrantReference:Boolean,val owned:Long,val references:Long,
    val state:String="VERIFIED"
)
/** Private pre-migration snapshot. Source rows and their typed values are streamed,
 * SHA-256 checked and fsynced. Local-only grant/address values are hashes, never
 * importable credentials. The original data remains the rollback authority. */
internal object LegacyMigrationBackup{
    private const val FORMAT="MotoDashAssetPreflightV1"
    fun write(directory:File,source:LegacyAssetSource,manifest:LegacyManifest):File{
        require(directory.isDirectory||directory.mkdirs())
        val file=File(directory,"legacy-"+manifest.digest+".jsonl")
        if(file.isFile){verify(file,manifest);return file}
        val atomic=AtomicFile(file);val stream=atomic.startWrite()
        try{
            val w=stream.bufferedWriter(Charsets.UTF_8)
            w.write(JSONObject().put("format",FORMAT).put("manifest",JSONObject(manifest.encode())).toString());w.newLine()
            val scanned=LegacyDigest.manifest(source){w.write(it.json);w.newLine()}
            check(scanned==manifest){"Source changed while backing up"}
            w.write(JSONObject().put("end",manifest.digest).toString());w.newLine();w.flush()
            stream.fd.sync();atomic.finishWrite(stream)
        }catch(t:Throwable){atomic.failWrite(stream);throw t}
        verify(file,manifest)
        return file
    }
    fun verify(file:File,expected:LegacyManifest){
        val md=LegacyDigest.newDigest();val counts=sortedMapOf<String,Long>();var ended=false
        file.bufferedReader(Charsets.UTF_8).useLines{lines->
            lines.forEachIndexed{i,line->
                val o=JSONObject(line)
                if(i==0){require(o.getString("format")==FORMAT&&o.getJSONObject("manifest").toString()==expected.encode())}
                else if(o.has("end")){
                    require(!ended&&o.getString("end")==expected.digest);ended=true
                }else{
                    require(!ended&&o.has("key")&&o.has("payload"));val source=o.getString("source")
                    counts[source]=(counts[source]?:0L)+1L;LegacyDigest.line(md,line)
                }
            }
        }
        require(ended&&LegacyDigest.hex(md.digest())==expected.digest&&counts==expected.counts){"Invalid migration backup"}
    }
}
/**
 * RC2 migrates by ADDITIVE immutable attribution, never by moving or rewriting a legacy
 * session, telemetry, log or model. A singleton preflight receipt persists across interruption.
 * Atomic stage+verification in SessionStore DB; BMS DB and prefs are read-only.
 * Runtime uses legacy data paths until RC3/RC4 are accepted and a separate activation exists.
 */
internal object AssetMigration{
    val RUNTIME_ENABLED get()=AssetRuntimeCutover.usesAssetPaths
    internal fun prepareMetadata(db:SQLiteDatabase)=prepare(db)
    private fun prepare(db:SQLiteDatabase){
        AssetSchema.prepare(db)
        db.beginTransaction()
        try{
            db.execSQL("""CREATE TABLE IF NOT EXISTS asset_migration_run(id INTEGER PRIMARY KEY CHECK(id=1),run_id TEXT NOT NULL,source_sha TEXT NOT NULL,manifest TEXT NOT NULL,backup_name TEXT NOT NULL,created_ms INTEGER NOT NULL,state TEXT NOT NULL CHECK(state IN ('PREPARED','VERIFIED')),vehicle_id TEXT REFERENCES asset_vehicles(id),battery_id TEXT REFERENCES asset_batteries(id),vehicle_device_id TEXT REFERENCES asset_devices(id),battery_device_id TEXT REFERENCES asset_devices(id),local_grant_ref INTEGER NOT NULL DEFAULT 0 CHECK(local_grant_ref IN (0,1)),owned_count INTEGER NOT NULL DEFAULT 0,ref_count INTEGER NOT NULL DEFAULT 0,verified_ms INTEGER)""")
            db.execSQL("""CREATE TABLE IF NOT EXISTS asset_migration_refs(source TEXT NOT NULL,original_key TEXT PRIMARY KEY NOT NULL,source_sha TEXT NOT NULL,legacy_pack TEXT,vehicle_id TEXT REFERENCES asset_vehicles(id),battery_id TEXT REFERENCES asset_batteries(id),device_id TEXT REFERENCES asset_devices(id),confidence TEXT NOT NULL,source_ms INTEGER)""")
            db.execSQL("""CREATE TABLE IF NOT EXISTS asset_migration_packs(legacy_pack TEXT PRIMARY KEY NOT NULL,device_id TEXT REFERENCES asset_devices(id),confidence TEXT NOT NULL CHECK(confidence='LEGACY_UNCONFIRMED'))""")
            db.execSQL("""CREATE TRIGGER IF NOT EXISTS asset_migration_ref_immutable BEFORE UPDATE ON asset_migration_refs BEGIN SELECT RAISE(ABORT,'immutable migration reference'); END""")
            db.execSQL("""CREATE TRIGGER IF NOT EXISTS asset_migration_ref_no_delete BEFORE DELETE ON asset_migration_refs BEGIN SELECT RAISE(ABORT,'immutable migration reference'); END""")
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }
    private fun values(vararg fields:Pair<String,Any?>)=ContentValues().apply{fields.forEach{(k,v)->when(v){null->putNull(k);is String->put(k,v);is Long->put(k,v);is Int->put(k,v);is AssetId->put(k,v.value);else->error("unsupported migration field")}}}
    private fun count(db:SQLiteDatabase,table:String):Long=db.rawQuery("SELECT COUNT(*) FROM "+table,null).use{it.moveToFirst();it.getLong(0)}
    private data class Marker(val run:AssetId,val digest:String,val backup:String,val created:Long,val state:String,val storedManifest:String)
    private fun marker(db:SQLiteDatabase):Marker?=db.rawQuery("SELECT run_id,source_sha,backup_name,created_ms,state,manifest FROM asset_migration_run WHERE id=1",null).use{
        if(!it.moveToFirst())null else Marker(AssetId.parse(it.getString(0)),it.getString(1),it.getString(2),it.getLong(3),it.getString(4),it.getString(5))
    }
    private fun receipt(db:SQLiteDatabase,manifest:LegacyManifest):AssetMigrationReceipt=db.rawQuery("SELECT run_id,backup_name,vehicle_id,battery_id,vehicle_device_id,battery_device_id,local_grant_ref,owned_count,ref_count,state FROM asset_migration_run WHERE id=1",null).use{q->
        check(q.moveToFirst())
        fun id(i:Int)=if(q.isNull(i))null else AssetId.parse(q.getString(i))
        AssetMigrationReceipt(id(0)!!,manifest,q.getString(1),id(2),id(3),id(4),id(5),q.getInt(6)==1,q.getLong(7),q.getLong(8),q.getString(9))
    }
    private fun verifyIndex(db:SQLiteDatabase,r:AssetMigrationReceipt){
        check(r.state=="VERIFIED")
        check(count(db,"asset_record_owners")==r.owned&&count(db,"asset_migration_refs")==r.references)
        check(r.owned+r.references==r.manifest.counts.values.sum())
        db.rawQuery("PRAGMA foreign_key_check",null).use{check(!it.moveToFirst())}
    }
    /** An internal isolated/test entry point. Does not grant or start hardware.
     * faultAt is test-only (throws before commit); interruption rolls back the entire stage.
     */
    fun stage(db:SQLiteDatabase,source:LegacyAssetSource,backupDir:File,now:Long,faultAt:Long?=null,
        controlledRun:AssetId?=null,beforeCommit:(AssetMigrationReceipt)->Unit={}):AssetMigrationReceipt{
        require(now>0);prepare(db)
        val manifest=LegacyDigest.manifest(source)
        val backup=LegacyMigrationBackup.write(backupDir,source,manifest)
        val old=marker(db)
        if(old!=null){
            if(controlledRun!=null)check(old.run==controlledRun){"Another migration owns the staged metadata"}
            check(old.digest==manifest.digest&&old.backup==backup.name&&old.storedManifest==manifest.encode()){"Legacy source changed; cannot replay stale migration"}
            if(old.state=="VERIFIED")return receipt(db,manifest).also{verifyIndex(db,it)}
        }
        if(old==null){
            check(db.insertOrThrow("asset_migration_run",null,values("id" to 1,"run_id" to (controlledRun?:AssetId.new()),"source_sha" to manifest.digest,"manifest" to manifest.encode(),"backup_name" to backup.name,"created_ms" to now,"state" to "PREPARED"))!=-1L)
        }
        val mark=checkNotNull(marker(db));check(mark.state=="PREPARED")
        // No previous active asset data can be silently merged into a migration.
        listOf("asset_vehicles","asset_batteries","asset_devices","asset_record_owners","asset_migration_refs","asset_migration_packs").forEach{check(count(db,it)==0L){"Cannot stage on existing asset data"}}
        db.beginTransaction()
        try{
            val repo=AssetRepository(db,true)
            val d=source.defaults
            val vehicle=d.vehicleAddress?.let{addr->
                require(AssetRules.validAddress(addr))
                repo.createVehicle(VehicleAsset(name=d.vehicleName?.trim()?.takeIf{it.isNotEmpty()}?.take(120)?:"默认车辆",createdAt=mark.created))
            }
            val battery=d.batteryAddress?.let{addr->
                require(AssetRules.validAddress(addr))
                val wh=if(d.nominalMv!=null&&d.ratedMah!=null)(d.nominalMv.toLong()*d.ratedMah/1000000L).toInt().takeIf{it>0}else null
                repo.createBattery(BatteryAsset(name="默认电池",nominalMv=d.nominalMv,ratedMah=d.ratedMah,nominalWh=wh,createdAt=mark.created))
            }
            val vehicleDevice=vehicle?.let{
                val id=repo.createDevice(DeviceAsset(kind=HardwareKind.VEHICLE_BLE,name="原车蓝牙（已保存）",protocol="NIU_LEGACY",bluetoothAddress=d.vehicleAddress,createdAt=mark.created))
                repo.bind(DeviceBinding(device=id,owner=AssetRef(AssetKind.VEHICLE,it),from=mark.created));id
            }
            val batteryDevice=battery?.let{
                val id=repo.createDevice(DeviceAsset(kind=HardwareKind.BMS,name="保护板（已保存）",protocol="ANT_LEGACY",bluetoothAddress=d.batteryAddress,createdAt=mark.created))
                repo.bind(DeviceBinding(device=id,owner=AssetRef(AssetKind.BATTERY,it),from=mark.created));id
            }
            // A saved vehicle and a saved BMS do not establish historical installation.
            // Keep current setup pointers without manufacturing an install relationship.
            repo.select(AssetSelection(vehicle,battery,battery))
            val currentPack=d.batteryAddress?.let(SessionStore::pack)
            val packs=hashSetOf<String>()
            var owned=0L;var refs=0L
            val staged=LegacyDigest.manifest(source){row->
                val pack=row.pack
                val device=batteryDevice.takeIf{pack!=null&&pack==currentPack}
                if(pack!=null&&packs.add(pack)){
                    db.insertOrThrow("asset_migration_packs",null,values("legacy_pack" to pack,"device_id" to device,"confidence" to "LEGACY_UNCONFIRMED"))
                    repo.addLegacyAlias(LegacyPackAlias(pack=pack,device=device,from=0,confidence=OwnershipConfidence.LEGACY_UNCONFIRMED,evidence="原始 BMS 来源哈希；历史电池、车辆归属未确认"))
                }
                if(row.type!=null&&row.at!=null){
                    // The raw source is retained even where vehicle/battery cannot be proven.
                    repo.rememberOwnership(RecordOwnership(row.type,row.key,device=device,confidence=OwnershipConfidence.LEGACY_UNCONFIRMED,observedAt=row.at))
                    owned++
                }else{
                    val k=runCatching{JSONArray(row.key).optString(1)}.getOrDefault("")
                    val config=row.source=="pref:motodash"
                    val vehicleConfig=config&&(k.startsWith("vehicle_")||k.startsWith("aa_")||k=="speed_mode")||row.source=="pref:"+NiuAutoSettings.FILE||row.source=="wallpaper"
                    val batteryConfig=config&&(k in setOf("nominal_v","rated_ah","reserve","alerts","alert_delta","alert_temp","alert_soc")||pack!=null&&pack==currentPack&&k.startsWith("pack_"))
                    val deviceConfig=config&&(k=="address"||pack!=null&&pack==currentPack&&(k.startsWith("ant_channel_")||k.startsWith("ant_route_")))
                    db.insertOrThrow("asset_migration_refs",null,values("source" to row.source,"original_key" to row.key,"source_sha" to LegacyDigest.sha(row.json),"legacy_pack" to pack,
                        "vehicle_id" to vehicle.takeIf{vehicleConfig},"battery_id" to battery.takeIf{batteryConfig},
                        "device_id" to if(deviceConfig)batteryDevice else device,"source_ms" to row.at,
                        "confidence" to OwnershipConfidence.LEGACY_UNCONFIRMED.name))
                    refs++
                }
                if(faultAt!=null&&owned+refs==faultAt)error("Simulated interruption")
            }
            check(staged==manifest){"Legacy changed during stage"}
            check(LegacyDigest.manifest(source)==manifest){"Legacy changed during verification"}
            check(owned+refs==manifest.counts.values.sum())
            check(db.update("asset_migration_run",values("state" to "VERIFIED","vehicle_id" to vehicle,"battery_id" to battery,"vehicle_device_id" to vehicleDevice,"battery_device_id" to batteryDevice,
                "local_grant_ref" to if(d.sameLocalVehicleGrant&&vehicleDevice!=null)1 else 0,"owned_count" to owned,"ref_count" to refs,"verified_ms" to now),"id=1 AND state='PREPARED'",null)==1)
            val result=receipt(db,manifest);verifyIndex(db,result)
            // The RC9 caller seeds the exact display/automation profile and
            // persists ownership of the prepared metadata in this SAME transaction.
            beforeCommit(result)
            check(LegacyDigest.manifest(source)==manifest){"Legacy changed before migration commit"}
            db.setTransactionSuccessful();return result
        }finally{db.endTransaction()}
    }
    /** Disabled production entry. Never called from app startup, services, or UI in RC2.
     * Future release requires a separate gate, flush/quiescence across both workers and
     * same device bond verification before consuming the preserved local grant.
     */
    fun runIfEnabled(c:Context):AssetMigrationReceipt{
        check(AssetActivationPolicy.GLOBAL_READY){"Asset migration closed pending real cutover acceptance"}
        check(AssetOperationFence.tryEnter(AssetOperationFence.Owner.CUTOVER)){"Another maintenance operation is active"}
        try{
            check(AssetOperationFence.quiescent()&&AssetRestoreGuard.pending(c)==null)
            val bytes=BmsArchiveStore.backupAccess(c){db->File(db.path).length()+File(db.path+"-wal").length()}
            require(android.os.StatFs(c.cacheDir.absolutePath).availableBytes>=maxOf(64L*1024*1024,bytes*4))
            val file=File.createTempFile("asset-cutover-archive-",".db",c.cacheDir)
            try{
                SQLiteDatabase.openOrCreateDatabase(file,null).use{archive->
                    // Drain archive independently before entering the session worker.
                    BmsArchiveStore.backupAccess(c){db->AssetPreflightRunner.clone(db,archive,listOf("logs","cells","telemetry"))}
                    check(AssetOperationFence.quiescent())
                    return SessionStore.backupAccess(c){session->
                        stage(session,LegacySqliteSource.forContext(c,session,archive),File(c.filesDir,"asset-migration-backup"),System.currentTimeMillis())
                    }
                }
            }finally{SQLiteDatabase.deleteDatabase(file)}
        }finally{AssetOperationFence.leave(AssetOperationFence.Owner.CUTOVER)}
    }
}
