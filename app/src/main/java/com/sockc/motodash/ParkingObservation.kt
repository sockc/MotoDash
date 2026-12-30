package com.sockc.motodash

import kotlin.math.abs

/** Read-only archived observations, never integrated into ride/charge/learning. */
internal data class ParkingObservation(val first:BatteryLogPoint,val last:BatteryLogPoint,val samples:Int){
    companion object {
        fun limit(ride:SessionRecord,all:List<SessionRecord>):Long{
            val upper=ride.end+300_000L
            val next=all.filter{it.id!=ride.id&&it.pack==ride.pack&&it.end>ride.end}
                .minOfOrNull{it.start}
            return if(next==null)upper else minOf(upper,next-1)
        }
        fun find(end:Long,limit:Long,samples:List<CanonicalLogSample>):ParkingObservation?{
            if(limit<=end)return null
            val run=mutableListOf<BatteryLogPoint>()
            for(sample in samples){
                val p=sample.point
                if(p.at<end)continue
                if(p.at>limit)break
                // No inference from absent speed, estimated/fused speed, or a reconnection.
                val good=p.speed?.let{it.isFinite()&&it in 0.0..0.5}==true &&
                    p.source in setOf("VEHICLE","GPS") && p.current.isFinite()&&abs(p.current)<=1.0 &&
                    p.remaining.isFinite()&&p.remaining>=0 && p.voltage.isFinite()&&p.voltage>0 &&
                    p.soc in 0..100
                if(sample.breakBefore||sample.counterBreak||!good)break
                if(run.isEmpty()&&p.at-end>45_000L)break
                if(run.isNotEmpty()&&p.at-run.last().at !in 1L..45_000L)break
                run+=p
            }
            if(run.size<3||run.last().at-run.first().at<60_000L)return null
            return ParkingObservation(run.first(),run.last(),run.size)
        }
    }
}
