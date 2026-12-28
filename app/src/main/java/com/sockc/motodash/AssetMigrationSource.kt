package com.sockc.motodash

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.math.BigDecimal
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

internal data class LegacyDefaults(
    val vehicleAddress:String?,val vehicleName:String?,val batteryAddress:String?,
    val nominalMv:Int?,val ratedMah:Int?,val sameLocalVehicleGrant:Boolean
)
internal data class LegacyRow(
    val source:String,val key:String,val json:String,val type:AssetRecordType?=null,
    val pack:String?=null,val at:Long?=null,val ride:Boolean=false,
    val totals:Map<String,BigDecimal> = emptyMap()
)
internal data class LegacyManifest(val digest:String,val counts:Map<String,Long>,val totals:Map<String,String>){
    fun encode()=JSONObject().put("sha256",digest).put("counts",JSONObject(counts)).put("totals",JSONObject(totals)).toString()
}
internal interface LegacyAssetSource{
    val defaults:LegacyDefaults
    fun scan(visit:(LegacyRow)->Unit)
}
internal object LegacyDigest{
    fun newDigest()=MessageDigest.getInstance("SHA-256")
    fun hex(bytes:ByteArray)=bytes.joinToString(""){"%02x".format(it.toInt() and 255)}
    fun sha(value:String)=hex(newDigest().digest(value.toByteArray(Charsets.UTF_8)))
    fun line(md:MessageDigest,line:String){md.update((line+"\n").toByteArray(Charsets.UTF_8))}
    fun manifest(source:LegacyAssetSource,visit:(LegacyRow)->Unit={}):LegacyManifest{
        val counts=sortedMapOf<String,Long>();val totals=sortedMapOf<String,BigDecimal>();val md=newDigest()
        source.scan{row->
            line(md,row.json);counts[row.source]=(counts[row.source]?:0L)+1L
            row.totals.forEach{(k,v)->totals[k]=(totals[k]?:BigDecimal.ZERO)+v}
            visit(row)
        }
        return LegacyManifest(hex(md.digest()),counts,totals.mapValues{it.value.stripTrailingZeros().toPlainString()})
    }
}
/** Reads the two EXISTING databases and local preference values. It never mutates
 * originals or interprets BMS capacity events as measured energy. */
internal class LegacySqliteSource(
    private val session:SQLiteDatabase,private val archive:SQLiteDatabase,
    private val preferences:Map<String,Map<String,Any?>>,override val defaults:LegacyDefaults,
    private val wallpapers:Map<String,ByteArray> = emptyMap(),
    private val preferencesNow:(()->Map<String,Map<String,Any?>>)?=null,private val wallpapersNow:(()->Map<String,ByteArray>)?=null
):LegacyAssetSource{
    private fun Cursor.value(name:String):String?=getColumnIndex(name).let{if(it<0||isNull(it))null else getString(it)}
    private fun Cursor.time(name:String)=value(name)?.let{runCatching{it.toBigDecimal().longValueExact()}.getOrNull()}?.takeIf{it>0}
    private fun Cursor.amount(name:String)=value(name)?.toBigDecimalOrNull()
    private fun Cursor.payload():JSONObject=JSONObject().apply{
        for(i in 0 until columnCount){
            val item=JSONArray()
            when(getType(i)){
                Cursor.FIELD_TYPE_NULL->item.put("null")
                Cursor.FIELD_TYPE_INTEGER->item.put("i").put(getLong(i).toString())
                Cursor.FIELD_TYPE_FLOAT->item.put("f").put(java.lang.Double.toHexString(getDouble(i)))
                Cursor.FIELD_TYPE_STRING->item.put("s").put(getString(i))
                Cursor.FIELD_TYPE_BLOB->item.put("blob").put(android.util.Base64.encodeToString(getBlob(i),android.util.Base64.NO_WRAP))
                else->error("unsupported SQLite type")
            }
            put(getColumnName(i),item)
        }
    }
    private fun row(table:String,key:String,body:Any,type:AssetRecordType?=null,pack:String?=null,at:Long?=null,totals:Map<String,BigDecimal> = emptyMap(),ride:Boolean=false):LegacyRow{
        val validPack=pack?.takeIf(AssetRules::validPack)
        val json=JSONObject().put("source",table).put("key",key).put("pack",validPack?:JSONObject.NULL)
            .put("time",at?:JSONObject.NULL).put("payload",body).toString()
        return LegacyRow(table,key,json,type,validPack,at,ride,totals)
    }
    private fun key(vararg parts:String)=JSONArray(parts.toList()).toString()
    private fun query(db:SQLiteDatabase,sql:String,visit:(Cursor)->Unit){db.rawQuery(sql,null).use{while(it.moveToNext())visit(it)}}
    private fun prefValue(v:Any?):JSONArray=when(v){
        null->JSONArray().put("null")
        is Boolean->JSONArray().put("b").put(v)
        is Int->JSONArray().put("i").put(v.toString())
        is Long->JSONArray().put("l").put(v.toString())
        is Float->JSONArray().put("f").put(java.lang.Float.toHexString(v))
        is String->JSONArray().put("s").put(v)
        is Set<*>->JSONArray().put("set").put(JSONArray(v.map{it.toString()}.sorted()))
        else->error("unknown preference type")
    }
    private fun prefPack(file:String,k:String):String?=when(file){
        "motodash"->Regex("^(?:pack_|ant_channel_|ant_route_)([a-f0-9]{64})(?:_|$)").find(k)?.groupValues?.get(1)
        "range_learning"->Regex("^range4_([a-f0-9]{64})_").find(k)?.groupValues?.get(1)
        "motodash_advanced_v1","motodash_battery_engine_v1","motodash_battery_snapshot"->Regex("^([a-f0-9]{64})(?:_|$)").find(k)?.groupValues?.get(1)
        else->null
    }
    override fun scan(visit:(LegacyRow)->Unit){
        query(session,"SELECT * FROM sessions ORDER BY id"){q->
            val ride=q.value("kind")=="RIDE";val charge=q.value("kind")=="CHARGE"
            require(ride||charge)
            val sums=linkedMapOf<String,BigDecimal>("sessions" to BigDecimal.ONE,(if(ride)"rides" else "charges") to BigDecimal.ONE)
            listOf("km","discharge","charge","ah","discharge_ah","seconds").forEach{k->q.amount(k)?.let{sums[(if(ride)"ride_" else "charge_")+k]=it}}
            visit(row("sessions",key("sessions",q.value("id")!!),q.payload(),if(ride)AssetRecordType.RIDE else AssetRecordType.CHARGE,q.value("pack"),q.time("start"),sums,ride))
        }
        // Keep original point timestamps (legacy NULL stays NULL); joining the existing parent
        // is only for provenance. Points are not re-integrated or counted as sessions.
        query(session,"SELECT p.*,s.pack AS _source_pack,s.kind AS _source_kind FROM points p LEFT JOIN sessions s ON s.id=p.id ORDER BY p.id,p.second"){q->
            visit(row("points",key("points",q.value("id")!!,q.value("second")!!),q.payload(),if(q.value("_source_kind")=="RIDE")AssetRecordType.RIDE else if(q.value("_source_kind")=="CHARGE")AssetRecordType.CHARGE else null,q.value("_source_pack"),q.time("at"),ride=q.value("_source_kind")=="RIDE"))
        }
        query(archive,"SELECT * FROM logs ORDER BY pack,fingerprint"){q->
            visit(row("logs",key("logs",q.value("pack")!!,q.value("fingerprint")!!),q.payload(),AssetRecordType.RAW_BMS_EVENT,q.value("pack"),q.time("captured")))
        }
        query(archive,"SELECT * FROM cells ORDER BY pack,at"){q->
            visit(row("cells",key("cells",q.value("pack")!!,q.value("at")!!),q.payload(),AssetRecordType.CELL,q.value("pack"),q.time("at")))
        }
        query(archive,"SELECT * FROM telemetry ORDER BY pack,at,event"){q->
            val e=q.value("event").orEmpty()
            val kind=when{e in setOf("Ah 异常","SOC 跳变","SOC/Ah 跳变")->AssetRecordType.CORRECTION
                e.startsWith("BMS 累计")->AssetRecordType.COUNTER;else->AssetRecordType.TELEMETRY}
            visit(row("telemetry",key("telemetry",q.value("pack")!!,q.value("at")!!,e),q.payload(),kind,q.value("pack"),q.time("at")))
        }
        for((file,values) in (preferencesNow?.invoke()?:preferences).toSortedMap())for((k,v) in values.toSortedMap()){
            // Local grants, budgets and Bluetooth identities remain local and untouched.
            // Even the private migration receipt contains only a hash of those values.
            val protected=file==NiuAutoSettings.FILE||file=="motodash"&&k in setOf("address","vehicle_saved_address")
            val encoded=prefValue(v)
            val body=if(protected)JSONArray().put("local-only-sha256").put(LegacyDigest.sha(encoded.toString())) else encoded
            val source="pref:"+file
            val pack=prefPack(file,k)
            visit(row(source,key(source,k),body,pack=pack))
            // Exact per-event original references for alarm history & notices. The full preference blob
            // is also retained, so malformed/unknown rows never disappear.
            if((file=="motodash_alarm_history"&&k=="events"||file==NoticeCenter.FILE&&k=="rows")&&v is String){
                val events=runCatching{JSONArray(v)}.getOrNull()
                if(events!=null)for(i in 0 until events.length()){
                    val e=events.optJSONObject(i)?:continue
                    val at=e.optLong("at").takeIf{it>0}
                    val identity=e.optString("id").takeIf{it.isNotBlank()}?:key(e.optString("pack"),e.optString("at"),e.optString("kind"),i.toString())
                    visit(row("event:"+file,key("event:"+file,identity,i.toString()),e,if(file==NoticeCenter.FILE)AssetRecordType.NOTICE else AssetRecordType.RAW_BMS_EVENT,e.optString("pack"),at))
                }
            }
        }
        for((name,bytes) in (wallpapersNow?.invoke()?:wallpapers).toSortedMap()){
            visit(row("wallpaper",key("wallpaper",name),JSONArray().put("blob").put(android.util.Base64.encodeToString(bytes,android.util.Base64.NO_WRAP))))
        }
    }
    companion object{
        val files=listOf("motodash","motodash_battery_snapshot","motodash_advanced_v1","range_learning","motodash_alarm_history",ChargeBills.FILE,ChargeGrouping.FILE,BatteryEngineStore.FILE,NoticeCenter.FILE,NiuAutoSettings.FILE)
        fun forContext(c:Context,session:SQLiteDatabase,archive:SQLiteDatabase):LegacySqliteSource{
            fun readPrefs()=files.associateWith{c.getSharedPreferences(it,Context.MODE_PRIVATE).all}
            val prefs=readPrefs()
            val config=prefs.getValue("motodash")
            fun address(k:String)=(config[k] as? String)?.uppercase(java.util.Locale.ROOT)?.takeIf{AssetRules.validAddress(it)}
            val vehicle=address("vehicle_saved_address");val battery=address("address");val pack=battery?.let(SessionStore::pack)
            fun number(k:String,low:Double,high:Double):Int?=((config[RidePreferences.profileKey(pack,k)]?:config[k]) as? Number)?.toDouble()?.takeIf{it.isFinite()&&it in low..high}?.let{(it*1000).toInt()}
            val savedGrant=vehicle!=null&&NiuAutoSettings.address(c)==vehicle&&!NiuAutoSettings.paused(c)
            // This is ONLY a same-phone reference; no authorization is installed here.
            val defaults=LegacyDefaults(vehicle,config["vehicle_saved_name"] as? String,battery,number("nominal_v",12.0,150.0),number("rated_ah",1.0,1000.0),savedGrant)
            fun readPics()=listOf("aa_wall_day.jpg","aa_wall_night.jpg").mapNotNull{name->File(c.filesDir,name).takeIf{it.isFile}?.let{require(it.length()<=4*1024*1024);name to it.readBytes()}}.toMap()
            return LegacySqliteSource(session,archive,prefs,defaults,readPics(),::readPrefs,::readPics)
        }
    }
}
