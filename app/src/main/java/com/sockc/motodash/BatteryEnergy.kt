package com.sockc.motodash

import kotlin.math.abs
import kotlin.math.floor

internal data class OpenCycle(val anchor:SessionRecord,val km:Double,val netWh:Double,val netAh:Double?,val rides:Int,val incomplete:Boolean,val counterIn:Double?,val counterOut:Double?)
internal fun ChargeAccounting.openCycle(rows:List<SessionRecord>,bills:Map<String,ChargeBill>,pack:String,now:Long,activeId:String?,cumIn:Double?,cumOut:Double?):OpenCycle?{
    val all=rows.filter{it.pack==pack}
    val anchor=all.filter{it.kind==SessionKind.CHARGE&&it.id in bills&&it.end<=now&&activeId !in ChargeContinuity.rawIds(it)}.maxByOrNull{it.end}?:return null
    val between=all.filter{it.id!=anchor.id&&it.end>anchor.end&&it.start<=now}
    val rides=between.filter{it.kind==SessionKind.RIDE&&it.start>=anchor.end&&it.end<=now}
    val ah=rides.mapNotNull{it.netAh}.takeIf{it.size==rides.size}?.sum()
    return OpenCycle(anchor,rides.sumOf{it.km},rides.sumOf{it.netWh},ah,rides.size,
        anchor.gapEnd||between.any{it !in rides}||rides.any{!it.usable||it.gpsMissing},
        AdvancedMeasure.delta(anchor.endIn,cumIn),AdvancedMeasure.delta(anchor.endOut,cumOut))
}

internal data class VoltageBand(val voltage:Double,val count:Int,val minAh:Double,val maxAh:Double)
internal data class ParkingSpan(val start:Long,val end:Long,val wh:Double,val ah:Double,val startSoc:Int?=null,val endSoc:Int?=null)
internal data class ParkingEnergy(val seconds:Double,val wh:Double,val ah:Double,val intervals:Int,val bands:List<VoltageBand>,
    val sessions:Int=0,val spans:List<ParkingSpan> = emptyList(),val unknownSeconds:Double=0.0,val counterAh:Double?=null,
    val counterSeconds:Double=0.0,val gapCounterOut:Double?=null,val gapCounterIn:Double?=null,val gapCount:Int=0)
/** Only integrate adjacent observed stationary discharge, outside recorded sessions.
 * Reconnect markers and gaps are hard boundaries; never infer consumption from SOC changes. */
internal class ParkingEvidence(sessions:List<SessionRecord>){
    private val spans=sessions.sortedBy{it.start}
    private var span=0
    private var prev:BatteryLogPoint?=null
    private var seconds=0.0;private var wh=0.0;private var ah=0.0;private var intervals=0
    private var active:ParkingSpan?=null
    private var count=0;private val recent=ArrayDeque<ParkingSpan>()
    private var unknown=0.0;private var counterAh:Double?=null;private var counterSeconds=0.0
    private var gapOut:Double?=null;private var gapIn:Double?=null;private var gaps=0
    private fun close(){active?.let{recent.addLast(it);if(recent.size>30)recent.removeFirst();count++};active=null}
    private val bands=sortedMapOf<Double,VoltageBand>()
    fun accept(p:BatteryLogPoint,breakBefore:Boolean=false,counterBreak:Boolean=false){
        val a=prev
        if(a!=null&&p.at<=a.at)return
        prev=p
        if(p.voltage.isFinite()&&p.voltage>0&&p.remaining.isFinite()&&p.remaining>=0&&abs(p.current)<=2){
            val v=floor(p.voltage*2)/2
            val old=bands[v]
            bands[v]=VoltageBand(v,(old?.count?:0)+1,minOf(old?.minAh?:p.remaining,p.remaining),maxOf(old?.maxAh?:p.remaining,p.remaining))
        }
        if(a==null)return
        val dt=(p.at-a.at)/1000.0
        if(dt<=0)return
        while(span<spans.size&&spans[span].end<=a.at)span++
        if(span<spans.size&&spans[span].start<p.at){close();return}
        fun stationary(x:BatteryLogPoint)=x.speed?.let{it.isFinite()&&it in 0.0..0.5}==true&&x.current.isFinite()&&x.current>=0&&x.power>=0&&x.voltage.isFinite()&&x.voltage>0
        val d=if(counterBreak)null else CounterReconciliation.between(a.at,p.at,a.cumIn,a.cumOut,p.cumIn,p.cumOut)
        if(breakBefore||dt>35||p.event=="连接/恢复"||a.speed==null||p.speed==null||a.source!=p.source||a.source !in setOf("GPS","FUSED","VEHICLE")){
            close();unknown+=dt;gaps++
            if(d!=null){gapOut=(gapOut?:0.0)+d.output;gapIn=(gapIn?:0.0)+d.input}
            return
        }
        if(!stationary(a)||!stationary(p)){close();return}
        val partWh=(a.power.toDouble()+p.power)/2*dt/3600
        val partAh=(a.current+p.current)/2*dt/3600
        intervals++;seconds+=dt;wh+=partWh;ah+=partAh
        if(d!=null){counterAh=(counterAh?:0.0)+d.output-d.input;counterSeconds+=dt}
        val prior=active
        active=if(prior!=null&&prior.end==a.at)ParkingSpan(prior.start,p.at,prior.wh+partWh,prior.ah+partAh,prior.startSoc,p.soc.takeIf{it in 0..100})
            else{close();ParkingSpan(a.at,p.at,partWh,partAh,a.soc.takeIf{it in 0..100},p.soc.takeIf{it in 0..100})}
    }
    fun result()=ParkingEnergy(seconds,wh,ah,intervals,bands.values.toList(),count+if(active!=null)1 else 0,
        (recent.toList()+listOfNotNull(active)).takeLast(30),unknown,counterAh,counterSeconds,gapOut,gapIn,gaps)
}
