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
    private fun db(context:Context):Db=synchronized(this){helper?:Db(context.applicationContext).also{helper=it}}
    private class Db(context:Context):SQLiteOpenHelper(context,"motodash_bms_archive.db",null,1){
        override fun onCreate(db:SQLiteDatabase){
            db.execSQL("CREATE TABLE logs(pack TEXT NOT NULL, fingerprint TEXT NOT NULL, idx INTEGER NOT NULL, event INTEGER NOT NULL, runtime INTEGER NOT NULL, snapshot TEXT NOT NULL, captured INTEGER NOT NULL, PRIMARY KEY(pack,fingerprint))")
            db.execSQL("CREATE INDEX logs_pack_captured ON logs(pack,captured DESC)")
            db.execSQL("CREATE TABLE cells(pack TEXT NOT NULL, at INTEGER NOT NULL, soc INTEGER NOT NULL, current REAL NOT NULL, voltages TEXT NOT NULL, PRIMARY KEY(pack,at))")
            db.execSQL("CREATE INDEX cells_pack_at ON cells(pack,at DESC)")
        }
        override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int){error("Missing archive migration")}
    }
    fun <T> backupAccess(context:Context,block:(SQLiteDatabase)->T):T = worker.submit(java.util.concurrent.Callable{block(db(context.applicationContext).writableDatabase)}).get()
    fun refreshAfterRestore(){state.value=state.value.copy(revision=state.value.revision+1)}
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
