package com.sockc.motodash

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** User-confirmed historical SOURCE attribution, not a capture scope or a retroactive installation.
 * The upper bound is the first registered asset BMS scope, not the confirmation date. */
internal data class LegacyHistoryOwner(
    val pack:String,val vehicle:AssetId,val battery:AssetId,val device:AssetId,
    val before:Long,val confirmedAt:Long
){
    fun contains(at:Long)=at>0&&at<before
    fun attribution(ride:Boolean=false)=AssetAttribution(if(ride)vehicle else null,battery,device,OwnershipConfidence.CONFIRMED)
}
internal data class LegacyRecoveryPreview(val pack:String,val vehicle:AssetId,val battery:AssetId,val device:AssetId,
    val before:Long,val rides:Int,val charges:Int,val km:Double,val ah:Double,val vehicleName:String,val batteryName:String)

internal object AssetLegacyRecovery{
    const val TABLE="asset_legacy_history_confirmations"
    fun prepare(db:SQLiteDatabase){
        db.execSQL("""CREATE TABLE IF NOT EXISTS asset_legacy_history_confirmations(
            legacy_pack TEXT PRIMARY KEY NOT NULL CHECK(length(legacy_pack)=64),
            vehicle_id TEXT NOT NULL REFERENCES asset_vehicles(id),
            battery_id TEXT NOT NULL REFERENCES asset_batteries(id),
            device_id TEXT NOT NULL REFERENCES asset_devices(id),
            before_ms INTEGER NOT NULL CHECK(before_ms>0),
            confirmed_ms INTEGER NOT NULL CHECK(confirmed_ms>=before_ms))""")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS asset_legacy_history_no_update BEFORE UPDATE ON "+TABLE+" BEGIN SELECT RAISE(ABORT,'immutable legacy confirmation'); END")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS asset_legacy_history_no_delete BEFORE DELETE ON "+TABLE+" BEGIN SELECT RAISE(ABORT,'immutable legacy confirmation'); END")
    }
    /** Read transfer-safe metadata; independently validate the old pack's physical device
     * evidence and cutoff. A restored confirmation needs no device-local migration receipt. */
    fun read(db:SQLiteDatabase):Map<String,LegacyHistoryOwner>{
        if(!AssetHistoryIndex.exists(db,TABLE))return emptyMap()
        val result=linkedMapOf<String,LegacyHistoryOwner>()
        if(!AssetHistoryIndex.exists(db,"asset_migration_packs")||!AssetHistoryIndex.exists(db,"asset_capture_scopes"))return result
        db.rawQuery("""SELECT h.legacy_pack,h.vehicle_id,h.battery_id,h.device_id,h.before_ms,h.confirmed_ms
            FROM asset_legacy_history_confirmations h
            JOIN asset_migration_packs p ON p.legacy_pack=h.legacy_pack AND p.device_id=h.device_id
            JOIN asset_devices d ON d.id=h.device_id AND d.kind='BMS'
            JOIN asset_vehicles v ON v.id=h.vehicle_id JOIN asset_batteries b ON b.id=h.battery_id
            WHERE p.confidence='LEGACY_UNCONFIRMED'
            AND EXISTS(SELECT 1 FROM asset_legacy_pack_aliases a WHERE a.legacy_pack=h.legacy_pack
                AND a.device_id=h.device_id AND a.confidence='LEGACY_UNCONFIRMED')
            AND NOT EXISTS(SELECT 1 FROM asset_capture_scopes s WHERE s.storage_key=h.legacy_pack)
            AND h.before_ms=(SELECT min(created_ms) FROM asset_capture_scopes WHERE source='BMS' AND device_id=h.device_id)
            AND EXISTS(SELECT 1 FROM asset_capture_scopes s WHERE s.source='BMS' AND s.device_id=h.device_id
                AND s.vehicle_id=h.vehicle_id AND s.battery_id=h.battery_id AND s.created_ms=h.before_ms)""",null).use{q->
            while(q.moveToNext()){
                val h=LegacyHistoryOwner(q.getString(0),AssetId.parse(q.getString(1)),AssetId.parse(q.getString(2)),AssetId.parse(q.getString(3)),q.getLong(4),q.getLong(5))
                if(AssetRules.validPack(h.pack)&&h.before>0&&h.confirmedAt>=h.before)result[h.pack]=h
            }
        }
        return result
    }
    /** Only expose the original migrated source for which the current, same
     * vehicle/battery/BMS identities and first admitted capture are proven. */
    fun preview(db:SQLiteDatabase):LegacyRecoveryPreview?{
        if(!listOf("asset_migration_run","asset_migration_packs","asset_capture_scopes").all{AssetHistoryIndex.exists(db,it)})return null
        val catalog=AssetCatalog.read(AssetRepository(db))
        val v=catalog.selection.vehicle?:return null
        val b=catalog.selection.monitoredBattery?:return null
        if(catalog.installed(v)?.battery!=b)return null
        val endpoint=CaptureTopology.resolve(AssetRepository(db),System.currentTimeMillis()).bms?:return null
        val device=endpoint.scope.device?:return null
        val pack=endpoint.address?.let(SessionStore::pack)?:return null
        if(read(db).containsKey(pack))return null
        if(!db.rawQuery("""SELECT 1 FROM asset_migration_run r JOIN asset_migration_packs p ON p.device_id=r.battery_device_id
            JOIN asset_legacy_pack_aliases a ON a.legacy_pack=p.legacy_pack AND a.device_id=p.device_id
            WHERE r.id=1 AND r.state='VERIFIED' AND r.vehicle_id=? AND r.battery_id=? AND r.battery_device_id=?
            AND p.legacy_pack=? AND p.confidence='LEGACY_UNCONFIRMED' AND a.confidence='LEGACY_UNCONFIRMED'""",
            arrayOf(v.value,b.value,device.value,pack)).use{it.moveToFirst()})return null
        if(db.rawQuery("SELECT 1 FROM asset_capture_scopes WHERE storage_key=?",arrayOf(pack)).use{it.moveToFirst()})return null
        val cutoff=db.rawQuery("SELECT min(created_ms) FROM asset_capture_scopes WHERE source='BMS' AND device_id=?",arrayOf(device.value)).use{
            if(!it.moveToFirst()||it.isNull(0))null else it.getLong(0)
        }?:return null
        if(!db.rawQuery("SELECT 1 FROM asset_capture_scopes WHERE source='BMS' AND device_id=? AND vehicle_id=? AND battery_id=? AND created_ms=?",
                arrayOf(device.value,v.value,b.value,cutoff.toString())).use{it.moveToFirst()})return null
        val preview=db.rawQuery("""SELECT sum(CASE WHEN kind='RIDE' THEN 1 ELSE 0 END),
            sum(CASE WHEN kind='CHARGE' THEN 1 ELSE 0 END),sum(CASE WHEN kind='RIDE' THEN km ELSE 0 END),
            sum(CASE WHEN kind='CHARGE' THEN ah ELSE 0 END) FROM sessions
            WHERE pack=? AND start>0 AND end>=start AND end<?""",arrayOf(pack,cutoff.toString())).use{q->
            check(q.moveToFirst())
            LegacyRecoveryPreview(pack,v,b,device,cutoff,q.getInt(0),q.getInt(1),q.getDouble(2),q.getDouble(3),
                catalog.name(AssetRef(AssetKind.VEHICLE,v)),catalog.name(AssetRef(AssetKind.BATTERY,b)))
        }
        return preview.takeIf{it.rides+it.charges>0}
    }
    fun append(db:SQLiteDatabase,expected:LegacyRecoveryPreview,now:Long){
        check(db.inTransaction())
        val existing=read(db)[expected.pack]
        if(existing!=null){
            require(existing.vehicle==expected.vehicle&&existing.battery==expected.battery&&existing.device==expected.device&&existing.before==expected.before)
            return
        }
        require(preview(db)==expected){"历史来源或资产已变化，请重新核对"}
        require(now>=expected.before)
        prepare(db)
        db.insertOrThrow(TABLE,null,ContentValues().apply{
            put("legacy_pack",expected.pack);put("vehicle_id",expected.vehicle.value);put("battery_id",expected.battery.value)
            put("device_id",expected.device.value);put("before_ms",expected.before);put("confirmed_ms",now)
        })
        check(read(db)[expected.pack]?.battery==expected.battery)
    }
    private fun backup(c:Context,db:SQLiteDatabase){
        // Private pre-confirmation metadata snapshot; original raw databases are untouched.
        val dir=File(c.filesDir,"asset-controlled-backup").apply{check(isDirectory||mkdirs())}
        val file=File(dir,"legacy-confirm-before-"+UUID.randomUUID()+".jsonl")
        val md=LegacyDigest.newDigest()
        try{
            FileOutputStream(file).use{out->
                AssetBackupMetadata.export(db,false){r->
                    val line=r.json().toString()+"\n";val bytes=line.toByteArray(Charsets.UTF_8)
                    out.write(bytes);md.update(bytes)
                }
                out.fd.sync()
            }
            val expected=LegacyDigest.hex(md.digest())
            val actual=LegacyDigest.newDigest()
            file.inputStream().use{input->val buf=ByteArray(65536);while(true){val n=input.read(buf);if(n<0)break;actual.update(buf,0,n)}}
            check(expected==LegacyDigest.hex(actual.digest())){"历史归属备份校验失败"}
        }catch(t:Throwable){file.delete();throw t}
    }
    suspend fun confirm(c:Context,expected:LegacyRecoveryPreview):Result<Unit> = runCatching{
        check(AssetCatalogService.available()){"请先恢复已核验的资产采集状态"}
        check(AssetOperationFence.tryEnter(AssetOperationFence.Owner.CUTOVER)){"其他资产维护正在进行"}
        try{
            withContext(Dispatchers.IO){
                AssetControlledMigration.disconnected(c){guard->
                    guard()
                    SessionStore.backupAccess(c){db->
                        guard()
                        if(read(db)[expected.pack]==null)backup(c,db)
                        AssetBackupMetadata.transaction(db){guard();append(db,expected,System.currentTimeMillis());guard()}
                        AssetProjectionCache.install(db)
                    }
                }
            }
            AssetCatalogService.revision.value++
        }finally{AssetOperationFence.leave(AssetOperationFence.Owner.CUTOVER)}
    }
}
