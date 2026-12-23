package com.sockc.motodash

import kotlin.math.abs
import kotlin.math.pow

enum class SpeedSource(val label:String){GPS("GPS"),FUSED("融合定位"),VEHICLE("原车蓝牙")}
enum class SpeedMode{AUTO,GPS,VEHICLE,DUAL;
    companion object{fun parse(s:String?)=entries.firstOrNull{it.name==s}?:AUTO}}
data class SpeedReading(val kmh:Double,val at:Long,val source:SpeedSource){
    fun fresh(now:Long)=kmh.isFinite()&&kmh in 0.0..216.0&&at>0&&now-at in 0..2999
}
/** Vehicle reading must come from the validated NIU frame decoder. */
object SpeedSelector{
    fun choose(mode:SpeedMode,now:Long,gps:SpeedReading?,verifiedVehicle:SpeedReading?,fused:SpeedReading?=null):SpeedReading?{
        val g=gps?.takeIf{it.source==SpeedSource.GPS&&it.fresh(now)}?:fused?.takeIf{it.source==SpeedSource.FUSED&&it.fresh(now)}
        val v=verifiedVehicle?.takeIf{it.source==SpeedSource.VEHICLE&&it.fresh(now)}
        return when(mode){SpeedMode.AUTO,SpeedMode.DUAL->v?:g;SpeedMode.GPS->g;SpeedMode.VEHICLE->v}
    }
}
enum class RecordMode{SMART,AA_ONLY,MANUAL;
    companion object{fun parse(s:String?)=entries.firstOrNull{it.name==s}?:SMART}}
/** Start only after 3s of plausible powered motion; don't backfill. */
class RideGate{
    private var since:Long?=null
    private var movingAt:Long?=null
    private var lastAt:Long?=null
    private var lastMode:RecordMode?=null
    private var admitted=false
    fun reset(){since=null;movingAt=null;lastAt=null;admitted=false}
    fun step(at:Long,mode:RecordMode,aa:Boolean,manual:Boolean,speed:Double?,power:Double?):Boolean{
        if(lastMode!=mode||lastAt?.let{at-it !in 1..2500}==true)reset()
        lastMode=mode;lastAt=at
        if(speed==null||!speed.isFinite()||power==null||!power.isFinite()||
            (mode==RecordMode.AA_ONLY&&!aa)||(mode==RecordMode.MANUAL&&!manual)){reset();return false}
        if(speed>=2.0){movingAt=at;if(!admitted){
            if(power>=100){if(since==null)since=at;if(at-(since?:at)>=3000)admitted=true}
            else since=null
        }}else{
            since=null
            if(movingAt?.let{at-it>60000}!=false)admitted=false
        }
        return admitted
    }
}
data class EnergySample(val pack:String,val source:SpeedSource,val at:Long,val speed:Double,val power:Double)
data class EnergySlice(val km:Double,val wh:Double)
data class SpeedBin(val km:Double=0.0,val wh:Double=0.0,val wall:Long=0){
    fun decayed(now:Long):SpeedBin{
        val factor=0.5.pow(((now-wall).coerceAtLeast(0L)/86400000.0)/30.0)
        return if(wall==0L)this else SpeedBin(km*factor,wh*factor,now)
    }
    val consumption get()=if(km>=5.0&&wh>0)(wh/km).takeIf{it.isFinite()&&it in 5.0..300.0} else null
}
data class RangeProfile(val bins:Map<Int,SpeedBin> = emptyMap(),val recent:List<EnergySlice> = emptyList()){
    val recentKm get()=recent.sumOf{it.km}
    val recentConsumption get()=if(recentKm>=9.999)(recent.sumOf{it.wh}/recentKm).takeIf{it.isFinite()&&it in 5.0..300.0} else null
    fun bin(speed:Int,wall:Long)=bins[speed]?.decayed(wall)?:SpeedBin()
    fun add(slice:EnergySlice,stableBin:Int?,wall:Long):RangeProfile{
        val rows=recent.toMutableList()
        if(rows.isNotEmpty()&&rows.last().km+slice.km<=0.1){
            val tail=rows.removeAt(rows.lastIndex);rows+=EnergySlice(tail.km+slice.km,tail.wh+slice.wh)
        }else rows+=slice
        var excess=rows.sumOf{it.km}-10.0
        while(excess>1e-9&&rows.isNotEmpty()){
            val first=rows.removeAt(0)
            if(first.km<=excess+1e-9)excess-=first.km
            else{val keep=(first.km-excess)/first.km;rows.add(0,EnergySlice(first.km-excess,first.wh*keep));excess=0.0}
        }
        val updated=if(stableBin!=null){
            val old=bin(stableBin,wall)
            bins+(stableBin to SpeedBin(old.km+slice.km,old.wh+slice.wh,wall))
        }else bins
        return RangeProfile(updated,rows)
    }
}
object RangeSegments{
    fun center(speed:Double)=((speed+5.0)/10.0).toInt()*10
    fun between(a:EnergySample?,b:EnergySample?):Pair<EnergySlice,Int?>?{
        if(a==null||b==null||a.pack!=b.pack||a.source!=b.source||b.at-a.at !in 1..2500)return null
        if(!a.speed.isFinite()||!b.speed.isFinite()||a.speed !in 0.0..216.0||b.speed !in 0.0..216.0||(a.speed<2.0&&b.speed<2.0)||
            !a.power.isFinite()||!b.power.isFinite())return null
        val dt=(b.at-a.at)/3600000.0
        val km=(a.speed+b.speed)/2*dt
        val wh=(a.power+b.power)/2*dt
        val bin=center(a.speed).takeIf{it==center(b.speed)&&it in 10..120&&abs(a.speed-b.speed)<=3.0*(b.at-a.at)/1000.0}
        return EnergySlice(km,wh) to bin
    }
}

