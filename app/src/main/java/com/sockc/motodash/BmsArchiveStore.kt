package com.sockc.motodash

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.Executors

data class ArchivedLog(val log:AntLog,val capturedAt:Long)
data class ArchivePage(val rows:List<ArchivedLog>,val total:Int)
data class ArchiveState(val revision:Long=0,val error:String?=null)
object BmsArchiveStore{
    val state=MutableStateFlow(ArchiveState())
    private val worker=Executors.newSingleThreadExecutor()
    private var helper:Db?=null
    private var lastPrune=0L
    private fun db(context:Context):Db=synchronized(this){helper?:Db(context.applicationContext).also{helper=it}}
    private class Db(context:Context):SQLiteOpenHelper(context,"motodash_bms_archive.db",null,2){
        override fun onCreate(db:SQLiteDatabase){
            db.execSQL("CREATE TABLE logs(pack TEXT NOT NULL, fingerprint TEXT NOT NULL, idx INTEGER NOT NULL, event INTEGER NOT NULL, runtime INTEGER NOT NULL, snapshot TEXT NOT NULL, captured INTEGER NOT NULL, PRIMARY KEY(pack,fingerprint))")
            db.execSQL("CREATE INDEX logs_pack_captured ON logs(pack,captured DESC)")
            db.execSQL("CREATE TABLE cells(pack TEXT NOT NULL, at INTEGER NOT NULL, soc INTEGER NOT NULL, current REAL NOT NULL, voltages TEXT NOT NULL, PRIMARY KEY(pack,at))")
            db.execSQL("CREATE INDEX cells_pack_at ON cells(pack,at DESC)")
            createTelemetry(db)
        }
        private fun createTelemetry(db:SQLiteDatabase){
            db.execSQL("CREATE TABLE telemetry(pack TEXT NOT NULL,at INTEGER NOT NULL,voltage REAL NOT NULL,current REAL NOT NULL,power INTEGER NOT NULL,soc INTEGER NOT NULL,remaining REAL NOT NULL,delta INTEGER NOT NULL,temp INTEGER NOT NULL,mos INTEGER NOT NULL,cells TEXT NOT NULL,event TEXT NOT NULL,speed REAL,source TEXT NOT NULL,PRIMARY KEY(pack,at,event))")
            db.execSQL("CREATE INDEX telemetry_pack_at ON telemetry(pack,at DESC)")
        }
        override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int){check(oldVersion==1&&newVersion==2);createTelemetry(db)}
    }
    fun <T> backupAccess(context:Context,block:(SQLiteDatabase)->T):T = worker.submit(java.util.concurrent.Callable{block(db(context.applicationContext).writableDatabase)}).get()
    fun refreshAfterRestore(){state.value=state.value.copy(revision=state.value.revision+1)}
    fun saveTelemetry(context:Context,pack:String,points:List<BatteryLogPoint>){
        if(points.isEmpty())return
        val app=context.applicationContext
        worker.execute{
            runCatching{
                val d=db(app).writableDatabase
                d.beginTransaction()
                try{
                    points.forEach{p->d.insertWithOnConflict("telemetry",null,ContentValues().apply{
                        put("pack",pack);put("at",p.at);put("voltage",p.voltage);put("current",p.current);put("power",p.power);put("soc",p.soc)
                        put("remaining",p.remaining);put("delta",p.delta);put("temp",p.temp);put("mos",p.mos);put("cells",p.cells);put("event",p.event);put("speed",p.speed);put("source",p.source)
                    },SQLiteDatabase.CONFLICT_IGNORE)}
                    // Keep event evidence indefinitely; regular detail rolls for 30 days.
                    if(points.last().at-lastPrune>=3600000L){
                        d.delete("telemetry","at<? AND event=''",arrayOf((points.last().at-30*86400000L).toString()));lastPrune=points.last().at
                    }
                    d.setTransactionSuccessful()
                }finally{d.endTransaction()}
            }.onFailure{state.value=state.value.copy(error="电池采样日志写入失败")}
        }
    }
    fun telemetry(context:Context,pack:String,page:Int,events:Boolean):List<BatteryLogPoint>{
        val out=mutableListOf<BatteryLogPoint>()
        db(context).readableDatabase.rawQuery("SELECT at,voltage,current,power,soc,remaining,delta,temp,mos,cells,event,speed,source FROM telemetry WHERE pack=?"+(if(events)" AND (event LIKE 'SOC%' OR event LIKE '跳变%')" else "")+" ORDER BY at DESC LIMIT 100 OFFSET ?",arrayOf(pack,(page.coerceIn(0,100000)*100).toString())).use{c->
            while(c.moveToNext())out+=BatteryLogPoint(c.getLong(0),c.getDouble(1),c.getDouble(2),c.getInt(3),c.getInt(4),c.getDouble(5),c.getInt(6),c.getInt(7),c.getInt(8),c.getString(9),c.getString(10),if(c.isNull(11))null else c.getDouble(11),c.getString(12))
        }
        return out
    }
    fun saveLog(context:Context,pack:String,log:AntLog,at:Long){
        val app=context.applicationContext
        worker.execute{
            runCatching{
                val d=db(app).writableDatabase
                val key=AntArchiveCodec.key(log)
                // Explicit existence check distinguishes a duplicate from a failed write.
                d.beginTransaction()
                try{
                    val exists=d.rawQuery("SELECT 1 FROM logs WHERE pack=? AND fingerprint=?",arrayOf(pack,key)).use{it.moveToFirst()}
                    if(!exists)d.insertOrThrow("logs",null,ContentValues().apply{
                        put("pack",pack);put("fingerprint",key);put("idx",log.index);put("event",log.event);put("runtime",log.runtimeSeconds);put("snapshot",AntArchiveCodec.encode(log.values));put("captured",at)
                    })
                    d.setTransactionSuccessful()
                }finally{d.endTransaction()}
            }.onSuccess{state.value=state.value.copy(revision=state.value.revision+1)}.onFailure{state.value=state.value.copy(error="日志保存失败，重新读取可重试")}
        }
    }
    fun saveCells(context:Context,pack:String,s:CellSnapshot){
        val app=context.applicationContext
        worker.execute{
            runCatching{
                val d=db(app).writableDatabase
                d.insertOrThrow("cells",null,ContentValues().apply{put("pack",pack);put("at",s.at);put("soc",s.soc);put("current",s.current);put("voltages",s.cells.joinToString(","))})
            }.onSuccess{state.value=state.value.copy(revision=state.value.revision+1)}.onFailure{state.value=state.value.copy(error=state.value.error?:"电芯历史写入失败")}
        }
    }
    // Call query methods off the UI thread. Keep per-pack archives separate.
    fun logs(context:Context,pack:String,page:Int):ArchivePage{
        val d=db(context).readableDatabase
        val out=mutableListOf<ArchivedLog>()
        val count=d.rawQuery("SELECT COUNT(*) FROM logs WHERE pack=?",arrayOf(pack)).use{it.moveToFirst();it.getInt(0)}
        d.rawQuery("SELECT idx,event,runtime,snapshot,captured FROM logs WHERE pack=? ORDER BY captured DESC,rowid DESC LIMIT 30 OFFSET ?",arrayOf(pack,(page.coerceIn(0,Int.MAX_VALUE/30)*30).toString())).use{c->
            while(c.moveToNext())out+=ArchivedLog(AntLog(c.getInt(0),c.getInt(1),c.getLong(2),AntArchiveCodec.decode(c.getString(3))),c.getLong(4))
        }
        return ArchivePage(out,count)
    }
    fun cells(context:Context,pack:String,now:Long):List<CellSnapshot>{
        val out=mutableListOf<CellSnapshot>()
        db(context).readableDatabase.rawQuery("SELECT at,soc,current,voltages FROM cells WHERE pack=? AND at BETWEEN ? AND ? ORDER BY at DESC LIMIT 11000",arrayOf(pack,(now-BatteryHealth.WINDOW_MS).toString(),now.toString())).use{c->
            while(c.moveToNext())out+=CellSnapshot(c.getLong(0),c.getInt(1),c.getDouble(2),c.getString(3).split(",").map{it.toInt()})
        }
        return out
    }
}

