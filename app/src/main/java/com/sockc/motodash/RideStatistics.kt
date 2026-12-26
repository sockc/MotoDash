package com.sockc.motodash

import java.time.Instant
import java.time.ZoneId

internal data class RideTime(val wall:Double?,val observed:Double?,val moving:Double?,val stationary:Double?,val bmsMissing:Double?,val unpaired:Double?,val estimated:Double?)
internal data class RideMetric(val value:Double?,val count:Int)
internal data class RideGroup(val count:Int,val whKm:RideMetric,val kmAh:RideMetric,val kmh:RideMetric)
internal data class RideSummary(val count:Int,val km:Double,val outWh:Double,val inWh:Double,val netWh:Double,
    val outAh:Double?,val inAh:Double,val netAh:Double?,val ahCount:Int,val high:RideGroup,val partial:RideGroup,
    val time:RideTime,val timeCount:Int,val averageKm:Double?,val longestKm:Double?,val activeDayKm:Double?,val regenKm:Double?)
internal data class SampleExtrema(val outW:Double?,val inW:Double?,val outA:Double?,val inA:Double?,val minV:Double?,val firstAh:Double?,val lastAh:Double?)
internal object RideStatistics{
    private fun valid(v:Double?)=v?.takeIf{it.isFinite()&&it>=0}
    private fun sumKnown(values:List<Double?>)=values.mapNotNull{it}.takeIf{it.isNotEmpty()}?.sum()
    private fun ratio(n:Double,d:Double)=if(d>0)(n/d).takeIf{it.isFinite()}else null
    fun time(r:SessionRecord):RideTime{
        val wall=if(r.end>r.start)(r.end-r.start)/1000.0 else null
        val observed=valid(r.seconds)
        val covered=valid(r.coveredSeconds)?.takeIf{observed!=null&&it<=observed+0.001}?.let{it.coerceAtMost(observed!!)}
        val moving=valid(r.movingSeconds)?.takeIf{covered!=null&&it<=covered+0.001}?.let{it.coerceAtMost(covered!!)}
        return RideTime(wall,observed,moving,if(covered!=null&&moving!=null)covered-moving else null,
            if(wall!=null&&observed!=null&&observed<=wall+0.001)(wall-observed).coerceAtLeast(0.0)else null,
            if(observed!=null&&covered!=null)observed-covered else null,valid(r.estimatedSeconds)?.takeIf{covered!=null&&it<=covered+0.001})
    }
    private fun group(rows:List<SessionRecord>,learningRange:Boolean):RideGroup{
        val wh=rows.filter{it.consumption?.let{v->!learningRange||v in 5.0..300.0}==true}
        val ah=rows.filter{it.kmPerAh!=null}
        val speed=rows.filter{it.averageKmh!=null}
        return RideGroup(rows.size,RideMetric(ratio(wh.sumOf{it.pairedWh?:it.netWh},wh.sumOf{it.km}),wh.size),
            RideMetric(ratio(ah.sumOf{it.km},ah.sumOf{it.pairedAh?:it.netAh!!}),ah.size),
            RideMetric(ratio(speed.sumOf{it.km}*3600,speed.sumOf{it.movingSeconds!!}),speed.size))
    }
    fun summarize(rows:List<SessionRecord>,zone:ZoneId=ZoneId.systemDefault()):RideSummary{
        val rides=rows.filter{it.kind==SessionKind.RIDE}
        val km=rides.sumOf{it.km};val out=rides.sumOf{it.dischargeWh};val regen=rides.sumOf{it.chargeWh}
        val capacity=rides.filter{valid(it.dischargeAh)!=null}
        val high=group(rides.filter{it.usable},true);val partial=group(rides.filter{it.partialSampling},false)
        val times=rides.map(::time)
        val common=times.filter{it.wall!=null&&it.observed!=null&&it.moving!=null&&it.stationary!=null&&it.bmsMissing!=null&&it.unpaired!=null}
        val t=RideTime(sumKnown(times.map{it.wall}),sumKnown(times.map{it.observed}),sumKnown(common.map{it.moving}),
            sumKnown(common.map{it.stationary}),sumKnown(common.map{it.bmsMissing}),sumKnown(common.map{it.unpaired}),sumKnown(common.map{it.estimated}))
        val days=rides.map{Instant.ofEpochMilli(it.start).atZone(zone).toLocalDate()}.distinct().size
        return RideSummary(rides.size,km,out,regen,out-regen,sumKnown(capacity.map{it.dischargeAh}),rides.sumOf{it.chargeAh},
            sumKnown(capacity.map{it.netAh}),capacity.size,high,partial,t,common.size,ratio(km,rides.size.toDouble()),
            rides.maxOfOrNull{it.km},ratio(km,days.toDouble()),high.whKm.value?.let{ratio(regen,it)})
    }
    fun checkpoints(points:List<SessionPoint>):SampleExtrema{
        fun peak(f:(SessionPoint)->Double?,sign:Int)=points.mapNotNull{f(it)?.takeIf{v->v.isFinite()}?.times(sign)?.takeIf{v->v>0}}.maxOrNull()
        val ordered=points.sortedBy{it.second}
        return SampleExtrema(peak({it.power},1),peak({it.power},-1),peak({it.current},1),peak({it.current},-1),
            points.mapNotNull{it.voltage?.takeIf{v->v.isFinite()&&v>0}}.minOrNull(),valid(ordered.firstOrNull()?.remaining),valid(ordered.lastOrNull()?.remaining))
    }
    fun counterNet(r:SessionRecord):Double?{
        val out=AdvancedMeasure.delta(valid(r.startOut),valid(r.endOut))?:return null
        val input=AdvancedMeasure.delta(valid(r.startIn),valid(r.endIn))?:return null
        return out-input
    }
}
