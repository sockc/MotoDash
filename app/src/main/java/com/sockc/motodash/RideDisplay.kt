package com.sockc.motodash

import kotlin.math.ceil
data class RideDisplay(val speed:Double?,val powerKw:Double?,val soc:Int?){
    companion object{
        fun sample(d:Dashboard,now:Long):RideDisplay {
            val b=d.battery?.takeIf{d.active&&LiveHistory.fresh(now,d.batteryAt)}
            return RideDisplay(d.speed?.takeIf{d.active&&LiveHistory.fresh(now,d.gpsAt)},b?.power?.div(1000.0),b?.soc)
        }
    }
}
data class ChargeEstimate(val bmsMinutes:Int?,val constantCurrentMinutes:Int?,val missingAh:Double?)
object ChargingEstimate{
    fun compute(b:Battery?,speed:Double?,selected:BatteryDisplay?=null):ChargeEstimate?{
        if(b==null||b.current>=-1.0||b.power>=-100||(speed!=null&&speed>=2.0))return null
        val capacity=if(selected!=null)selected.capacity else b.capacity
        val remaining=if(selected!=null)selected.remaining else b.remaining
        val left=if(capacity!=null&&remaining!=null&&capacity>0&&remaining in 0.0..capacity)capacity-remaining else null
        val estimate=left?.let{ceil(it/-b.current*60).takeIf{n->n.isFinite()&&n in 0.0..1440.0}?.toInt()}
        return ChargeEstimate(b.counters.chargeRemainingMinutes?.takeIf{it in 1..1440},estimate,left)
    }
}
object ReleaseVersion{
    fun parse(value:String):List<Int>?=Regex("^v?(0|[1-9][0-9]{0,5})[.](0|[1-9][0-9]{0,5})(?:[.](0|[1-9][0-9]{0,5}))?$").matchEntire(value)?.groupValues?.drop(1)?.map{it.toIntOrNull()?:0}
    fun newer(current:String,latest:String):Boolean?{
        val candidate=Regex("^(.+)-RC[1-9][0-9]*$",RegexOption.IGNORE_CASE).matchEntire(current)?.groupValues?.get(1)
        val a=parse(candidate?:current)?:return null;val b=parse(latest)?:return null
        for(i in 0..2)if(a[i]!=b[i])return b[i]>a[i]
        return candidate!=null
    }
}
