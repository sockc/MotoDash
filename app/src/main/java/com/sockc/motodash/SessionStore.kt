package com.sockc.motodash

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.Executors

data class SessionHistory(val rows:List<SessionRecord> = emptyList(),val loaded:Boolean=false,val error:String?=null)

/** App-private SQLite. Serialized background IO. Checkpoints use stable IDs and atomic summary+point writes. */
object SessionStore{
    val state=MutableStateFlow(SessionHistory())
    private val worker=Executors.newSingleThreadExecutor()
    private var helper:Db?=null
    private fun db(context:Context):SQLiteDatabase{
        val h=synchronized(this){helper?:Db(context.applicationContext).also{helper=it}}
        return h.writableDatabase
    }
    fun <T> backupAccess(context:Context,block:(SQLiteDatabase)->T):T = worker.submit(java.util.concurrent.Callable{block(db(context.applicationContext))}).get()
    fun pack(address:String):String=MessageDigest.getInstance("SHA-256").digest(address.uppercase(Locale.ROOT).toByteArray()).joinToString(""){String.format(Locale.ROOT,"%02x",it.toInt() and 255)}
    // RC9 deliberately advances the SQLite schema, even with asset capture closed.
    // The raw tables are unchanged. SQLiteOpenHelper persists the new version in
    // the same transaction as the additive upgrade; an older APK (even if
    // force-installed) must refuse this file instead of opening it as legacy.
    internal const val SCHEMA_VERSION=6
    internal class Db(context:Context,name:String="motodash_sessions.db"):SQLiteOpenHelper(context,name,null,SCHEMA_VERSION){
        override fun onCreate(db:SQLiteDatabase){
            db.execSQL("CREATE TABLE sessions (id TEXT PRIMARY KEY,pack TEXT NOT NULL,kind TEXT NOT NULL,start INTEGER NOT NULL,end INTEGER NOT NULL,seconds REAL NOT NULL,km REAL NOT NULL,discharge REAL NOT NULL,charge REAL NOT NULL,ah REAL NOT NULL,soc0 INTEGER NOT NULL,soc1 INTEGER NOT NULL,delta INTEGER NOT NULL,temp INTEGER NOT NULL,speed REAL NOT NULL,gps_missing INTEGER NOT NULL,discharge_ah REAL,covered_seconds REAL,moving_seconds REAL,paired_wh REAL,paired_ah REAL,estimated_seconds REAL,start_in REAL,end_in REAL,start_out REAL,end_out REAL,gap_end INTEGER NOT NULL DEFAULT 0,evidence TEXT)")
            db.execSQL("CREATE INDEX session_start ON sessions(start DESC)")
            db.execSQL("CREATE TABLE points (id TEXT NOT NULL,second INTEGER NOT NULL,delta INTEGER NOT NULL,temp INTEGER NOT NULL,at REAL,voltage REAL,current REAL,power REAL,speed REAL,soc REAL,remaining REAL,PRIMARY KEY(id,second))")
        }
        override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int){
            check(oldVersion in 1 until SCHEMA_VERSION&&newVersion==SCHEMA_VERSION)
            if(oldVersion<4){
            if(oldVersion<3){
            if(oldVersion==1)db.execSQL("ALTER TABLE sessions ADD COLUMN discharge_ah REAL")
            db.execSQL("ALTER TABLE sessions ADD COLUMN covered_seconds REAL")
            db.execSQL("ALTER TABLE sessions ADD COLUMN moving_seconds REAL")
            db.execSQL("ALTER TABLE sessions ADD COLUMN paired_wh REAL")
            db.execSQL("ALTER TABLE sessions ADD COLUMN paired_ah REAL")
            db.execSQL("ALTER TABLE sessions ADD COLUMN estimated_seconds REAL")
            }
            db.execSQL("ALTER TABLE sessions ADD COLUMN start_in REAL")
            db.execSQL("ALTER TABLE sessions ADD COLUMN end_in REAL")
            db.execSQL("ALTER TABLE sessions ADD COLUMN start_out REAL")
            db.execSQL("ALTER TABLE sessions ADD COLUMN end_out REAL")
            db.execSQL("ALTER TABLE sessions ADD COLUMN gap_end INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE points ADD COLUMN at REAL")
            db.execSQL("ALTER TABLE points ADD COLUMN voltage REAL")
            db.execSQL("ALTER TABLE points ADD COLUMN current REAL")
            db.execSQL("ALTER TABLE points ADD COLUMN power REAL")
            db.execSQL("ALTER TABLE points ADD COLUMN speed REAL")
            db.execSQL("ALTER TABLE points ADD COLUMN soc REAL")
            db.execSQL("ALTER TABLE points ADD COLUMN remaining REAL")
            }
            if(oldVersion<5)db.execSQL("ALTER TABLE sessions ADD COLUMN evidence TEXT")
            // 5 → 6 is a version barrier only; do not rewrite any raw rows.
        }
    }
    private fun rows(db:SQLiteDatabase,all:Boolean=false):List<SessionRecord>{
        val out=mutableListOf<SessionRecord>()
        db.rawQuery("SELECT id,pack,kind,start,end,seconds,km,discharge,charge,ah,soc0,soc1,delta,temp,speed,gps_missing,discharge_ah,covered_seconds,moving_seconds,paired_wh,paired_ah,estimated_seconds,start_in,end_in,start_out,end_out,gap_end,evidence FROM sessions ORDER BY start DESC"+(if(all)"" else " LIMIT 2000"),null).use{c->
            while(c.moveToNext())out+=SessionRecord(c.getString(0),c.getString(1),SessionKind.valueOf(c.getString(2)),c.getLong(3),c.getLong(4),c.getDouble(5),c.getDouble(6),c.getDouble(7),c.getDouble(8),c.getDouble(9),c.getInt(10),c.getInt(11),c.getInt(12),c.getInt(13),c.getDouble(14),c.getInt(15)!=0,if(c.isNull(16))null else c.getDouble(16),if(c.isNull(17))null else c.getDouble(17),if(c.isNull(18))null else c.getDouble(18),if(c.isNull(19))null else c.getDouble(19),if(c.isNull(20))null else c.getDouble(20),if(c.isNull(21))null else c.getDouble(21),if(c.isNull(22))null else c.getDouble(22),if(c.isNull(23))null else c.getDouble(23),if(c.isNull(24))null else c.getDouble(24),if(c.isNull(25))null else c.getDouble(25),c.getInt(26)!=0,evidence=if(c.isNull(27))null else runCatching{EvidenceCodec.decode(c.getString(27))}.getOrNull())
        }
        return out
    }
    fun all(context:Context):List<SessionRecord> = backupAccess(context){rows(it,true)}
    internal fun assetHistory(context:Context):AssetHistorySnapshot=backupAccess(context){db->AssetHistorySnapshot(AssetHistoryIndex.read(db),rows(db,true))}
    fun load(context:Context){
        val app=context.applicationContext
        worker.execute{
            runCatching{rows(db(app))}.onSuccess{state.value=SessionHistory(it,true)}.onFailure{state.value=state.value.copy(error="读取本地历史失败")}
        }
    }
    fun save(context:Context,checkpoint:SessionCheckpoint)=save(context,checkpoint.record,checkpoint.point)
    fun save(context:Context,r:SessionRecord,p:SessionPoint?)=saveInternal(context,r,p,null)
    internal fun saveOwned(context:Context,r:SessionRecord,p:SessionPoint?,owner:CaptureSession)=saveInternal(context,r,p,owner)
    private fun saveInternal(context:Context,r:SessionRecord,p:SessionPoint?,owner:CaptureSession?){
        val app=context.applicationContext
        worker.execute{
            runCatching{
                val d=db(app)
                d.beginTransaction()
                try{
                    if(owner!=null)AssetCaptureRegistry.rememberSession(d,r,owner)
                    else check(!AssetCaptureRuntime.ENABLED){"Missing asset capture ownership"}
                    val values=ContentValues().apply{
                        put("id",r.id);put("pack",r.pack);put("kind",r.kind.name);put("start",r.start);put("end",r.end);put("seconds",r.seconds);put("km",r.km)
                        put("discharge",r.dischargeWh);put("charge",r.chargeWh);put("ah",r.chargeAh);put("soc0",r.startSoc);put("soc1",r.endSoc)
                        put("delta",r.maxDelta);put("temp",r.maxTemp);put("speed",r.maxSpeed);put("gps_missing",if(r.gpsMissing)1 else 0);if(r.dischargeAh==null)putNull("discharge_ah") else put("discharge_ah",r.dischargeAh)
                        listOf("covered_seconds" to r.coveredSeconds,"moving_seconds" to r.movingSeconds,"paired_wh" to r.pairedWh,"paired_ah" to r.pairedAh,"estimated_seconds" to r.estimatedSeconds,"start_in" to r.startIn,"end_in" to r.endIn,"start_out" to r.startOut,"end_out" to r.endOut).forEach{(n,v)->if(v==null)putNull(n) else put(n,v)}
                        put("gap_end",if(r.gapEnd)1 else 0);put("evidence",r.evidence?.let(EvidenceCodec::encode))
                    }
                    check(d.insertWithOnConflict("sessions",null,values,SQLiteDatabase.CONFLICT_REPLACE)!=-1L)
                    if(p!=null){val point=ContentValues().apply{put("id",p.id);put("second",p.second);put("delta",p.delta);put("temp",p.temp);put("at",p.at?.toDouble());put("voltage",p.voltage);put("current",p.current);put("power",p.power);put("speed",p.speed);put("soc",p.soc?.toDouble());put("remaining",p.remaining)}
                    check(d.insertWithOnConflict("points",null,point,SQLiteDatabase.CONFLICT_REPLACE)!=-1L)}
                    d.setTransactionSuccessful()
                }finally{d.endTransaction()}
                if(owner!=null)AssetProjectionCache.remember(owner.ownership())
                rows(d)
            }.onSuccess{state.value=SessionHistory(it,true)}.onFailure{state.value=state.value.copy(error="本地历史写入失败；后续检查点将重试")}
        }
    }
    /** Persisted checkpoints per selected session in chronological order. */
    fun points(context:Context,id:String):List<SessionPoint>{
        // Called on an IO coroutine; SQLiteOpenHelper permits concurrent reads.
        val h= synchronized(this){helper?:Db(context.applicationContext).also{helper=it}}
        val out=mutableListOf<SessionPoint>()
        h.readableDatabase.rawQuery("SELECT id,second,delta,temp,at,voltage,current,power,speed,soc,remaining FROM points WHERE id=? ORDER BY second ASC",arrayOf(id)).use{c->
            while(c.moveToNext())out+=SessionPoint(c.getString(0),c.getLong(1),c.getInt(2),c.getInt(3),if(c.isNull(4))null else c.getLong(4),if(c.isNull(5))null else c.getDouble(5),if(c.isNull(6))null else c.getDouble(6),if(c.isNull(7))null else c.getDouble(7),if(c.isNull(8))null else c.getDouble(8),if(c.isNull(9))null else c.getInt(9),if(c.isNull(10))null else c.getDouble(10))
        }
        return out
    }
}

