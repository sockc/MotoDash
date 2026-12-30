package com.sockc.motodash

import kotlin.math.abs
import kotlin.math.pow

enum class SpeedSource(val label:String){GPS("GPS"),FUSED("融合定位"),VEHICLE("原车蓝牙")}
enum class SpeedMode{AUTO,GPS,VEHICLE,DUAL;
    companion object{fun parse(s:String?)=entries.firstOrNull{it.name==s}?:AUTO}}
data class SpeedReading(val kmh:Double,val at:Long,val source:SpeedSource){
    fun fresh(now:Long)=kmh.isFinite()&&kmh in 0.0..216.0&&at>0&&now-at in 0..2999
}
/** Display-only fallback: no estimator value enters ride admission or the range model. */
object DisplaySpeed{
    fun estimated(d:Dashboard,now:Long):SpeedReading?{
        if(!d.active||!d.recording||!LiveHistory.fresh(now,d.batteryAt))return null
        if(d.speed!=null&&d.speedSource?.let{SpeedReading(d.speed,d.gpsAt,it).fresh(now)}==true)return null
        return d.estimate?.takeIf{it.source==SpeedSource.VEHICLE&&it.kmh>=2&&now-it.at in 3000..5000}
    }
    fun value(d:Dashboard,now:Long)=estimated(d,now)?.kmh?:d.speed?.takeIf{d.active&&LiveHistory.fresh(now,d.gpsAt)}
}
/** Only fresh measured readings enter ride history; never accept display estimates.
 * The separate 1500ms physical pairing limit remains in the capacity/range pipeline. */
internal object RideSpeedSample {
    fun measured(reading:SpeedReading?,now:Long)=reading?.takeIf{it.fresh(now)}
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
/** Admit only powered motion. Once admitted, telemetry loss is not ride termination. */
class RideGate{
    companion object{
        const val IDLE_MS=300000L
        const val BMS_GAP_MS=90000L
        const val CHARGE_CONFIRM_MS=30000L
    }
    private var since:Long?=null
    private var movingAt:Long?=null
    private var bmsAt:Long?=null
    private var lastAt:Long?=null
    private var chargeSince:Long?=null
    private var lastMode:RecordMode?=null
    var admitted=false;private set
    var endReason:String?=null;private set
    fun canWaitForBms(at:Long)=admitted&&bmsAt?.let{at-it in 0..BMS_GAP_MS}==true
    fun reset(reason:String="监控停止"){
        if(admitted)endReason=reason
        since=null;movingAt=null;bmsAt=null;lastAt=null;chargeSince=null;admitted=false
    }
    fun step(at:Long,mode:RecordMode,aa:Boolean,manual:Boolean,speed:Double?,power:Double?,current:Double?=null):Boolean{
        if(lastMode!=mode)reset("记录模式改变")
        if(lastAt?.let{at<=it}==true)reset("采样时间异常")
        if(!admitted&&lastAt?.let{at-it>2500}==true)since=null
        // A long scheduler suspension is an actual gap, never integrate it.
        if(lastAt?.let{at-it>IDLE_MS}==true)reset("监控长时间中断")
        lastMode=mode;lastAt=at
        if((mode==RecordMode.AA_ONLY&&!aa)||(mode==RecordMode.MANUAL&&!manual)){
            reset(if(mode==RecordMode.AA_ONLY)"车机断开" else "手动结束");return false
        }
        val v=speed?.takeIf{it.isFinite()&&it in 0.0..216.0}
        val p=power?.takeIf{it.isFinite()}
        // Evaluate old timestamps BEFORE updating them so reconnection after the
        // deadline cannot resurrect a finished ride.
        if(admitted&&bmsAt?.let{at-it>BMS_GAP_MS}!=false)reset("BMS 长时间无数据")
        if(admitted&&movingAt?.let{at-it>IDLE_MS}!=false)reset("5 分钟无有效骑行速度")
        if(p!=null)bmsAt=at
        if(v!=null&&v>=2.0)movingAt=at
        if(admitted){
            val charging=v!=null&&v<2.0&&p!=null&&p< -100&&current?.let{it.isFinite()&&it< -1.0}==true
            if(charging){if(chargeSince==null)chargeSince=at}else chargeSince=null
            if(chargeSince?.let{at-it>=CHARGE_CONFIRM_MS}==true){reset("持续静止充电");return false}
            return true
        }
        if(v!=null&&v>=2.0&&p!=null&&p>=100){
            if(since==null)since=at
            if(at-(since?:at)>=3000){admitted=true;endReason=null}
        }else since=null
        return admitted
    }
}
data class EnergySample(val pack:String,val source:SpeedSource,val at:Long,val speed:Double,val power:Double)
data class EnergySlice(val km:Double,val wh:Double)
data class SpeedBin(val km:Double=0.0,val wh:Double=0.0,val wall:Long=0,val observedKm:Double=0.0){
    fun decayed(now:Long):SpeedBin{
        val factor=0.5.pow(((now-wall).coerceAtLeast(0L)/86400000.0)/30.0)
        return if(wall==0L)this else SpeedBin(km*factor,wh*factor,now,observedKm)
    }
    val referenceConsumption get()=if(km>=0.2&&wh>0)(wh/km).takeIf{it.isFinite()&&it in 5.0..300.0} else null
    val consumption get()=referenceConsumption.takeIf{km>=5.0}
}
data class RangeProfile(val bins:Map<Int,SpeedBin> = emptyMap(),val recent:List<EnergySlice> = emptyList()){
    val recentKm get()=recent.sumOf{it.km}
    val recentReference get()=if(recentKm>=0.2)(recent.sumOf{it.wh}/recentKm).takeIf{it.isFinite()&&it in 5.0..300.0} else null
    val recentConsumption get()=recentReference.takeIf{recentKm>=9.999}
    fun bin(speed:Int,wall:Long)=bins[speed]?.decayed(wall)?:SpeedBin()
    fun add(slice:EnergySlice,stableBin:Int?,wall:Long):RangeProfile{
        if(slice.km==0.0&&recent.isEmpty())return this
        val rows=recent.toMutableList()
        if(rows.isNotEmpty()&&(slice.km==0.0||rows.last().km+slice.km<=0.1)){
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
            bins+(stableBin to SpeedBin(old.km+slice.km,old.wh+slice.wh,wall,old.observedKm+slice.km))
        }else bins
        return RangeProfile(updated,rows)
    }
}
data class RangePrediction(val consumption:Double?,val reference:Boolean)
object DynamicRange{
    fun overall(profile:RangeProfile?,historical:Double?):RangePrediction{
        return when{
            historical!=null->RangePrediction(historical,false)
            profile?.recentConsumption!=null->RangePrediction(profile.recentConsumption,false)
            else->RangePrediction(profile?.recentReference,profile?.recentReference!=null)
        }
    }
    fun merge(profiles:Collection<RangeProfile>,recent:List<EnergySlice>,wall:Long):RangeProfile{
        val bins=mutableMapOf<Int,SpeedBin>()
        profiles.forEach{profile->profile.bins.forEach{(n,v)->
            val old=bins[n]?:SpeedBin(0.0,0.0,wall);val b=v.decayed(wall)
            bins[n]=SpeedBin(old.km+b.km,old.wh+b.wh,wall,old.observedKm+b.observedKm)
        }}
        return RangeProfile(bins,recent)
    }
}
object RangeSegments{
    fun center(speed:Double)=((speed+5.0)/10.0).toInt()*10
    private fun valid(a:EnergySample?,b:EnergySample?)=a!=null&&b!=null&&a.pack==b.pack&&a.source==b.source&&b.at-a.at in 1..2500&&
        a.speed.isFinite()&&b.speed.isFinite()&&a.speed in 0.0..216.0&&b.speed in 0.0..216.0&&
        (a.speed>=2.0||b.speed>=2.0)&&a.power.isFinite()&&b.power.isFinite()
    /** Split the linear interval at every bin boundary, integrating both signed power and distance.
     * Each portion contributes exactly once; stationary-only intervals and signal gaps never enter. */
    fun slices(a:EnergySample?,b:EnergySample?,includeIdle:Boolean=false):List<Pair<EnergySlice,Int?>>{
        if(includeIdle&&a!=null&&b!=null&&a.pack==b.pack&&a.source==b.source&&b.at-a.at in 1..2500&&a.speed in 0.0..<2.0&&b.speed in 0.0..<2.0&&a.power.isFinite()&&b.power.isFinite()&&a.power>=0&&b.power>=0)
            return listOf(EnergySlice(0.0,(a.power+b.power)/2*(b.at-a.at)/3600000.0) to null)
        if(!valid(a,b))return emptyList()
        requireNotNull(a);requireNotNull(b)
        val hours=(b.at-a.at)/3600000.0
        val ds=b.speed-a.speed
        val breaks=mutableListOf(0.0,1.0)
        if(ds!=0.0)for(boundary in 5..215 step 10){
            val f=(boundary-a.speed)/ds
            if(f>0.0&&f<1.0)breaks+=f
        }
        return breaks.sorted().zipWithNext().map{(l,r)->
            val mid=(l+r)/2
            val v=a.speed+ds*mid
            val power=a.power+(b.power-a.power)*mid
            EnergySlice(v*hours*(r-l),power*hours*(r-l)) to center(v).takeIf{it in 10..120}
        }
    }
    fun between(a:EnergySample?,b:EnergySample?):Pair<EnergySlice,Int?>?{
        val parts=slices(a,b)
        if(parts.isEmpty())return null
        return EnergySlice(parts.sumOf{it.first.km},parts.sumOf{it.first.wh}) to parts.map{it.second}.distinct().singleOrNull()
    }
}

