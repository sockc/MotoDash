package com.sockc.motodash

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase

/** Compact counter evidence index in the original BMS archive, not another energy
 * accumulator. Retains only counter observations and reset/conflict evidence so
 * pruning ordinary raw telemetry does not erase the observed counter periods. */
internal data class CounterObservation(
    val pack:String,val at:Long,val input:Double?,val output:Double?,
    val reset:Boolean=false,val conflict:Boolean=false
){
    val valid get()=!conflict&&input?.let{it.isFinite()&&it>=0}==true&&output?.let{it.isFinite()&&it>=0}==true
    fun merge(other:CounterObservation):CounterObservation{
        require(pack==other.pack&&at==other.at)
        fun differs(a:Double?,b:Double?)=a!=null&&b!=null&&a!=b
        return copy(input=input?:other.input,output=output?:other.output,reset=reset||other.reset,
            conflict=conflict||other.conflict||differs(input,other.input)||differs(output,other.output))
    }
    companion object{
        fun from(pack:String,p:BatteryLogPoint)=CounterObservation(pack,p.at,
            p.cumIn?.takeIf{it.isFinite()&&it>=0},p.cumOut?.takeIf{it.isFinite()&&it>=0},
            p.event.startsWith("BMS 累计计数器重置"))
    }
}
internal object AssetCounterIndex{
    fun prepare(db:SQLiteDatabase){
        db.execSQL("""CREATE TABLE IF NOT EXISTS asset_counter_samples(
            pack TEXT NOT NULL CHECK(length(pack)=64),at INTEGER NOT NULL CHECK(at>0),
            input REAL,output REAL,reset_flag INTEGER NOT NULL CHECK(reset_flag IN (0,1)),
            conflict_flag INTEGER NOT NULL CHECK(conflict_flag IN (0,1)),PRIMARY KEY(pack,at))""")
    }
    private fun read(q:android.database.Cursor)=CounterObservation(q.getString(0),q.getLong(1),
        if(q.isNull(2))null else q.getDouble(2),if(q.isNull(3))null else q.getDouble(3),q.getInt(4)!=0,q.getInt(5)!=0)
    fun ingest(db:SQLiteDatabase,pack:String,points:List<BatteryLogPoint>){
        check(db.inTransaction())
        require(AssetRules.validPack(pack))
        prepare(db)
        // Pre/post evidence may re-deliver the same acquisition timestamp. Keep
        // one immutable counter observation key, enrich only missing counters,
        // and retain a conflict flag instead of picking whichever copy arrived last.
        points.filterNot(PhysicalSample::legacyReferenceOnly).filter{it.at>0}.groupBy{it.at}.values.forEach{bucket->
            val incoming=bucket.map{CounterObservation.from(pack,it)}.reduce(CounterObservation::merge)
            var mergedPoint:BatteryLogPoint?=bucket.first()
            bucket.drop(1).forEach{p->mergedPoint=mergedPoint?.let{PhysicalSample.merge(it,p)}}
            val current=incoming.copy(conflict=incoming.conflict||mergedPoint==null)
            val old=db.rawQuery("SELECT pack,at,input,output,reset_flag,conflict_flag FROM asset_counter_samples WHERE pack=? AND at=?",arrayOf(pack,current.at.toString())).use{if(it.moveToFirst())read(it)else null}
            val merged=old?.merge(current)?:current
            if(merged==old)return@forEach
            val values=ContentValues().apply{
                put("pack",pack);put("at",merged.at);put("input",merged.input);put("output",merged.output)
                put("reset_flag",if(merged.reset)1 else 0);put("conflict_flag",if(merged.conflict)1 else 0)
            }
            if(old==null)db.insertOrThrow("asset_counter_samples",null,values)
            else check(db.update("asset_counter_samples",values,"pack=? AND at=?",arrayOf(pack,merged.at.toString()))==1)
        }
    }
    fun visitOrdered(db:SQLiteDatabase,keys:Set<String>,visit:(CounterObservation)->Unit){
        if(keys.isEmpty()||!AssetHistoryIndex.exists(db,"asset_counter_samples"))return
        val bounded=keys.size<=500
        val where=if(bounded)" WHERE pack IN ("+keys.joinToString(","){"?"}+")" else ""
        db.rawQuery("SELECT pack,at,input,output,reset_flag,conflict_flag FROM asset_counter_samples"+where+" ORDER BY at,pack",if(bounded)keys.toTypedArray()else null).use{q->while(q.moveToNext()){val p=read(q);if(p.pack in keys)visit(p)}}
    }
    fun visit(db:SQLiteDatabase,pack:String,visit:(CounterObservation)->Unit){
        if(!AssetHistoryIndex.exists(db,"asset_counter_samples"))return
        db.rawQuery("SELECT pack,at,input,output,reset_flag,conflict_flag FROM asset_counter_samples WHERE pack=? ORDER BY at",arrayOf(pack)).use{q->while(q.moveToNext())visit(read(q))}
    }
}
internal enum class CounterBoundary{NEW_SOURCE,RESET_OR_ROLLBACK,CONFLICT_OR_MISSING,IMPLAUSIBLE_DELTA}
internal data class CounterPeriod(
    val pack:String,val battery:AssetId,val device:AssetId,val binding:AssetId?,
    val start:Long,val end:Long,val baseIn:Double,val baseOut:Double,
    val lastIn:Double,val lastOut:Double,val inputAh:Double,val outputAh:Double,val reason:CounterBoundary
)
internal data class AssetCounterSummary(val periods:List<CounterPeriod>,val unknown:Int){
    // Reported counter evidence only. No addition to session Ah/Wh, charging
    // amounts, actual energy, range training or calibration estimates.
    val reportedInAh get()=periods.sumOf{it.inputAh}
    val reportedOutAh get()=periods.sumOf{it.outputAh}
}
internal data class CounterHistoryWindow(val pack:String,val battery:AssetId,val device:AssetId,val binding:AssetId?,val containsAt:(Long)->Boolean){
    companion object{
        fun scoped(w:ScopeWindow)=CounterHistoryWindow(w.scope.storageKey,requireNotNull(w.scope.battery),requireNotNull(w.scope.device),requireNotNull(w.scope.binding),w::contains)
        fun legacy(w:LegacyHistoryOwner)=CounterHistoryWindow(w.pack,w.battery,w.device,null,w::contains)
    }
}
internal class CounterPeriodBuilder(private val window:CounterHistoryWindow){
    constructor(window:ScopeWindow):this(CounterHistoryWindow.scoped(window))
    private val periods=mutableListOf<CounterPeriod>()
    private var current:CounterPeriod?=null
    private var previous:CounterObservation?=null
    private var nextReason=CounterBoundary.NEW_SOURCE
    private var unknown=0
    private var last=Long.MIN_VALUE
    private fun finish(){current?.let{periods+=it};current=null;previous=null}
    private fun breakBefore(reason:CounterBoundary){finish();nextReason=reason;unknown++}
    fun accept(p:CounterObservation){
        if(p.pack!=window.pack||!window.containsAt(p.at))return
        require(p.at>last){"Counter observations must be canonical and ordered"};last=p.at
        if(!p.valid){breakBefore(CounterBoundary.CONFLICT_OR_MISSING);return}
        val i=p.input!!;val o=p.output!!
        val old=previous
        if(old!=null){
            if(p.reset||i<old.input!!||o<old.output!!)breakBefore(CounterBoundary.RESET_OR_ROLLBACK)
            else{
                val delta=CounterReconciliation.between(old.at,p.at,old.input,old.output,i,o)
                if(delta==null)breakBefore(CounterBoundary.IMPLAUSIBLE_DELTA)
                else{
                    val c=checkNotNull(current)
                    current=c.copy(end=p.at,lastIn=i,lastOut=o,inputAh=c.inputAh+delta.input,outputAh=c.outputAh+delta.output)
                    previous=p;return
                }
            }
        }else if(p.reset&&nextReason==CounterBoundary.NEW_SOURCE)nextReason=CounterBoundary.RESET_OR_ROLLBACK
        current=CounterPeriod(p.pack,window.battery,window.device,window.binding,p.at,p.at,i,o,i,o,0.0,0.0,nextReason)
        previous=p
    }
    fun result():AssetCounterSummary{finish();return AssetCounterSummary(periods.toList(),unknown)}
}
/** One chronology per physical battery. Reappearing scope after another
 * partition is a fresh baseline, otherwise its counter delta would include
 * the intervals already counted by the intervening partition. */
internal class AssetCounterProjection(scoped:Map<String,ScopeWindow>,legacy:Map<String,LegacyHistoryOwner> = emptyMap()){
    private val windows=scoped.mapValues{CounterHistoryWindow.scoped(it.value)}+legacy.mapValues{CounterHistoryWindow.legacy(it.value)}
    private val periods=mutableListOf<CounterPeriod>()
    private var builder:CounterPeriodBuilder?=null
    private var pack:String?=null
    private var unknown=0
    private val bucket=mutableListOf<CounterObservation>()
    private fun finish(){
        builder?.result()?.let{r->periods+=r.periods;unknown+=r.unknown}
        builder=null;pack=null
    }
    private fun flush(){
        if(bucket.isEmpty())return
        val current=bucket.singleOrNull()
        if(current==null){finish();unknown++}
        else if(windows[current.pack]?.containsAt?.invoke(current.at)==true){
            if(pack!=current.pack){finish();pack=current.pack;builder=CounterPeriodBuilder(windows.getValue(current.pack))}
            builder?.accept(current)
        }else{finish();unknown++}
        bucket.clear()
    }
    fun accept(p:CounterObservation){
        if(p.pack !in windows)return
        if(bucket.isNotEmpty()&&bucket.first().at!=p.at){require(p.at>bucket.first().at);flush()}
        bucket+=p
    }
    fun result():AssetCounterSummary{flush();finish();return AssetCounterSummary(periods.toList(),unknown)}
}
internal object AssetCounterHistory{
    fun read(c:android.content.Context,index:AssetHistoryIndex,battery:AssetId):AssetCounterSummary{
        val windows=index.scopes.filterValues{it.scope.battery==battery}
        return BmsArchiveStore.backupAccess(c){db->
            val legacy=index.legacy.filterValues{it.battery==battery}
            val p=AssetCounterProjection(windows,legacy)
            AssetCounterIndex.visitOrdered(db,windows.keys+legacy.keys,p::accept)
            p.result()
        }
    }
}
