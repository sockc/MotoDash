package com.sockc.motodash

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.security.MessageDigest

/** Non-secret, permanent association for cloud-imported local profiles. The
 * local UUID is independently generated; only a hash of the exact authorized
 * endpoint/opaque vehicle ID is retained. No bearer, MAC, or control grant. */
internal object AssetCloudIdentity{
    const val TABLE="asset_cloud_identities"
    fun hash(endpoint:String,cloud:String):String{
        require(NiuCloudPolicy.validEndpoint(java.net.URI(endpoint).resolve("/").toString())==endpoint&&AssetRules.validPack(cloud))
        val u=java.net.URI(endpoint)
        val canonical=java.net.URI("https",null,u.host.lowercase(java.util.Locale.ROOT),if(u.port==443)-1 else u.port,u.path,null,null).toASCIIString()
        return MessageDigest.getInstance("SHA-256").digest(("niu-cloud-vehicle-v1|"+canonical+"|"+cloud).toByteArray(Charsets.UTF_8))
            .joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    fun prepare(db:SQLiteDatabase){
        db.execSQL("CREATE TABLE IF NOT EXISTS "+TABLE+" (vehicle_id TEXT PRIMARY KEY NOT NULL REFERENCES asset_vehicles(id),identity_hash TEXT NOT NULL UNIQUE CHECK(length(identity_hash)=64))")
    }
    fun read(db:SQLiteDatabase):Map<AssetId,String>{
        if(!AssetHistoryIndex.exists(db,TABLE))return emptyMap()
        return db.rawQuery("SELECT vehicle_id,identity_hash FROM "+TABLE+" ORDER BY vehicle_id",null).use{q->
            buildMap{while(q.moveToNext()){val id=AssetId.parse(q.getString(0));val key=q.getString(1);require(AssetRules.validPack(key));put(id,key)}}
        }
    }
    fun bind(db:SQLiteDatabase,id:AssetId,identity:String){
        check(db.inTransaction());require(AssetRules.validPack(identity));prepare(db)
        db.insertOrThrow(TABLE,null,ContentValues().apply{put("vehicle_id",id.value);put("identity_hash",identity)})
    }
    /** Called by the explicit account binding editor on IO, never by a home
     * render. A cloud draft cannot be rebound to a different physical car. */
    /** Existing encrypted legacy read grant is kept untouched. Only explicit
     * re-verification of the original migrated vehicle/battery and exact
     * saved physical endpoints may reuse it; no control grant is copied. */
    fun originalLegacyScope(c:Context,scope:NiuCloudScope):NiuCloudScope?{
        val v=scope.vehicle?:return null;val b=scope.battery?:return null
        val p=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
        val address=p.getString("address",null)?:return null
        val legacy=NiuCloudScope.legacy(c,SessionStore.pack(address))?:return null
        val same=SessionStore.backupAccess(c){db->
            val catalog=AssetCatalog.read(AssetRepository(db))
            if(catalog.selection.vehicle!=v||catalog.selection.monitoredBattery!=b||catalog.installed(v)?.battery!=b)return@backupAccess false
            val plan=CaptureTopology.resolve(AssetRepository(db),System.currentTimeMillis())
            db.rawQuery("SELECT vehicle_id,battery_id,vehicle_device_id,battery_device_id FROM asset_migration_run WHERE id=1 AND state='VERIFIED'",null).use{q->
                q.moveToFirst()&&q.getString(0)==v.value&&q.getString(1)==b.value&&q.getString(2)==plan.vehicle?.scope?.device?.value&&
                    q.getString(3)==plan.bms?.scope?.device?.value&&plan.bms?.address==address&&plan.vehicle?.address==p.getString(VehicleProbeService.SAVED_ADDRESS,null)
            }
        }
        return legacy.takeIf{same}
    }
    fun permitsBinding(c:Context,vehicle:AssetId?,identity:String):Boolean{
        if(vehicle==null)return true
        return SessionStore.backupAccess(c){db->
            val keys=read(db)
            (keys[vehicle]==null||keys[vehicle]==identity)&&keys.none{it.key!=vehicle&&it.value==identity}
        }
    }
}
