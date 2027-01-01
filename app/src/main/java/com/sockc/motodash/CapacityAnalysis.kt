package com.sockc.motodash

import kotlin.math.abs
import java.time.Instant
import java.time.ZoneId

data class CapacityObservation(val id:String,val end:Long,val startSoc:Int,val endSoc:Int,val chargedAh:Double,val estimatedAh:Double)
data class CapacitySummary(val samples:List<CapacityObservation>,val medianAh:Double?,val minAh:Double?,val maxAh:Double?)
data class RangeScenarios(val rides:Int,val typicalWhKm:Double?,val lowWhKm:Double?,val highWhKm:Double?,val typicalKm:Double?,val shortKm:Double?,val longKm:Double?)
data class DailyCellSpread(val day:String,val samples:Int,val medianMv:Double,val maxMv:Int)

object CapacityAnalysis {
    fun median(values:List<Double>):Double?{
        val sorted=values.filter{it.isFinite()}.sorted()
        if(sorted.isEmpty())return null
        val mid=sorted.size/2
        return if(sorted.size%2==1)sorted[mid] else (sorted[mid-1]+sorted[mid])/2
    }
    /** An SOC-based extrapolation from a recorded segment, NOT a capacity experiment or SOH measurement. */
    fun summarize(rows:List<SessionRecord>,pack:String?,activeId:String?):CapacitySummary{
        if(pack==null)return CapacitySummary(emptyList(),null,null,null)
        val observations=rows.distinctBy{it.id}.filter{
            it.pack==pack&&it.id!=activeId&&it.kind==SessionKind.CHARGE&&!it.gpsMissing&&!it.gapEnd&&
            (it.evidence?.socJumps?:0)==0&&
            it.evidence?.chargeProof?.let{p->p.phase==ChargePhase.COMPLETE&&!p.inferred&&p.gaps==0&&p.unknownGaps==0&&
                p.recoveredAh==0.0&&p.referenceAh==0.0&&p.offlineSeconds==0.0}!=false&&
            it.startSoc in 0..100&&it.endSoc in 0..100&&it.endSoc-it.startSoc>=30&&
            it.seconds.isFinite()&&it.seconds>=900&&it.end>it.start&&
            abs((it.end-it.start)/1000.0-it.seconds)<=maxOf(5.0,it.seconds*0.05)&&
            it.chargeAh.isFinite()&&it.chargeAh>0&&it.chargeWh.isFinite()&&it.chargeWh>0&&
            it.dischargeWh.isFinite()&&it.dischargeWh>=0&&it.dischargeWh<=it.chargeWh*0.01
        }.sortedByDescending{it.end}.mapNotNull{
            val ah=it.chargeAh*100/(it.endSoc-it.startSoc)
            if(!ah.isFinite()||ah !in 1.0..1000.0)null else CapacityObservation(it.id,it.end,it.startSoc,it.endSoc,it.chargeAh,ah)
        }.take(10)
        val values=observations.map{it.estimatedAh}
        return CapacitySummary(observations,if(values.size>=3)median(values) else null,if(values.size>=3)values.minOrNull() else null,if(values.size>=3)values.maxOrNull() else null)
    }
    /** Historical scenarios only: one vote per qualifying past ride; no asserted forecast interval. */
    fun range(rows:List<SessionRecord>,pack:String?,activeId:String?,remaining:Double?,prefs:RidePreferences,learnedCapacity:Double?=null):RangeScenarios{
        val picked=if(pack==null)emptyList() else rows.distinctBy{it.id}.filter{
            it.pack==pack&&it.id!=activeId&&it.kind==SessionKind.RIDE&&it.qualified&&it.km.isFinite()&&it.km>=3.0
        }.sortedByDescending{it.end}.mapNotNull{it.learningConsumption?.takeIf{v->v.isFinite()&&v in 5.0..300.0}}.take(10)
        if(picked.size<3)return RangeScenarios(picked.size,null,null,null,null,null,null)
        val mid=median(picked)
        val low=picked.minOrNull();val high=picked.maxOrNull()
        fun distance(wh:Double?)=RangeReserve.range(remaining,wh,prefs.nominalV,prefs.reserve,RangeReserve.capacity(prefs.ratedAh,learnedCapacity))
        return RangeScenarios(picked.size,mid,low,high,distance(mid),distance(high),distance(low))
    }
    fun dailyCells(rows:List<CellSnapshot>,count:Int,band:Int,zone:ZoneId=ZoneId.systemDefault()):List<DailyCellSpread>{
        if(count !in 2..32||band !in 0..4)return emptyList()
        return rows.filter{it.cells.size==count&&it.band==band&&abs(it.current)<=2.0&&it.cells.all{v->v in 500..5000}}
            .groupBy{Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate()}
            .toSortedMap().mapNotNull{(day,samples)->
                if(samples.size<5)null else DailyCellSpread(day.toString(),samples.size,median(samples.map{it.delta.toDouble()})!!,samples.maxOf{it.delta})
            }
    }
}


