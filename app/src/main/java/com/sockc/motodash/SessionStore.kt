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
    private class Db(context:Context):SQLiteOpenHelper(context,"motodash_sessions.db",null,3){
        override fun onCreate(db:SQLiteDatabase){
            db.execSQL("CREATE TABLE sessions (id TEXT PRIMARY KEY,pack TEXT NOT NULL,kind TEXT NOT NULL,start INTEGER NOT NULL,end INTEGER NOT NULL,seconds REAL NOT NULL,km REAL NOT NULL,discharge REAL NOT NULL,charge REAL NOT NULL,ah REAL NOT NULL,soc0 INTEGER NOT NULL,soc1 INTEGER NOT NULL,delta INTEGER NOT NULL,temp INTEGER NOT NULL,speed REAL NOT NULL,gps_missing INTEGER NOT NULL,discharge_ah REAL,covered_seconds REAL,moving_seconds REAL,paired_wh REAL,paired_ah REAL,estimated_seconds REAL)")
            db.execSQL("CREATE INDEX session_start ON sessions(start DESC)")
            db.execSQL("CREATE TABLE points (id TEXT NOT NULL,second INTEGER NOT NULL,delta INTEGER NOT NULL,temp INTEGER NOT NULL,PRIMARY KEY(id,second))")
        }
        override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int){
            check(oldVersion in 1..2&&newVersion==3)
            if(oldVersion==1)db.execSQL("ALTER TABLE sessions ADD COLUMN discharge_ah REAL")
            db.execSQL("ALTER TABLE sessions ADD COLUMN covered_seconds REAL")
            db.execSQL("ALTER TABLE sessions ADD COLUMN moving_seconds REAL")
            db.execSQL("ALTER TABLE sessions ADD COLUMN paired_wh REAL")
            db.execSQL("ALTER TABLE sessions ADD COLUMN paired_ah REAL")
            db.execSQL("ALTER TABLE sessions ADD COLUMN estimated_seconds REAL")
        }
    }
    private fun rows(db:SQLiteDatabase):List<SessionRecord>{
        val out=mutableListOf<SessionRecord>()
        db.rawQuery("SELECT id,pack,kind,start,end,seconds,km,discharge,charge,ah,soc0,soc1,delta,temp,speed,gps_missing,discharge_ah,covered_seconds,moving_seconds,paired_wh,paired_ah,estimated_seconds FROM sessions ORDER BY start DESC LIMIT 2000",null).use{c->
            while(c.moveToNext())out+=SessionRecord(c.getString(0),c.getString(1),SessionKind.valueOf(c.getString(2)),c.getLong(3),c.getLong(4),c.getDouble(5),c.getDouble(6),c.getDouble(7),c.getDouble(8),c.getDouble(9),c.getInt(10),c.getInt(11),c.getInt(12),c.getInt(13),c.getDouble(14),c.getInt(15)!=0,if(c.isNull(16))null else c.getDouble(16),if(c.isNull(17))null else c.getDouble(17),if(c.isNull(18))null else c.getDouble(18),if(c.isNull(19))null else c.getDouble(19),if(c.isNull(20))null else c.getDouble(20),if(c.isNull(21))null else c.getDouble(21))
        }
        return out
    }
    fun load(context:Context){
        val app=context.applicationContext
        worker.execute{
            runCatching{rows(db(app))}.onSuccess{state.value=SessionHistory(it,true)}.onFailure{state.value=state.value.copy(error="读取本地历史失败")}
        }
    }
    fun save(context:Context,checkpoint:SessionCheckpoint){
        val app=context.applicationContext
        worker.execute{
            runCatching{
                val d=db(app);val r=checkpoint.record;val p=checkpoint.point
                d.beginTransaction()
                try{
                    val values=ContentValues().apply{
                        put("id",r.id);put("pack",r.pack);put("kind",r.kind.name);put("start",r.start);put("end",r.end);put("seconds",r.seconds);put("km",r.km)
                        put("discharge",r.dischargeWh);put("charge",r.chargeWh);put("ah",r.chargeAh);put("soc0",r.startSoc);put("soc1",r.endSoc)
                        put("delta",r.maxDelta);put("temp",r.maxTemp);put("speed",r.maxSpeed);put("gps_missing",if(r.gpsMissing)1 else 0);if(r.dischargeAh==null)putNull("discharge_ah") else put("discharge_ah",r.dischargeAh)
                        listOf("covered_seconds" to r.coveredSeconds,"moving_seconds" to r.movingSeconds,"paired_wh" to r.pairedWh,"paired_ah" to r.pairedAh,"estimated_seconds" to r.estimatedSeconds).forEach{(n,v)->if(v==null)putNull(n) else put(n,v)}
                    }
                    check(d.insertWithOnConflict("sessions",null,values,SQLiteDatabase.CONFLICT_REPLACE)!=-1L)
                    val point=ContentValues().apply{put("id",p.id);put("second",p.second);put("delta",p.delta);put("temp",p.temp)}
                    check(d.insertWithOnConflict("points",null,point,SQLiteDatabase.CONFLICT_REPLACE)!=-1L)
                    d.setTransactionSuccessful()
                }finally{d.endTransaction()}
                rows(d)
            }.onSuccess{state.value=SessionHistory(it,true)}.onFailure{state.value=state.value.copy(error="本地历史写入失败；后续检查点将重试")}
        }
    }
    /** Latest 1440 checkpoints per selected session (up to ~6h of 15 s samples). */
    fun points(context:Context,id:String):List<SessionPoint>{
        // Called on an IO coroutine; SQLiteOpenHelper permits concurrent reads.
        val h= synchronized(this){helper?:Db(context.applicationContext).also{helper=it}}
        val out=mutableListOf<SessionPoint>()
        h.readableDatabase.rawQuery("SELECT id,second,delta,temp FROM points WHERE id=? ORDER BY second DESC LIMIT 1440",arrayOf(id)).use{c->
            while(c.moveToNext())out+=SessionPoint(c.getString(0),c.getLong(1),c.getInt(2),c.getInt(3))
        }
        return out.asReversed()
    }
}

