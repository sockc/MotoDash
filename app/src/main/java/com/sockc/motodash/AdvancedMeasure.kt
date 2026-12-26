package com.sockc.motodash

/** All measured quantities come from adjacent fresh BMS samples, never SOC. */
data class Measure(val outAh:Double=0.0,val inAh:Double=0.0,val outWh:Double=0.0,val inWh:Double=0.0,val seconds:Double=0.0){
    operator fun plus(o:Measure)=Measure(outAh+o.outAh,inAh+o.inAh,outWh+o.outWh,inWh+o.inWh,seconds+o.seconds)
}
data class MeasureSample(val at:Long,val wall:Long,val battery:Battery,val speed:SpeedReading?,val riding:Boolean)
object AdvancedMeasure{
    fun between(a:MeasureSample?,b:MeasureSample):Measure?{
        if(a==null||b.at-a.at !in 1..2500||kotlin.math.abs((b.wall-a.wall)-(b.at-a.at))>2000)return null
        val h=(b.at-a.at)/3600000.0
        fun pos(x:Double,y:Double)=(x.coerceAtLeast(0.0)+y.coerceAtLeast(0.0))/2*h
        return Measure(pos(a.battery.current,b.battery.current),pos(-a.battery.current,-b.battery.current),
            pos(a.battery.power.toDouble(),b.battery.power.toDouble()),pos(-a.battery.power.toDouble(),-b.battery.power.toDouble()),h*3600)
    }
    fun bin(a:MeasureSample?,b:MeasureSample):Int?{
        val x=a?.speed?:return null;val y=b.speed?:return null
        if(!a.riding||!b.riding||x.source!=y.source||kotlin.math.abs(x.at-a.at)>1500||kotlin.math.abs(y.at-b.at)>1500)return null
        if(x.kmh !in 5.0..215.0||y.kmh !in 5.0..215.0||kotlin.math.abs(x.kmh-y.kmh)>5)return null
        val i=(x.kmh/10).toInt();return i.takeIf{it==(y.kmh/10).toInt()}
    }
    fun delta(first:Double?,last:Double?):Double?=if(first!=null&&last!=null&&last>=first)last-first else null
}
data class MeasuredBin(val km:Double=0.0,val wh:Double=0.0,val seconds:Double=0.0,val count:Long=0){
    val whKm get()=if(km>=1&&seconds>=60&&count>=30&&wh>0)wh/km else null
}
data class CapacityRun(val start:Long,val end:Long,val charge:Boolean,val rated:Double,val startSoc:Int,val endSoc:Int,
    val startAh:Double,val endAh:Double,val startIn:Double?,val startOut:Double?,val endIn:Double?,val endOut:Double?,
    val totals:Measure=Measure(),val gaps:Int=0,val validCounters:Boolean=true,val finished:Boolean=false){
    val netAh get()=if(charge)totals.inAh-totals.outAh else totals.outAh-totals.inAh
    val counterIn get()=if(validCounters)AdvancedMeasure.delta(startIn,endIn)else null
    val counterOut get()=if(validCounters)AdvancedMeasure.delta(startOut,endOut)else null
    val coverage get()=if(end>start)(totals.seconds*1000/(end-start)).coerceIn(0.0,1.0)else 0.0
}
