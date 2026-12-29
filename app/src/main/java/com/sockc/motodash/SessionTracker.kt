package com.sockc.motodash

import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.UUID

enum class SessionKind { RIDE, CHARGE }
data class SessionSample(val pack:String,val elapsed:Long,val wall:Long,val speed:Double?,val power:Double,val current:Double,val soc:Int,val delta:Int,val temperature:Int,val speedSource:SpeedSource?=null,val cumIn:Double?=null,val cumOut:Double?=null,val voltage:Double?=null,val remaining:Double?=null,val fix:RouteFix?=null,val chargeCounterSeconds:Long?=null,val binAt:Long?=elapsed)
data class SessionRecord(
    val id:String,val pack:String,val kind:SessionKind,val start:Long,val end:Long,
    val seconds:Double=0.0,val km:Double=0.0,val dischargeWh:Double=0.0,val chargeWh:Double=0.0,val chargeAh:Double=0.0,
    val startSoc:Int,val endSoc:Int=startSoc,val maxDelta:Int,val maxTemp:Int,val maxSpeed:Double=0.0,val gpsMissing:Boolean=false,
    val dischargeAh:Double?=null,
    val coveredSeconds:Double?=null,val movingSeconds:Double?=null,val pairedWh:Double?=null,val pairedAh:Double?=null,val estimatedSeconds:Double?=null,
    val startIn:Double?=null,val endIn:Double?=null,val startOut:Double?=null,val endOut:Double?=null,val gapEnd:Boolean=false,
    val segments:List<String> = emptyList(),val evidence:SessionEvidence?=null
){
    val netWh get()=dischargeWh-chargeWh
    // NULL means a legacy record with no measured discharge capacity; never estimate it from Wh.
    val netAh get()=dischargeAh?.let{it-chargeAh}
    // Coverage has two independent denominators: speed/energy pairing while BMS
    // was observed, and BMS observed time within the recorded wall-clock span.
    private val ride get()=kind==SessionKind.RIDE&&seconds.isFinite()&&seconds>0
    private val modern get()=coveredSeconds!=null||pairedWh!=null||pairedAh!=null||movingSeconds!=null
    val speedCoverage get()=coveredSeconds?.takeIf{ride&&it.isFinite()&&it>=0}?.let{(it/seconds).coerceIn(0.0,1.0)}
    val bmsCoverage get()=if(ride&&modern&&end>start) (seconds/((end-start)/1000.0)).coerceIn(0.0,1.0) else null
    // Legacy complete rides retain their original energy metrics. Incomplete legacy
    // rides do not have recoverable paired numerators; never substitute whole-ride totals.
    private val displayPair get()=ride&&(if(modern)coveredSeconds?.let{it.isFinite()&&it>=1.0&&it<=seconds+0.001}==true else !gpsMissing)
    val usable get()=displayPair&&(!modern||(speedCoverage?:0.0)>=0.8&&(bmsCoverage?:0.0)>=0.8)
    val partialSampling get()=modern&&ride&&!usable
    val estimatedMetrics get()=gpsMissing||(estimatedSeconds?:0.0)>0||partialSampling
    val samplingLabel get()=when{
        kind!=SessionKind.RIDE->null
        partialSampling->"部分采样 · 配对 "+coverageText(speedCoverage)+" · BMS "+coverageText(bmsCoverage)
        estimatedMetrics&&modern->"含估算 / 缺失 · 配对 "+coverageText(speedCoverage)+" · BMS "+coverageText(bmsCoverage)
        estimatedMetrics->"旧记录含缺失"
        else->null
    }
    private fun coverageText(v:Double?)=v?.let{String.format(Locale.US,"%.0f%%",it*100)}?:"—"
    private val validDistance get()=km.isFinite()&&km>=0.1
    val kmPerAh get()=(if(modern)pairedAh else netAh)?.takeIf{displayPair&&validDistance&&it.isFinite()&&it>=0.05}?.let{(km/it).takeIf(Double::isFinite)}
    val ahPerKm get()=kmPerAh?.let{1.0/it}
    // Never use total observed time as moving time when that evidence is absent.
    val averageKmh get()=movingSeconds?.takeIf{displayPair&&km.isFinite()&&km>0&&it.isFinite()&&it>0&&it<=seconds+0.001}?.let{(km*3600/it).takeIf(Double::isFinite)}
    val qualified get()=when(kind){SessionKind.RIDE->seconds>=10&&km>=0.02;SessionKind.CHARGE->seconds>=30}
    val consumption get()=(if(modern)pairedWh else netWh)?.takeIf{displayPair&&validDistance&&it.isFinite()&&it>0}?.let{(it/km).takeIf(Double::isFinite)}
    // Keep the 80% high-confidence gate for historical aggregate/range learning.
    val learningConsumption get()=consumption.takeIf{usable}
}
data class SessionPoint(val id:String,val second:Long,val delta:Int,val temp:Int,val at:Long?=null,val voltage:Double?=null,val current:Double?=null,val power:Double?=null,val speed:Double?=null,val soc:Int?=null,val remaining:Double?=null)
data class SessionCheckpoint(val record:SessionRecord,val point:SessionPoint)

/** One sample per ~second, only fresh BMS data, speed nullable. GPS coordinates are optional and only provided by explicit opt-in. */
class SessionTracker(private val ids:()->String={UUID.randomUUID().toString()}){
    private var last:SessionSample?=null
    private var lastObserved:SessionSample?=null
    private var lastMoving:Long?=null
    private var record:SessionRecord?=null
    private var lastCheckpoint=0.0
    private var speedAnchor:SessionSample?=null
    private var gapWh=0.0
    private var gapAh=0.0
    private fun clearGap(){speedAnchor=null;gapWh=0.0;gapAh=0.0}
    val active get()=record?.takeIf{it.qualified}
    val liveRide get()=record?.takeIf{it.kind==SessionKind.RIDE}
    private fun checkpoint(r:SessionRecord,s:SessionSample)=SessionCheckpoint(r,SessionPoint(r.id,r.seconds.toLong(),s.delta,s.temperature,s.wall,s.voltage,s.current,s.power,s.speed,s.soc,s.remaining))
    fun finish(gap:Boolean=false):SessionCheckpoint? {
        val r=record;val s=lastObserved
        record=null;last=null;lastObserved=null;lastMoving=null;lastCheckpoint=0.0;clearGap()
        return if(r!=null&&r.qualified&&s!=null)checkpoint(r.copy(gapEnd=gap&&r.kind==SessionKind.CHARGE),s) else null
    }
    fun step(input:SessionSample?,keepRide:Boolean=false,trackCharge:Boolean=true):List<SessionCheckpoint>{
        val out=mutableListOf<SessionCheckpoint>()
        val s=input?.takeIf{it.pack.isNotBlank()&&it.power.isFinite()&&it.current.isFinite()&&(it.speed==null||it.speed.isFinite()&&it.speed in 0.0..216.0)}
        // Separate the integration baseline from the last observed checkpoint.
        // Mark a held ride incomplete once, then never bridge the missing interval.
        fun pause(){
            val r=record
            val observed=lastObserved
            if(r!=null&&last!=null){
                val updated=r.copy(gpsMissing=true,evidence=r.evidence?.copy(routeBroken=true))
                record=updated
                if(updated.qualified&&observed!=null)out+=checkpoint(updated,observed)
            }
            last=null;clearGap()
        }
        val prev=lastObserved
        val hardBoundary=s!=null&&prev!=null&&(s.pack!=prev.pack||s.elapsed<=prev.elapsed||s.wall<prev.wall||
            kotlin.math.abs((s.wall-prev.wall)-(s.elapsed-prev.elapsed))>5000)
        if(hardBoundary){finish()?.let(out::add)}
        if(s==null){
            if(keepRide&&record?.kind==SessionKind.RIDE)pause()else finish(gap=true)?.let(out::add)
            return out
        }
        if(!hardBoundary&&prev!=null&&s.elapsed-prev.elapsed>2500){
            if(keepRide&&record?.kind==SessionKind.RIDE)pause()else finish(gap=true)?.let(out::add)
        }
        val moving=s.speed?.let{it>=2.0}==true
        if(moving)lastMoving=s.elapsed
        val prevKind=record?.kind
        val charging=(s.power< -100&&s.current< -1)||(prevKind==SessionKind.CHARGE&&s.power< -10&&s.current< -0.1)
        // Motion takes precedence (including regenerative braking). Stationary ride pauses up to five minutes.
        val kind=when{
            keepRide&&prevKind==SessionKind.RIDE->SessionKind.RIDE
            moving->SessionKind.RIDE
            charging&&s.speed==null&&prevKind==SessionKind.RIDE->null
            charging&&trackCharge->SessionKind.CHARGE
            prevKind==SessionKind.RIDE&&s.speed!=null&&lastMoving?.let{s.elapsed-it<=RideGate.IDLE_MS}==true->SessionKind.RIDE
            else->null
        }
        if(kind!=prevKind){
            val wasMoving=lastMoving
            finish()?.let(out::add)
            lastMoving=wasMoving
            if(kind!=null){
                record=SessionRecord(ids(),s.pack,kind,s.wall,s.wall,startSoc=s.soc,maxDelta=s.delta,maxTemp=s.temperature,maxSpeed=if(kind==SessionKind.RIDE)s.speed?:0.0 else 0.0,gpsMissing=s.speed==null,dischargeAh=0.0,coveredSeconds=0.0,movingSeconds=0.0,pairedWh=0.0,pairedAh=0.0,estimatedSeconds=0.0,startIn=s.cumIn,endIn=s.cumIn,startOut=s.cumOut,endOut=s.cumOut,evidence=SessionEvidence.start(if(kind==SessionKind.RIDE)s else s.copy(fix=null)))
            }
        }else if(kind!=null){
            val r=record
            val p=last
            if(r!=null&&p!=null){
                val dt=(s.elapsed-p.elapsed)/1000.0
                val hours=dt/3600.0
                val discharge=(p.power.coerceAtLeast(0.0)+s.power.coerceAtLeast(0.0))/2*hours
                val charge=((-p.power).coerceAtLeast(0.0)+(-s.power).coerceAtLeast(0.0))/2*hours
                val ah=((-p.current).coerceAtLeast(0.0)+(-s.current).coerceAtLeast(0.0))/2*hours
                val outAh=(p.current.coerceAtLeast(0.0)+s.current.coerceAtLeast(0.0))/2*hours
                var km=0.0;var covered=0.0;var movingTime=0.0;var pairedWh=0.0;var pairedAh=0.0;var estimated=0.0
                var missing=r.gpsMissing||s.speed==null
                if(kind==SessionKind.RIDE){
                    if(p.speed!=null&&s.speed!=null&&p.speedSource==s.speedSource){
                        covered=dt;pairedWh=discharge-charge;pairedAh=outAh-ah
                        if(p.speed>=2.0||s.speed>=2.0){km=(p.speed+s.speed)/2*hours;movingTime=dt}
                        clearGap()
                    }else{
                        missing=true
                        if(p.speed!=null){clearGap();speedAnchor=p}
                        gapWh+=discharge-charge;gapAh+=outAh-ah
                        val anchor=speedAnchor
                        if(anchor!=null&&s.elapsed-anchor.elapsed<=5000&&s.speed!=null&&anchor.speedSource==s.speedSource){
                            covered=(s.elapsed-anchor.elapsed)/1000.0;estimated=covered
                            pairedWh=gapWh;pairedAh=gapAh
                            val startSpeed=anchor.speed!!
                            if(startSpeed>=2.0||s.speed>=2.0){km=(startSpeed+s.speed)/2*covered/3600.0;movingTime=covered}
                            clearGap()
                        }else if(anchor==null||s.elapsed-anchor.elapsed>=5000||s.speed!=null)clearGap()
                    }
                }
                val ev=r.evidence?.let{e->if(kind==SessionKind.RIDE)e.interval(p,s,dt,if(estimated==0.0)km else 0.0,discharge,charge,outAh,ah)else e}?.sample(if(kind==SessionKind.RIDE)s else s.copy(fix=null),p,r.km+km,(r.pairedWh?:0.0)+pairedWh,covered==0.0||estimated>0.0)
                val updated=r.copy(evidence=ev,end=s.wall,seconds=r.seconds+dt,km=r.km+km,dischargeWh=r.dischargeWh+discharge,chargeWh=r.chargeWh+charge,chargeAh=r.chargeAh+ah,dischargeAh=r.dischargeAh?.plus(outAh),endSoc=s.soc,maxDelta=maxOf(r.maxDelta,s.delta),maxTemp=maxOf(r.maxTemp,s.temperature),maxSpeed=maxOf(r.maxSpeed,if(kind==SessionKind.RIDE)s.speed?:0.0 else 0.0),gpsMissing=missing,
                    coveredSeconds=(r.coveredSeconds?:0.0)+covered,movingSeconds=(r.movingSeconds?:0.0)+movingTime,pairedWh=(r.pairedWh?:0.0)+pairedWh,pairedAh=(r.pairedAh?:0.0)+pairedAh,estimatedSeconds=(r.estimatedSeconds?:0.0)+estimated,endIn=s.cumIn?.takeIf{r.endIn!=null&&it>=r.endIn},endOut=s.cumOut?.takeIf{r.endOut!=null&&it>=r.endOut})
                record=updated
                if(updated.qualified&&(lastCheckpoint==0.0||updated.seconds-lastCheckpoint>=15.0)){
                    out+=checkpoint(if(updated.kind==SessionKind.CHARGE)updated.copy(gapEnd=true)else updated,s);lastCheckpoint=updated.seconds
                }
            }else if(r!=null){
                record=r.copy(evidence=r.evidence?.sample(if(kind==SessionKind.RIDE)s else s.copy(fix=null),null,r.km,r.pairedWh?:0.0,true),end=s.wall,endSoc=s.soc,endIn=s.cumIn?.takeIf{r.endIn!=null&&it>=r.endIn},endOut=s.cumOut?.takeIf{r.endOut!=null&&it>=r.endOut},maxDelta=maxOf(r.maxDelta,s.delta),
                    maxTemp=maxOf(r.maxTemp,s.temperature),maxSpeed=maxOf(r.maxSpeed,if(kind==SessionKind.RIDE)s.speed?:0.0 else 0.0))
            }
        }
        last=s;lastObserved=s
        return out
    }
}
data class SessionTotals(val count:Int,val km:Double,val discharged:Double,val returned:Double,val charged:Double,val ah:Double,val completeKm:Double=km,val completeNetWh:Double=discharged-returned){
    val whPerKm get()=if(completeKm>=0.5&&completeNetWh>0)completeNetWh/completeKm else null
}
object SessionStats{
    fun displayRide(pack:String?,live:SessionRecord?,rows:List<SessionRecord>):SessionRecord?{
        if(pack==null)return null
        return live?.takeIf{it.kind==SessionKind.RIDE&&it.pack==pack}?:rows.filter{it.pack==pack&&it.kind==SessionKind.RIDE&&it.qualified}.maxByOrNull{it.start}
    }
    fun combined(rows:List<SessionRecord>,active:SessionRecord?):List<SessionRecord> =
        (listOfNotNull(active)+rows).distinctBy{it.id}.sortedByDescending{it.start}
    fun totals(rows:List<SessionRecord>):SessionTotals {
        val r=rows.filter{it.kind==SessionKind.RIDE};val c=rows.filter{it.kind==SessionKind.CHARGE}
        val complete=r.filter{it.learningConsumption?.let{v->v in 5.0..300.0}==true}
        return SessionTotals(rows.size,r.sumOf{it.km},r.sumOf{it.dischargeWh},r.sumOf{it.chargeWh},c.sumOf{it.chargeWh},c.sumOf{it.chargeAh},complete.sumOf{it.km},complete.sumOf{it.pairedWh?:it.netWh})
    }
    fun day(rows:List<SessionRecord>,now:Long,month:Boolean,zone:ZoneId=ZoneId.systemDefault()):List<SessionRecord>{
        val today=Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return rows.filter{val d=Instant.ofEpochMilli(it.start).atZone(zone).toLocalDate();if(month)d.year==today.year&&d.month==today.month else d==today}
    }
    fun recentConsumption(rows:List<SessionRecord>,pack:String?):Double?{
        if(pack==null)return null
        return recentConsumptionRows(rows.filter{it.pack==pack})
    }
    internal fun recentConsumptionRows(rows:List<SessionRecord>):Double?{
        val chosen=rows.filter{it.kind==SessionKind.RIDE&&it.qualified&&it.km>=0.1&&it.learningConsumption?.let{v->v in 5.0..300.0}==true}.sortedByDescending{it.start}.take(10)
        val km=chosen.sumOf{it.km};val wh=chosen.sumOf{it.pairedWh?:it.netWh}
        return if(km>=3.0&&wh>0)(wh/km).takeIf{it.isFinite()&&it in 5.0..300.0} else null
    }
    fun range(remaining:Double?,consumption:Double?,nominalV:Double=72.0,reserve:Int=10,ratedAh:Double=135.0):Double? =
        RangeReserve.range(remaining,consumption,nominalV,reserve,ratedAh)
    fun csv(rows:List<SessionRecord>):String=buildString{
        appendLine("id,pack,kind,start_iso,end_iso,observed_seconds,distance_km,discharge_Wh,returned_or_charge_Wh,charge_Ah,SOC_start,SOC_end,max_delta_mV,max_temp_C,max_speed_kmh,gps_missing,discharge_Ah,net_Ah,km_per_Ah,Ah_per_km,Wh_per_km,average_moving_kmh,paired_Wh,paired_Ah,paired_seconds,moving_seconds,estimated_seconds,speed_coverage_pct,bms_coverage_pct,range_eligible,net_discharge_Wh,wall_seconds,stationary_paired_seconds,bms_missing_seconds,speed_unpaired_seconds,net_counter_Ah,net_counter_minus_integrated_Ah,realtime_sample_peak_out_W,realtime_sample_peak_in_W,realtime_sample_peak_out_A,realtime_sample_peak_in_A,min_sample_voltage_V,first_sample_remaining_Ah,last_sample_remaining_Ah,speed_sources,source_switches,soc_jumps,route_point_count")
        rows.forEach{r->
            val nums=listOf(r.seconds,r.km,r.dischargeWh,r.chargeWh,r.chargeAh,r.maxSpeed).map{String.format(Locale.US,"%.4f",it)}
            fun f(n:Double?)=n?.let{String.format(Locale.US,"%.4f",it)}?:""
            val time=RideStatistics.time(r);val counter=RideStatistics.counterNet(r)
            appendLine(listOf(r.id,r.pack.takeLast(8),r.kind.name,Instant.ofEpochMilli(r.start),Instant.ofEpochMilli(r.end),nums[0],nums[1],nums[2],nums[3],nums[4],r.startSoc,r.endSoc,r.maxDelta,r.maxTemp,nums[5],r.gpsMissing,f(r.dischargeAh),f(r.netAh),f(r.kmPerAh),f(r.ahPerKm),f(r.consumption),f(r.averageKmh),f(r.pairedWh),f(r.pairedAh),f(r.coveredSeconds),f(r.movingSeconds),f(r.estimatedSeconds),f(r.speedCoverage?.times(100)),f(r.bmsCoverage?.times(100)),r.learningConsumption?.let{it in 5.0..300.0}==true,f(r.netWh),f(time.wall),f(time.stationary),f(time.bmsMissing),f(time.unpaired),f(counter),f(counter?.let{n->r.netAh?.let{n-it}}),f(r.evidence?.outW),f(r.evidence?.inW),f(r.evidence?.outA),f(r.evidence?.inA),f(r.evidence?.minV),f(r.evidence?.firstAh),f(r.evidence?.lastAh),r.evidence?.sources?.sorted()?.joinToString("|")?:"",r.evidence?.sourceSwitches?:"",r.evidence?.socJumps?:"",r.evidence?.route?.size?:"").joinToString(","))
        }
    }
}


