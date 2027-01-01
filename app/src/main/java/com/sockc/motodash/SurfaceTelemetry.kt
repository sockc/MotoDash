package com.sockc.motodash

import kotlin.math.exp
import kotlin.math.abs

/** Drawing animation is visual only: numeric readings are never interpolated. */
data class SurfaceFrame(val snapshot:WebDashboardSnapshot,val speedArc:Double?,val powerArc:Double?){
    val animating get()= (speedArc!=null&&snapshot.speed!=null&&abs(speedArc-snapshot.speed)>0.05) ||
        (powerArc!=null&&snapshot.power!=null&&abs(powerArc-snapshot.power)>0.005)
}
class SurfaceTelemetry{
    private var sample:WebDashboardSnapshot?=null
    private var sampleAt=0L
    private var lastFrameAt=0L
    private var speedArc:Double?=null
    private var powerArc:Double?=null
    fun needsSample(now:Long)=sample==null||now-sampleAt !in 0L..199L
    fun update(value:WebDashboardSnapshot,now:Long){sample=value;sampleAt=now}
    fun reset(){sample=null;sampleAt=0;lastFrameAt=0;speedArc=null;powerArc=null}
    fun frame(now:Long):SurfaceFrame?{
        val raw=sample?:return null
        val age=(now-sampleAt).takeIf{it>=0}?:Long.MAX_VALUE
        val battery=raw.power!=null&&age<raw.batteryTtl
        val rangeAvailable=battery||raw.rangeSnapshotAt!=null
        val capacityAvailable=battery||raw.capacitySnapshotAt!=null
        val gps=raw.speed!=null&&age<raw.gpsTtl&&(!raw.speedEstimated||battery)
        val v=raw.copy(speed=raw.speed.takeIf{gps},power=raw.power.takeIf{battery},
            soc=raw.soc.takeIf{capacityAvailable},range=raw.range.takeIf{rangeAvailable},delta=raw.delta.takeIf{battery},
            voltage=raw.voltage.takeIf{battery},current=raw.current.takeIf{battery},
            remaining=raw.remaining.takeIf{capacityAvailable},capacity=raw.capacity.takeIf{capacityAvailable},
            temp=raw.temp.takeIf{battery},mos=raw.mos.takeIf{battery},consumption=raw.consumption.takeIf{rangeAvailable},
            cells=if(battery&&gps)raw.cells else emptyList(),
            speedEstimated=raw.speedEstimated&&gps&&battery,speedSource=raw.speedSource.takeIf{gps},recentConsumption=raw.recentConsumption.takeIf{rangeAvailable},dynamicRange=raw.dynamicRange.takeIf{rangeAvailable},energyKwh=raw.energyKwh.takeIf{rangeAvailable},peakPower=raw.peakPower.takeIf{battery},averageConsumption=raw.averageConsumption.takeIf{battery},minCell=raw.minCell.takeIf{battery},maxCell=raw.maxCell.takeIf{battery},speedRanges=if(rangeAvailable)raw.speedRanges else emptyList(),
            tripDistance=raw.tripDistance.takeIf{battery},tripNetAh=raw.tripNetAh.takeIf{battery},tripKmPerAh=raw.tripKmPerAh.takeIf{battery},tripNetKwh=raw.tripNetKwh.takeIf{battery},tripReturnedAh=raw.tripReturnedAh.takeIf{battery},surfaceTrip=raw.surfaceTrip.takeIf{battery},
            gtChargeSession=battery&&raw.gtChargeSession,gtExternalCharge=battery&&raw.gtExternalCharge,warningBits=if(battery)raw.warningBits else 0L,protectionBits=if(battery)raw.protectionBits else 0L,rawSoc=raw.rawSoc.takeIf{battery},rawRemaining=raw.rawRemaining.takeIf{battery},dashRemaining=raw.dashRemaining.takeIf{battery},dashSoc=raw.dashSoc.takeIf{battery},dashConfidence=raw.dashConfidence.takeIf{battery},historyViews=raw.historyViews?.let{h->if(battery)h else h.copy(cycle=h.cycle?.copy(inAh=null,outAh=null,incomplete=true))},recentRange=raw.recentRange.takeIf{rangeAvailable},averageCellV=raw.averageCellV.takeIf{battery},chargeMos=raw.chargeMos.takeIf{battery},dischargeMos=raw.dischargeMos.takeIf{battery},deltaReminder=battery&&raw.deltaReminder,tempReminder=battery&&raw.tempReminder,state=if(!battery&&raw.state!="stopped")"waiting" else raw.state,reportedLabels=raw.reportedLabels.takeIf{battery}.orEmpty(),balanceLabel=raw.balanceLabel.takeIf{battery})
        val dt=(now-lastFrameAt).coerceIn(0,100).toDouble()
        val gain=1-exp(-dt/105.0)
        fun smooth(prev:Double?,target:Double?,epsilon:Double):Double?{
            if(target==null||!target.isFinite())return null
            if(prev==null||prev*target<0||abs(prev-target)<=epsilon)return target
            return prev+(target-prev)*gain
        }
        speedArc=smooth(speedArc,v.speed,0.05);powerArc=smooth(powerArc,v.power,0.005);lastFrameAt=now
        return SurfaceFrame(v,speedArc,powerArc)
    }
}

