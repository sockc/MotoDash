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
    // Accessed only on the existing archive worker. A failed batch may have
    // contained online data saved by another subsystem; never compensate it.
    private val failedCounterScopes=mutableSetOf<String>()
    private fun db(context:Context):Db=synchronized(this){helper?:Db(context.applicationContext).also{helper=it}}
    // Match the session-store RC9 downgrade barrier. The archive keeps its raw
    // schema; SQLiteOpenHelper advances user_version transactionally and refuses
    // any later attempt to open this file with an older schema helper.
    internal const val SCHEMA_VERSION=5
    internal class Db(context:Context,name:String="motodash_bms_archive.db"):SQLiteOpenHelper(context,name,null,SCHEMA_VERSION){
        override fun onCreate(db:SQLiteDatabase){
            db.execSQL("CREATE TABLE logs(pack TEXT NOT NULL, fingerprint TEXT NOT NULL, idx INTEGER NOT NULL, event INTEGER NOT NULL, runtime INTEGER NOT NULL, snapshot TEXT NOT NULL, captured INTEGER NOT NULL, PRIMARY KEY(pack,fingerprint))")
            db.execSQL("CREATE INDEX logs_pack_captured ON logs(pack,captured DESC)")
            db.execSQL("CREATE TABLE cells(pack TEXT NOT NULL, at INTEGER NOT NULL, soc INTEGER NOT NULL, current REAL NOT NULL, voltages TEXT NOT NULL, PRIMARY KEY(pack,at))")
            db.execSQL("CREATE INDEX cells_pack_at ON cells(pack,at DESC)")
            createTelemetry(db)
            CounterEnergyLedger.prepare(db)
        }
        private fun createTelemetry(db:SQLiteDatabase){
            db.execSQL("CREATE TABLE telemetry(pack TEXT NOT NULL,at INTEGER NOT NULL,voltage REAL NOT NULL,current REAL NOT NULL,power INTEGER NOT NULL,soc INTEGER NOT NULL,remaining REAL NOT NULL,delta INTEGER NOT NULL,temp INTEGER NOT NULL,mos INTEGER NOT NULL,cells TEXT NOT NULL,event TEXT NOT NULL,speed REAL,source TEXT NOT NULL,cum_in REAL,cum_out REAL,ah_change REAL,integrated_ah REAL,PRIMARY KEY(pack,at,event))")
            db.execSQL("CREATE INDEX telemetry_pack_at ON telemetry(pack,at DESC)")
        }
        override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int){
            check(oldVersion in 1 until SCHEMA_VERSION&&newVersion==SCHEMA_VERSION)
            // Old archive is transactionally cloned and verified BEFORE any
            // additive upgrade. SQLite rolls back on backup/DDL failure.
            CounterEnergyMigration.backup(db)
            if(oldVersion==1)createTelemetry(db) else if(oldVersion==2){
            db.execSQL("ALTER TABLE telemetry ADD COLUMN cum_in REAL")
            db.execSQL("ALTER TABLE telemetry ADD COLUMN cum_out REAL")
            db.execSQL("ALTER TABLE telemetry ADD COLUMN ah_change REAL")
            db.execSQL("ALTER TABLE telemetry ADD COLUMN integrated_ah REAL")
            }
            CounterEnergyLedger.prepare(db)
        }
    }
    fun <T> backupAccess(context:Context,block:(SQLiteDatabase)->T):T = worker.submit(java.util.concurrent.Callable{block(db(context.applicationContext).writableDatabase)}).get()
    fun refreshAfterRestore(){state.value=state.value.copy(revision=state.value.revision+1);CounterEnergyLedger.revision.value++}
    /** Process admitted physical frames in bounded batches on the existing
     * archive worker; this is not another sampler, service, or timer. */
    internal fun saveCounterEnergy(c:Context,frames:List<CounterEnergyFrame>,closePack:String?=null,process:String?=null,invalid:Boolean=false){
        if(frames.isEmpty()&&closePack==null)return
        val app=c.applicationContext
        worker.execute{
            val key=frames.firstOrNull()?.pack?:closePack?:return@execute
            runCatching{
                val d=db(app).writableDatabase
                d.beginTransaction()
                try{
                    val result=CounterEnergyLedger.recordBatch(d,frames,closePack,process,invalid,key in failedCounterScopes)
                    d.setTransactionSuccessful();result
                }finally{d.endTransaction()}
            }.onSuccess{rows->
                failedCounterScopes.remove(key)
                CounterEnergyLedger.revision.value++
                // Notifications are post-commit and idempotent by immutable
                // event ID, never a second accounting write.
                rows.filterNot{it.compensated&&it.coveredChargeAh>0&&(it.inputAh?:0.0)+(it.outputAh?:0.0)<.001}.forEach{r->runCatching{NoticeCenter.recordCounterCompensation(app,r.pack,r.start,r.end,r.id,r.kind.name,r.inputAh,r.outputAh,r.sessionId)}}
            }.onFailure{failedCounterScopes+=key;state.value=state.value.copy(error="计数能量核对未保存；后续保持证据待核对")}
        }
    }
    internal fun noteCounterChargeCoverage(c:Context,pack:String,cover:CounterEnergyChargeCover,process:String){
        val app=c.applicationContext
        worker.execute{
            runCatching{
                val d=db(app).writableDatabase
                d.beginTransaction()
                try{CounterEnergyLedger.noteChargeCoverage(d,pack,cover,process);d.setTransactionSuccessful()}finally{d.endTransaction()}
            }.onFailure{failedCounterScopes+=pack;state.value=state.value.copy(error="充电会话计数重叠待核对")}
        }
    }
    fun saveTelemetry(context:Context,pack:String,points:List<BatteryLogPoint>,deliverNotices:Boolean=false)=
        saveTelemetry(context,pack,points,deliverNotices,CounterGapContext())
    internal fun saveTelemetry(context:Context,pack:String,points:List<BatteryLogPoint>,deliverNotices:Boolean,gapContext:CounterGapContext){
        if(points.isEmpty())return
        val app=context.applicationContext
        worker.execute{
            runCatching{
                val d=db(app).writableDatabase
                var extraNotice:CounterGapDecision?=null
                var exactGapBaseline:BatteryLogPoint?=null
                var clockBoundary:BatteryLogPoint?=null
                d.beginTransaction()
                try{
                    val first=points.firstOrNull{it.event=="连接/恢复"}
                    val gap=first?.let{p->
                        // A replay of an already recorded reconnect must not generate a new
                        // classification (or another notice) as session context changes.
                        val known=d.rawQuery("SELECT 1 FROM telemetry WHERE pack=? AND at=? AND event='连接/恢复' LIMIT 1",arrayOf(pack,p.at.toString())).use{it.moveToFirst()}
                        if(known)return@let null
                        val current=CounterGapClassifier.endpoint(points.filter{it.at==p.at})?:return@let null
                        val prior=mutableListOf<BatteryLogPoint>()
                        val physicalFilter="NOT (event='自定义低续航提醒' AND ah_change IS NULL AND integrated_ah IS NULL AND speed IS NULL AND source='')"
                        d.rawQuery("SELECT "+telemetryColumns+" FROM telemetry WHERE pack=? AND at=(SELECT MAX(at) FROM telemetry WHERE pack=? AND at<? AND "+physicalFilter+")",
                            arrayOf(pack,pack,p.at.toString())).use{c->while(c.moveToNext())prior+=readPoint(c)}
                        val archived=CounterGapClassifier.endpoint(prior)
                        val exact=CounterGapClassifier.physicalBaseline(pack,current,gapContext)
                        val archiveAt=prior.firstOrNull()?.at
                        val priorPoint=when{
                            exact==null->archived
                            archiveAt==null||archiveAt<exact.at->exact
                            archiveAt==exact.at&&archived!=null->PhysicalSample.merge(exact,archived)
                            else->null // conflicting timestamp or archive ahead of live baseline
                        }
                        if(exact!=null&&priorPoint!=null)exactGapBaseline=gapContext.baseline?.copy(point=priorPoint)?.archivePoint()
                        // Fail closed at restart, device/clock changes, or inconsistent raw samples.
                        // Preserve the reconnect reading without treating an archive-to-live wall
                        // interval as verified counter accounting.
                        if(gapContext.requirePhysicalClock&&(exact==null||priorPoint==null)&&
                            (archiveAt!=null||gapContext.reason!=BatteryLogRecoveryReason.INITIAL)){
                            clockBoundary=current.copy(event=CounterGapClassifier.CLOCK_BREAK_EVENT)
                        }
                        CounterGapClassifier.classify(pack,priorPoint,current,gapContext)
                    }
                    extraNotice=gap
                    val evidence=points+listOfNotNull(gap?.point,clockBoundary)
                    (listOfNotNull(exactGapBaseline)+evidence).forEach{p->d.insertWithOnConflict("telemetry",null,ContentValues().apply{
                        put("pack",pack);put("at",p.at);put("voltage",p.voltage);put("current",p.current);put("power",p.power);put("soc",p.soc)
                        put("remaining",p.remaining);put("delta",p.delta);put("temp",p.temp);put("mos",p.mos);put("cells",p.cells);put("event",p.event);put("speed",p.speed);put("source",p.source);put("cum_in",p.cumIn);put("cum_out",p.cumOut);put("ah_change",p.ahChange);put("integrated_ah",p.integratedAh)
                    },SQLiteDatabase.CONFLICT_IGNORE)}
                    if(AssetCaptureRuntime.ENABLED)AssetCounterIndex.ingest(d,pack,evidence)
                    // Keep event evidence indefinitely; regular detail rolls for 30 days.
                    if(points.last().at-lastPrune>=3600000L){
                        d.delete("telemetry","at<? AND event=''",arrayOf((points.last().at-30*86400000L).toString()));lastPrune=points.last().at
                    }
                    d.setTransactionSuccessful()
                }finally{d.endTransaction()}
                if(deliverNotices)runCatching{NoticeCenter.raw(app,pack,points+listOfNotNull(extraNotice?.point),extraNotice?.chargeSessionId,suppressCounterGap=gapContext.counterLedgerOwnsNotice)}
            }.onFailure{state.value=state.value.copy(error="电池采样日志写入失败")}
        }
    }
    private val telemetryColumns="at,voltage,current,power,soc,remaining,delta,temp,mos,cells,event,speed,source,cum_in,cum_out,ah_change,integrated_ah"
    private fun readPoint(c:android.database.Cursor)=BatteryLogPoint(c.getLong(0),c.getDouble(1),c.getDouble(2),c.getInt(3),c.getInt(4),c.getDouble(5),c.getInt(6),c.getInt(7),c.getInt(8),c.getString(9),c.getString(10),if(c.isNull(11))null else c.getDouble(11),c.getString(12),if(c.isNull(13))null else c.getDouble(13),if(c.isNull(14))null else c.getDouble(14),if(c.isNull(15))null else c.getDouble(15),if(c.isNull(16))null else c.getDouble(16))
    private fun telemetryWhere(events:Boolean,alarms:Boolean)=if(alarms)" AND event LIKE 'BMS %'" else if(events)" AND (event LIKE 'SOC%' OR event LIKE 'Ah%' OR event LIKE '跳变%')" else ""
    fun telemetry(context:Context,pack:String,page:Int,events:Boolean,alarms:Boolean=false,window:HistoryWindow?=null):List<BatteryLogPoint>{
        val out=mutableListOf<BatteryLogPoint>()
        val bounds=window?:HistoryWindow(0,Long.MAX_VALUE)
        db(context).readableDatabase.rawQuery("SELECT "+telemetryColumns+" FROM telemetry WHERE pack=? AND at BETWEEN ? AND ?"+telemetryWhere(events,alarms)+" ORDER BY at DESC,event ASC LIMIT 100 OFFSET ?",arrayOf(pack,bounds.from.toString(),bounds.to.toString(),(page.coerceIn(0,100000)*100).toString())).use{c->
            while(c.moveToNext())out+=readPoint(c)
        }
        return out
    }
    /** Read-only bounded home query. No extra sampling, persistence, or event detection. */
    internal fun recentHomeEvents(context:Context,pack:String,window:HistoryWindow):List<BatteryLogPoint>{
        val out=mutableListOf<BatteryLogPoint>()
        db(context).readableDatabase.rawQuery("SELECT "+telemetryColumns+" FROM telemetry WHERE pack=? AND at BETWEEN ? AND ? AND (event LIKE 'BMS %' OR event LIKE 'SOC%' OR event LIKE 'Ah%') AND event NOT LIKE 'BMS 离线%' AND event NOT LIKE 'BMS 累计%' ORDER BY at DESC,event ASC LIMIT 80",arrayOf(pack,window.from.toString(),window.to.toString())).use{c->while(c.moveToNext())out+=readPoint(c)}
        return out
    }
    fun visitTelemetry(context:Context,pack:String,window:HistoryWindow,events:Boolean=false,eventOnly:Boolean=false,visit:(BatteryLogPoint)->Unit){
        val filter=if(eventOnly)" AND event != '' AND event != '跳变前' AND event != '跳变后' AND event NOT LIKE '计数补偿前%'" else telemetryWhere(events,false)
        db(context).readableDatabase.rawQuery("SELECT "+telemetryColumns+" FROM telemetry WHERE pack=? AND at BETWEEN ? AND ?"+filter+" ORDER BY at ASC,CASE WHEN event='连接/恢复' THEN 0 ELSE 1 END,event ASC",arrayOf(pack,window.from.toString(),window.to.toString())).use{c->while(c.moveToNext())visit(readPoint(c))}
    }
    internal fun visitCanonicalTelemetry(context:Context,pack:String,window:HistoryWindow,visit:(CanonicalLogSample)->Unit){
        val stream=CanonicalLogStream(visit)
        visitTelemetry(context,pack,window){stream.accept(it)}
        stream.finish()
    }
    internal fun logEvidence(context:Context,pack:String,window:LogInterval,gaps:List<LogInterval> = emptyList()):LogAudit{
        val builder=LogEvidenceBuilder(window,gaps)
        visitTelemetry(context,pack,HistoryWindow(window.start,window.end)){builder.accept(it)}
        return builder.result()
    }
    internal fun anomalies(context:Context,pack:String,window:HistoryWindow,sessionRows:List<SessionRecord>?=null,finalizedSessionId:String?=null,includeLive:Boolean=true):List<BatteryAnomaly>{
        val sessions=sessionRows?:runCatching{SessionStore.all(context)}.getOrDefault(SessionStore.state.value.rows)
        val current=MonitorService.data.value
        val relations=((if(includeLive)listOfNotNull(current.tripLive,current.session).filter{it.id!=finalizedSessionId}else emptyList())+sessions).filter{it.pack==pack}
        val index=CorrectionContextIndex(relations)
        val expanded=correctionWindow(context,pack,window)
        val builder=BatteryAnomalyBuilder(expanded,index::context)
        visitTelemetry(context,pack,HistoryWindow((expanded.from-2500L).coerceAtLeast(0L),expanded.to)){builder.accept(it)}
        return builder.result().filter{a->
            if(a.jumps.isNotEmpty())a.jumps.any{it.after.at in window.from..window.to} else a.point.at in window.from..window.to
        }.map{it.copy(selection=window)}
    }
    /** Expand to the observed potential jump-chain boundaries, then group once.
     * The surrounding events establish identity only; selected steps control period totals. */
    private fun correctionWindow(context:Context,pack:String,window:HistoryWindow):HistoryWindow{
        val d=db(context).readableDatabase
        val span=CapacityCorrection.GROUP_SPAN+2500L
        val gap=CapacityCorrection.GROUP_GAP
        fun plus(a:Long,b:Long)=if(a>Long.MAX_VALUE-b)Long.MAX_VALUE else a+b
        fun edge(from:Long,to:Long,first:Boolean):Long?{
            if(to<from)return null
            val order=if(first)"ASC" else "DESC"
            return d.rawQuery("SELECT at FROM telemetry WHERE pack=? AND at BETWEEN ? AND ? AND event IN ('SOC/Ah 跳变','SOC 跳变','Ah 异常') ORDER BY at "+order+" LIMIT 1",arrayOf(pack,from.toString(),to.toString())).use{c->if(c.moveToFirst())c.getLong(0)else null}
        }
        var lo=(window.from-span).coerceAtLeast(0L)
        var hi=plus(window.to,span)
        while(lo>0L){
            val first=edge(lo,plus(lo,gap),true)?:break
            if(edge((first-gap).coerceAtLeast(0L),lo-1,false)==null)break
            lo=(lo-span).coerceAtLeast(0L)
        }
        while(hi<Long.MAX_VALUE){
            val last=edge((hi-gap).coerceAtLeast(0L),hi,false)?:break
            if(edge(hi+1,plus(last,gap),true)==null)break
            hi=plus(hi,span)
        }
        return HistoryWindow(lo,hi)
    }
    fun chargePauseEvidence(context:Context,pack:String,parts:List<SessionRecord>):PauseResult{
        val gaps=parts.sortedBy{it.start}.zipWithNext().mapNotNull{(a,b)->(a.end to b.start).takeIf{b.start>a.end}}
        var pause=0.0;var observed=0.0
        for(gap in gaps){
            val builder=ChargePauseEvidence(listOf(gap))
            visitTelemetry(context,pack,HistoryWindow(gap.first,gap.second)){builder.accept(it)}
            val result=builder.result();pause+=result.pauseSeconds;observed+=result.observedGapSeconds
        }
        return PauseResult(pause,observed)
    }
    fun traces(context:Context,pack:String,window:HistoryWindow,metrics:List<BatteryHistoryMetric>):BatteryTraceResult{
        val builder=BatteryTraceBuilder(window,metrics)
        visitCanonicalTelemetry(context,pack,window){builder.accept(it.point,it.breakBefore)}
        return builder.result()
    }
    internal fun eventEvidence(context:Context,pack:String,focus:EventFocus,window:HistoryWindow):EventEvidence{
        val builder=EventEvidenceBuilder(focus.at)
        visitCanonicalTelemetry(context,pack,window){builder.accept(it)}
        return builder.result()
    }
    fun exportTelemetry(context:Context,pack:String,window:HistoryWindow,events:Boolean,writer:java.io.Writer){
        writer.appendLine("time_iso,time_ms,V,A,W,SOC,Ah,delta_mV,temp_C,MOS_C,speed_kmh,source,event,cells_mV,cumulative_charge_Ah,cumulative_discharge_Ah,remaining_change_Ah,integrated_change_Ah")
        visitTelemetry(context,pack,window,events){r->
            writer.appendLine(listOf(java.time.Instant.ofEpochMilli(r.at),r.at,r.voltage,r.current,r.power,r.soc,r.remaining,r.delta,r.temp.knownBmsTemperature(),r.mos.knownBmsTemperature(),r.speed,r.source,r.event,r.cells,r.cumIn,r.cumOut,r.ahChange,r.integratedAh).joinToString(","){csvCell(it)})
        }
    }
    fun capacityAnomalies(context:Context,pack:String,records:List<SessionRecord>):Set<String>{
        val d=db(context).readableDatabase
        return records.filter{r->r.pack==pack&&d.rawQuery("SELECT 1 FROM telemetry WHERE pack=? AND at BETWEEN ? AND ? AND (event LIKE 'SOC%' OR event LIKE 'Ah%') LIMIT 1",arrayOf(pack,r.start.toString(),r.end.toString())).use{it.moveToFirst()}}.map{it.id}.toSet()
    }
    fun chargeCounterCheck(context:Context,r:SessionRecord):Double?{
        val d=db(context).readableDatabase
        fun nearest(at:Long):Pair<Double,Long>?=d.rawQuery("SELECT t.cum_in,t.at FROM telemetry t WHERE t.pack=? AND t.cum_in IS NOT NULL AND t.at BETWEEN ? AND ? AND NOT EXISTS (SELECT 1 FROM telemetry c WHERE c.pack=t.pack AND c.at=t.at AND c.event LIKE '采样冲突%') ORDER BY ABS(t.at-?) LIMIT 1",arrayOf(r.pack,(at-5000).toString(),(at+5000).toString(),at.toString())).use{c->if(c.moveToFirst())c.getDouble(0) to c.getLong(1) else null}
        val a=nearest(r.start)?:return null;val b=nearest(r.end)?:return null
        if(b.second<=a.second)return null
        val reset=d.rawQuery("SELECT 1 FROM telemetry WHERE pack=? AND at BETWEEN ? AND ? AND (event LIKE 'BMS 累计计数器重置%' OR event LIKE '采样冲突%' OR event='采样基准变化 · 不跨段核算') LIMIT 1",arrayOf(r.pack,a.second.toString(),b.second.toString())).use{it.moveToFirst()}
        return if(reset)null else AdvancedMeasure.delta(a.first,b.first)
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
    private fun logFilter(pack:String,index:Int?,event:Int?,window:HistoryWindow?):Pair<String,Array<String>>{
        val where=StringBuilder("pack=?");val args=mutableListOf(pack)
        if(index!=null){where.append(" AND idx=?");args+=index.toString()}
        if(event!=null){where.append(" AND event=?");args+=event.toString()}
        if(window!=null){where.append(" AND captured BETWEEN ? AND ?");args+=window.from.toString();args+=window.to.toString()}
        return where.toString() to args.toTypedArray()
    }
    private fun readLog(c:android.database.Cursor)=ArchivedLog(AntLog(c.getInt(0),c.getInt(1),c.getLong(2),AntArchiveCodec.decode(c.getString(3))),c.getLong(4))
    fun logs(context:Context,pack:String,page:Int,index:Int?=null,event:Int?=null,window:HistoryWindow?=null):ArchivePage{
        val d=db(context).readableDatabase
        val out=mutableListOf<ArchivedLog>()
        val (where,args)=logFilter(pack,index,event,window)
        val count=d.rawQuery("SELECT COUNT(*) FROM logs WHERE "+where,args).use{it.moveToFirst();it.getInt(0)}
        d.rawQuery("SELECT idx,event,runtime,snapshot,captured FROM logs WHERE "+where+" ORDER BY captured DESC,rowid DESC LIMIT 30 OFFSET ?",args+(page.coerceIn(0,Int.MAX_VALUE/30)*30).toString()).use{c->while(c.moveToNext())out+=readLog(c)}
        return ArchivePage(out,count)
    }
    fun latestLogTime(context:Context,pack:String):Long?=db(context).readableDatabase.rawQuery("SELECT MAX(captured) FROM logs WHERE pack=?",arrayOf(pack)).use{if(it.moveToFirst()&&!it.isNull(0))it.getLong(0) else null}
    fun exportLogs(context:Context,pack:String,index:Int?,event:Int?,window:HistoryWindow?,writer:java.io.Writer){
        val (where,args)=logFilter(pack,index,event,window)
        writer.appendLine("sync_iso,index,event,runtime_seconds,title,raw_values")
        db(context).readableDatabase.rawQuery("SELECT idx,event,runtime,snapshot,captured FROM logs WHERE "+where+" ORDER BY captured DESC,rowid DESC",args).use{c->while(c.moveToNext()){
            val r=readLog(c);writer.appendLine(listOf(java.time.Instant.ofEpochMilli(r.capturedAt),r.log.index,r.log.event,r.log.runtimeSeconds,r.log.title,AntArchiveCodec.encode(r.log.values)).joinToString(","){csvCell(it)})
        }}
    }
    fun cellWindow(context:Context,pack:String,window:HistoryWindow):CellWindowResult{
        val out=mutableListOf<CellSnapshot>()
        db(context).readableDatabase.rawQuery("SELECT at,soc,current,voltages FROM cells WHERE pack=? AND at BETWEEN ? AND ? ORDER BY at DESC LIMIT 20001",arrayOf(pack,window.from.toString(),(window.to-1).toString())).use{c->
            while(c.moveToNext())out+=CellSnapshot(c.getLong(0),c.getInt(1),c.getDouble(2),c.getString(3).split(",").map{it.toInt()})
        }
        return CellWindowResult(out.take(20000),out.size>20000)
    }
    fun cells(context:Context,pack:String,now:Long):List<CellSnapshot>{
        val out=mutableListOf<CellSnapshot>()
        db(context).readableDatabase.rawQuery("SELECT at,soc,current,voltages FROM cells WHERE pack=? AND at BETWEEN ? AND ? ORDER BY at DESC LIMIT 11000",arrayOf(pack,(now-BatteryHealth.WINDOW_MS).toString(),now.toString())).use{c->
            while(c.moveToNext())out+=CellSnapshot(c.getLong(0),c.getInt(1),c.getDouble(2),c.getString(3).split(",").map{it.toInt()})
        }
        return out
    }
}


