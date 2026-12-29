package com.sockc.motodash

/** Two labels may describe one physical sample. Missing optional evidence can be filled by
 * an identical measurement, but conflicting observed numbers are never reconciled. */
internal object PhysicalSample {
    const val CONFLICT_PREFIX="采样冲突"
    fun conflict(p:BatteryLogPoint)=p.event.startsWith(CONFLICT_PREFIX)
    fun legacyReferenceOnly(p:BatteryLogPoint)=p.event=="自定义低续航提醒"&&p.ahChange==null&&p.integratedAh==null&&p.speed==null&&p.source.isBlank()
    private fun core(p:BatteryLogPoint)=p.copy(event="",speed=null,source="",cumIn=null,cumOut=null,ahChange=null,integratedAh=null)
    fun merge(a:BatteryLogPoint,b:BatteryLogPoint):BatteryLogPoint?{
        if(core(a)!=core(b))return null
        fun conflict(x:Double?,y:Double?)=x!=null&&y!=null&&x!=y
        if(conflict(a.speed,b.speed)||conflict(a.cumIn,b.cumIn)||conflict(a.cumOut,b.cumOut)||conflict(a.ahChange,b.ahChange)||conflict(a.integratedAh,b.integratedAh))return null
        if(a.source.isNotBlank()&&b.source.isNotBlank()&&a.source!=b.source)return null
        return a.copy(speed=a.speed?:b.speed,source=a.source.ifBlank{b.source},cumIn=a.cumIn?:b.cumIn,cumOut=a.cumOut?:b.cumOut,
            ahChange=a.ahChange?:b.ahChange,integratedAh=a.integratedAh?:b.integratedAh)
    }
}

/** Read-only archival evidence. A timestamp bucket represents one physical reading,
 * not one reading per event label. Conflicting copies are rejected, never averaged. */
internal data class CanonicalLogSample(val point:BatteryLogPoint,val breakBefore:Boolean,val counterBreak:Boolean)
internal class CanonicalLogStream(private val emit:(CanonicalLogSample)->Unit){
    private var point:BatteryLogPoint?=null
    private var conflict=false
    private var reconnect=false
    private var reset=false
    private var pendingBreak=false
    private var lastAt=Long.MIN_VALUE
    var duplicates=0;private set
    var conflicts=0;private set
    fun accept(p:BatteryLogPoint){
        // RC5 stored a low-range notification at UI/tick wall time, not proven acquisition time.
        // Keep that original row for the event inspector, but never integrate it as a second sample.
        if(PhysicalSample.legacyReferenceOnly(p))return
        if(p.at<lastAt){pendingBreak=true;return}
        if(point?.at!=p.at)flush()
        if(point==null){point=p;lastAt=p.at}
        else {
            duplicates++
            val merged=PhysicalSample.merge(point!!,p)
            if(merged==null)conflict=true else point=merged
        }
        conflict=conflict||PhysicalSample.conflict(p)
        reconnect=reconnect||p.event=="连接/恢复"
        reset=reset||p.event.startsWith("BMS 累计计数器重置")||CounterGapClassifier.clockBreak(p.event)
    }
    fun finish(){flush()}
    private fun flush(){
        val p=point?:return
        if(conflict){conflicts++;pendingBreak=true}
        else{
            val hard=pendingBreak||reset
            emit(CanonicalLogSample(p.copy(event=if(reconnect)"连接/恢复" else p.event),hard||reconnect,hard))
            pendingBreak=false
        }
        point=null;conflict=false;reconnect=false;reset=false
    }
}
internal data class LogInterval(val start:Long,val end:Long){
    init { require(start>=0&&end>start) }
    val seconds get()=(end-start)/1000.0
    fun contains(a:Long,b:Long)=a>=start&&b<=end&&b>a
    fun overlaps(a:Long,b:Long)=a<end&&b>start
}
internal data class LogAmounts(
    val dense:Measure=Measure(),val sparse:Measure=Measure(),
    val counterIn:Double?=null,val counterOut:Double?=null,val counterSeconds:Double=0.0,
    val gapCounterIn:Double?=null,val gapCounterOut:Double?=null,val gapCounterSeconds:Double=0.0,
    val pairedKm:Double=0.0,val pairedWh:Double=0.0,val pairedSeconds:Double=0.0,
    val intervals:Int=0
){
    val pairedWhKm get()=if(pairedKm>=0.2&&pairedWh>0)(pairedWh/pairedKm).takeIf{it.isFinite()&&it in 5.0..300.0} else null
}
internal data class LogGapAudit(val window:LogInterval,val amounts:LogAmounts)
internal data class LogAudit(val window:LogInterval,val samples:Int,val firstAt:Long?,val lastAt:Long?,
    val duplicates:Int,val conflicts:Int,val totals:LogAmounts,val gaps:List<LogGapAudit>){
    val unknownSeconds get()=(window.seconds-totals.dense.seconds-totals.sparse.seconds).coerceAtLeast(0.0)
}
/** Only explicit, disjoint unaccounted spans may be singled out. No replay into
 * SessionStore, capacity learning, bills or range learning. Archive rows do not
 * preserve monotonic time or the speed timestamp, so integration is a reference. */
internal object LogEvidenceWindows{
    fun charge(r:SessionRecord,raw:List<SessionRecord>):List<LogInterval>{
        if(r.kind!=SessionKind.CHARGE)return emptyList()
        val ids=ChargeContinuity.rawIds(r)
        val same=raw.filter{it.pack==r.pack}.distinctBy{it.id}
        val parts=ids.mapNotNull{id->same.firstOrNull{it.id==id&&it.kind==SessionKind.CHARGE}}.sortedBy{it.start}
        if(parts.size!=ids.size||parts.firstOrNull()?.start!=r.start||parts.lastOrNull()?.end!=r.end)return emptyList()
        if(parts.zipWithNext().any{(a,b)->a.end>b.start})return emptyList()
        return parts.zipWithNext().mapNotNull{(a,b)->
            if(a.end<0||b.start<=a.end)null else LogInterval(a.end,b.start).takeUnless{g->same.any{it.id !in ids&&g.overlaps(it.start,it.end)}}
        }
    }
    fun capacity(r:CapacityRun):List<LogInterval>{
        if(!r.trackingGaps)return emptyList()
        val all=r.gapEvidence.distinct()
        return all.filter{!it.verified&&it.start>=r.start&&it.start>=0&&it.end<=r.end&&it.end>it.start}
            .filter{g->all.none{it!=g&&it.start<g.end&&it.end>g.start}}.map{LogInterval(it.start,it.end)}.sortedBy{it.start}
    }
}
internal class LogEvidenceBuilder(private val window:LogInterval,gaps:List<LogInterval> = emptyList()){
    private val windows=gaps.distinct().filter{window.contains(it.start,it.end)}.sortedBy{it.start}.let{xs->
        xs.filter{g->xs.none{other->other!=g&&g.overlaps(other.start,other.end)}}
    }
    private val values=MutableList(windows.size){LogAmounts()}
    private var index=0
    private var totals=LogAmounts()
    private var prev:BatteryLogPoint?=null
    private var samples=0
    private var first:Long?=null
    private var last:Long?=null
    private val canonical=CanonicalLogStream(::acceptCanonical)
    fun accept(p:BatteryLogPoint){if(p.at in window.start..window.end)canonical.accept(p)}
    private fun valid(p:BatteryLogPoint)=p.voltage.isFinite()&&p.voltage>0&&p.voltage<=150&&p.current.isFinite()&&kotlin.math.abs(p.current)<=3276.8
    private fun acceptCanonical(s:CanonicalLogSample){
        val b=s.point;val a=prev;prev=b
        samples++;if(first==null)first=b.at;last=b.at
        if(a==null||!window.contains(a.at,b.at))return
        val dt=b.at-a.at
        val hours=dt/3600000.0
        val dense=!s.breakBefore&&dt<=2500&&valid(a)&&valid(b)
        val sparse=!s.breakBefore&&dt in 2501..6000&&valid(a)&&valid(b)
        fun pos(x:Double,y:Double)=(x.coerceAtLeast(0.0)+y.coerceAtLeast(0.0))*hours/2
        val m=if(dense||sparse)Measure(pos(a.current,b.current),pos(-a.current,-b.current),
            pos(a.power.toDouble(),b.power.toDouble()),pos(-a.power.toDouble(),-b.power.toDouble()),dt/1000.0)else Measure()
        val counter=if(s.counterBreak)null else CounterReconciliation.between(a.at,b.at,a.cumIn,a.cumOut,b.cumIn,b.cumOut)
        val x=a.speed;val y=b.speed
        val paired=dense&&x!=null&&y!=null&&x in 0.0..216.0&&y in 0.0..216.0&&a.source==b.source&&a.source in setOf("GPS","FUSED","VEHICLE")
        fun sum(old:Double?,n:Double?)=if(n==null)old else (old?:0.0)+n
        fun merge(v:LogAmounts):LogAmounts=v.copy(
            dense=v.dense+if(dense)m else Measure(),sparse=v.sparse+if(sparse)m else Measure(),
            counterIn=sum(v.counterIn,counter?.input),counterOut=sum(v.counterOut,counter?.output),
            counterSeconds=v.counterSeconds+if(counter!=null)dt/1000.0 else 0.0,
            gapCounterIn=sum(v.gapCounterIn,counter?.input?.takeIf{!dense}),
            gapCounterOut=sum(v.gapCounterOut,counter?.output?.takeIf{!dense}),
            gapCounterSeconds=v.gapCounterSeconds+if(counter!=null&&!dense)dt/1000.0 else 0.0,
            pairedKm=v.pairedKm+if(paired)(x!!+y!!)*hours/2 else 0.0,
            pairedWh=v.pairedWh+if(paired)m.outWh-m.inWh else 0.0,
            pairedSeconds=v.pairedSeconds+if(paired)dt/1000.0 else 0.0,
            intervals=v.intervals+if(dense||sparse)1 else 0)
        totals=merge(totals)
        while(index<windows.size&&windows[index].end<=a.at)index++
        if(index<windows.size&&windows[index].contains(a.at,b.at))values[index]=merge(values[index])
    }
    fun result():LogAudit{
        canonical.finish()
        return LogAudit(window,samples,first,last,canonical.duplicates,canonical.conflicts,totals,windows.indices.map{LogGapAudit(windows[it],values[it])})
    }
}
