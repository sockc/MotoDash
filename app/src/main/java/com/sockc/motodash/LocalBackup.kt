package com.sockc.motodash

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

data class BackupStatus(val busy:Boolean=false,val message:String="")
object LocalBackup{
    val state=MutableStateFlow(BackupStatus())
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private const val MAX_BYTES=32*1024*1024
    private data class Table(val name:String,val cols:List<String>,val types:String)
    private val sessions=Table("sessions","id pack kind start end seconds km discharge charge ah soc0 soc1 delta temp speed gps_missing discharge_ah covered_seconds moving_seconds paired_wh paired_ah estimated_seconds".split(" "),"SSSIIRRRRRIIIIRINNNQQN")
    private val points=Table("points","id second delta temp".split(" "),"SIII")
    private val logs=Table("logs","pack fingerprint idx event runtime snapshot captured".split(" "),"SSIIISI")
    private val cells=Table("cells","pack at soc current voltages".split(" "),"SIIRS")
    private val telemetry=Table("telemetry","pack at voltage current power soc remaining delta temp mos cells event speed source cum_in cum_out ah_change integrated_ah".split(" "),"SIRRIIRIIISSNSNNQQ")
    private val tables=listOf(sessions,points,logs,cells,telemetry)
    private fun stopped()=!MonitorService.data.value.active&&!VehicleProbeService.state.value.active
    @Synchronized fun start(context:Context,uri:Uri,importing:Boolean){
        if(state.value.busy)return
        if(!stopped()){state.value=BackupStatus(message="请先停止 BMS 与小牛监控");return}
        state.value=BackupStatus(true,if(importing)"正在校验并恢复…" else "正在备份…")
        val app=context.applicationContext
        scope.launch{
            val result=runCatching{if(importing)restore(app,uri) else export(app,uri)}
            state.value=BackupStatus(message=result.getOrElse{"操作未完整完成，请检查文件并重试；未删除现有记录"})
            if(importing){SessionStore.load(app);BmsArchiveStore.refreshAfterRestore()}
        }
    }
    private fun dump(db:SQLiteDatabase,table:Table):JSONArray{
        val out=JSONArray()
        db.rawQuery("SELECT "+table.cols.joinToString(",")+" FROM "+table.name,null).use{c->
            while(c.moveToNext()){
                require(out.length()<250000)
                val row=JSONArray()
                table.types.forEachIndexed{i,t->row.put(when(t){'S'->c.getString(i);'I'->c.getLong(i);'N','Q'->if(c.isNull(i))JSONObject.NULL else c.getDouble(i);else->c.getDouble(i)})}
                out.put(row)
            }
        }
        return out
    }
    private fun export(context:Context,uri:Uri):String{
        val root=JSONObject().put("format","MotoDashHistory").put("version",4).put("exported_at",System.currentTimeMillis())
        SessionStore.backupAccess(context){d->root.put("sessions",dump(d,sessions));root.put("points",dump(d,points))}
        BmsArchiveStore.backupAccess(context){d->root.put("logs",dump(d,logs));root.put("cells",dump(d,cells));root.put("telemetry",dump(d,telemetry))}
        val bytes=root.toString().toByteArray(Charsets.UTF_8);require(bytes.size<=MAX_BYTES)
        context.contentResolver.openOutputStream(uri,"wt")!!.use{it.write(bytes)}
        return "已备份全部 5 张历史表 · "+bytes.size+" 字节"
    }
    private fun read(context:Context,uri:Uri):JSONObject{
        val bytes=context.contentResolver.openInputStream(uri)!!.use{input->
            val out=ByteArrayOutputStream();val b=ByteArray(8192);var n=0
            while(input.read(b).also{n=it}!=-1){require(out.size()+n<=MAX_BYTES);out.write(b,0,n)}
            out.toByteArray()
        }
        return JSONObject(String(bytes,Charsets.UTF_8)).also{require(it.getString("format")=="MotoDashHistory"&&it.getInt("version") in 1..4)}
    }
    private val packPattern=Regex("[0-9a-f]{64}")
    private val idPattern=Regex("[0-9a-fA-F-]{36}")
    private fun values(t:Table,row:JSONArray,version:Int):ContentValues{
        val count=if(t==sessions)when(version){1->16;2->17;else->t.cols.size}else if(t==telemetry&&version<4)14 else t.cols.size
        require(row.length()==count)
        val v=ContentValues()
        t.types.forEachIndexed{i,type->
            val name=t.cols[i]
            val x=if(i>=count)JSONObject.NULL else row.get(i)
            when(type){
                'S'->{require(x is String&&x.length<=8192);v.put(name,x)}
                'I'->{require(x is Number&&x.toDouble().isFinite()&&x.toDouble()==x.toLong().toDouble());v.put(name,x.toLong())}
                'N','Q'->{if(x===JSONObject.NULL)v.putNull(name) else {require(x is Number&&x.toDouble().isFinite()&&(type=='Q'||x.toDouble()>=0));v.put(name,x.toDouble())}}
                else->{require(x is Number&&x.toDouble().isFinite());v.put(name,x.toDouble())}
            }
        }
        if("pack" in t.cols)require(packPattern.matches(v.getAsString("pack")))
        if("id" in t.cols)require(idPattern.matches(v.getAsString("id")))
        when(t){
            sessions->{
                require(v.getAsString("kind") in listOf("RIDE","CHARGE")&&v.getAsLong("start")>0&&v.getAsLong("end")>=v.getAsLong("start"))
                listOf("seconds","km","discharge","charge","ah","speed").forEach{require(v.getAsDouble(it)>=0)}
                require(v.getAsLong("soc0") in 0..100&&v.getAsLong("soc1") in 0..100&&v.getAsLong("gps_missing") in 0..1)
            }
            points->require(v.getAsLong("second")>=0&&v.getAsLong("delta") in 0..4500)
            logs->{
                val values=AntArchiveCodec.decode(v.getAsString("snapshot"))
                require(v.getAsLong("idx") in 1..65535&&v.getAsLong("event") in 0..255&&v.getAsLong("runtime") in 0..0xffffffffL&&v.getAsLong("captured")>0)
                require(values.size<=61&&values.all{it.code in 0..255&&it.raw in -32768..65535})
                require(v.getAsString("fingerprint")==AntArchiveCodec.key(AntLog(v.getAsInteger("idx"),v.getAsInteger("event"),v.getAsLong("runtime"),values)))
            }
            telemetry->{
                require(v.getAsLong("at")>0&&v.getAsLong("soc") in 0..100&&v.getAsDouble("voltage") in 1.0..200.0&&v.getAsDouble("remaining") in 0.0..1000.0)
                val vs=v.getAsString("cells").split(",").map{it.toInt()}
                require(vs.size in 2..32&&vs.all{it in 500..5000})
                require(v.getAsString("source") in listOf("","GPS","FUSED","VEHICLE")&&(v.getAsDouble("speed")?.let{it in 0.0..216.0}!=false))
            }
            cells->{
                val vs=v.getAsString("voltages").split(",").map{it.toInt()}
                require(v.getAsLong("at")>0&&v.getAsLong("soc") in 0..100&&kotlin.math.abs(v.getAsDouble("current"))<=2&&vs.size in 2..32&&vs.all{it in 500..5000})
            }
        }
        return v
    }
    private fun restore(context:Context,uri:Uri):String{
        val root=read(context,uri)
        val all=tables.associateWith{t->val a=if(t==telemetry&&root.getInt("version")<3)JSONArray() else root.getJSONArray(t.name);require(a.length()<=250000);List(a.length()){i->values(t,a.getJSONArray(i),root.getInt("version"))}}
        val ids=all.getValue(sessions).map{it.getAsString("id")}.toSet()
        require(ids.size==all.getValue(sessions).size&&all.getValue(points).all{it.getAsString("id") in ids})
        check(stopped())
        var imported=0;var skipped=0
        fun insert(d:SQLiteDatabase,t:Table,v:ContentValues):Boolean{
            val ok=d.insertWithOnConflict(t.name,null,v,SQLiteDatabase.CONFLICT_IGNORE)!=-1L
            if(ok)imported++ else skipped++
            return ok
        }
        SessionStore.backupAccess(context){d->
            d.beginTransaction()
            try{
                val newIds=mutableSetOf<String>()
                all.getValue(sessions).forEach{v->if(insert(d,sessions,v))newIds+=v.getAsString("id")}
                all.getValue(points).forEach{v->if(v.getAsString("id") in newIds)insert(d,points,v) else skipped++}
                d.setTransactionSuccessful()
            }finally{d.endTransaction()}
        }
        BmsArchiveStore.backupAccess(context){d->
            d.beginTransaction()
            try{listOf(logs,cells,telemetry).forEach{t->all.getValue(t).forEach{v->insert(d,t,v)}};d.setTransactionSuccessful()}finally{d.endTransaction()}
        }
        return "恢复完成 · 新增 $imported 行 · 跳过 $skipped 行（保留已有记录）"
    }
}

