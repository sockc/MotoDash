package com.sockc.motodash

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.BitmapFactory
import android.util.AtomicFile
import android.util.Base64
import java.io.File
import org.json.JSONObject

/** The global AA settings are the existing renderer's cache. Store an exact
 * per-vehicle copy before a quiesced switch, and replay only display settings
 * and static wallpaper files. No connection, authorization or launch budget
 * is included. */
internal object AssetVehicleProfiles{
    const val TABLE="asset_vehicle_profiles"
    const val CACHE_ID="asset_current_vehicle"
    private val pictures=listOf("aa_wall_day.jpg","aa_wall_night.jpg")
    const val MAX_PAYLOAD=12*1024*1024
    data class Payload(val settings:Map<String,Any>,val images:Map<String,ByteArray>,val automation:AssetAutomationSettings?=null)
    fun empty()=JSONObject().put("settings",JSONObject()).put("images",JSONObject()).toString()
    fun decode(raw:String):Payload{
        require(raw.length<=MAX_PAYLOAD)
        val o=JSONObject(raw)
        require(o.keys().asSequence().toSet() in setOf(setOf("settings","images"),setOf("settings","images","automation")))
        val settings=o.getJSONObject("settings")
        val values=settings.keys().asSequence().associateWith{key->ConfigBackup.instrumentValue(key,settings.get(key))}
        val images=o.getJSONObject("images")
        val pics=images.keys().asSequence().associateWith{k->
            require(k in pictures)
            val bytes=Base64.decode(images.getString(k),Base64.NO_WRAP)
            require(bytes.size in 1..4*1024*1024)
            val opts=BitmapFactory.Options().apply{inJustDecodeBounds=true}
            BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts)
            require(opts.outWidth in 1..2560&&opts.outHeight in 1..2560&&opts.outMimeType=="image/jpeg")
            bytes
        }
        return Payload(values,pics,if(o.has("automation"))AssetAutomationSettings.decode(o.getJSONObject("automation"))else null)
    }
    fun capture(c:Context):String{
        val p=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
        val settings=JSONObject()
        p.all.toSortedMap().forEach{(k,v)->if(v!=null&&ConfigBackup.instrumentKey(k))settings.put(k,ConfigBackup.instrumentValue(k,v))}
        val images=JSONObject()
        pictures.forEach{k->
            val file=File(c.filesDir,k)
            if(file.isFile){require(file.length() in 1..4L*1024*1024);images.put(k,Base64.encodeToString(file.readBytes(),Base64.NO_WRAP))}
        }
        return JSONObject().put("settings",settings).put("images",images).put("automation",AssetAutomationProfiles.capture(c).encode()).toString().also{decode(it)}
    }
    fun prepare(db:SQLiteDatabase){
        db.execSQL("""CREATE TABLE IF NOT EXISTS asset_vehicle_profiles(vehicle_id TEXT PRIMARY KEY NOT NULL REFERENCES asset_vehicles(id),payload TEXT NOT NULL,updated_ms INTEGER NOT NULL CHECK(updated_ms>0))""")
    }
    fun read(db:SQLiteDatabase,vehicle:AssetId):String?{
        if(!AssetHistoryIndex.exists(db,TABLE))return null
        // CursorWindow has a much smaller per-row limit than the configured
        // wallpaper payload. Fetch bounded SQLite substrings, not the large row.
        val length=db.rawQuery("SELECT length(payload) FROM "+TABLE+" WHERE vehicle_id=?",arrayOf(vehicle.value)).use{q->if(q.moveToFirst())q.getInt(0)else null}?:return null
        require(length in 1..MAX_PAYLOAD)
        val chunk=128*1024
        val out=StringBuilder(length)
        var start=1
        while(start<=length){
            val part=db.rawQuery("SELECT substr(payload,?,?) FROM "+TABLE+" WHERE vehicle_id=?",arrayOf(start.toString(),chunk.toString(),vehicle.value)).use{q->check(q.moveToFirst());q.getString(0)}
            check(part.isNotEmpty())
            out.append(part);start+=chunk
        }
        return out.toString().also{require(it.length<=MAX_PAYLOAD)}
    }
    fun save(db:SQLiteDatabase,vehicle:AssetId,raw:String,at:Long){
        AssetRules.time(at);decode(raw);prepare(db)
        check(db.insertWithOnConflict(TABLE,null,ContentValues().apply{put("vehicle_id",vehicle.value);put("payload",raw);put("updated_ms",at)},SQLiteDatabase.CONFLICT_REPLACE)!=-1L)
    }
    fun cacheId(c:Context):AssetId?=c.getSharedPreferences("motodash",Context.MODE_PRIVATE).getString(CACHE_ID,null)?.let{runCatching{AssetId.parse(it)}.getOrNull()}
    /** Initial legacy settings are preserved only for the verified migrated
     * default vehicle. Other vehicles start with defaults, not copied consent. */
    fun seedLegacy(c:Context,vehicle:AssetId){
        val raw=capture(c)
        SessionStore.backupAccess(c){db->
            val existing=read(db,vehicle)
            if(existing==null)save(db,vehicle,raw,System.currentTimeMillis())
        }
        check(c.getSharedPreferences("motodash",Context.MODE_PRIVATE).edit().putString(CACHE_ID,vehicle.value).commit())
    }
    fun flushCurrent(c:Context){
        if(!AssetCaptureRuntime.ENABLED)return
        val id=cacheId(c)?:return
        val raw=capture(c)
        SessionStore.backupAccess(c){db->
            require(AssetRepository(db).selection().vehicle==id)
            if(read(db,id)!=raw)save(db,id,raw,System.currentTimeMillis())
        }
    }
    /** Apply snapshot while the switch journal is pending; failure leaves
     * capture blocked. Settings + cache ID commit only after wallpaper writes. */
    fun applyCache(c:Context,vehicle:AssetId?,raw:String){
        val p=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
        val payload=decode(raw);val edit=p.edit()
        p.all.keys.filter(ConfigBackup::instrumentKey).forEach{edit.remove(it)}
        payload.settings.forEach{(key,value)->when(value){is Int->edit.putInt(key,value);is Boolean->edit.putBoolean(key,value);is String->edit.putString(key,value);else->error("Unsupported instrument setting")}}
        pictures.forEach{k->
            val target=AtomicFile(File(c.filesDir,k))
            val bytes=payload.images[k]
            if(bytes==null)target.delete()else{
                val stream=target.startWrite()
                try{stream.write(bytes);target.finishWrite(stream)}catch(t:Throwable){target.failWrite(stream);throw t}
            }
            edit.putLong(if(k.contains("day"))"aa_wall_day_revision"else "aa_wall_night_revision",System.nanoTime())
        }
        if(vehicle==null)edit.remove(CACHE_ID)else edit.putString(CACHE_ID,vehicle.value)
        check(edit.commit())
    }
}
