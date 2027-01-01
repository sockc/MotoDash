package com.sockc.motodash

import kotlin.math.abs
import kotlin.math.roundToInt

enum class BatterySource(val label:String){BMS("BMS 原始"),DASH("Dash 独立估算"),FUSION("智能融合")}
enum class BatteryBasis(val label:String){BMS_SEED("BMS 初始参考"),FULL("手动确认满充"),INTEGRAL("连续积分"),COUNTER("计数恢复"),COUNTER_REFERENCE("计数恢复 · 待验证"),REST_REFERENCE("静置模型参考"),SOURCE_CHANGE_REFERENCE("来源更换 · 上次估算参考"),UNKNOWN("缺口未知")}
enum class BatteryConfidence(val label:String){LOW("参考"),MEDIUM("中等"),HIGH("较高"),UNKNOWN("未知")}
data class EngineSample(val wall:Long,val at:Long,val current:Double,val voltage:Double,val soc:Int,val remaining:Double,val capacity:Double,
    val inAh:Double?,val outAh:Double?,val cells:Int,val temp:Int?,val protection:Boolean=false,
    val deltaMv:Int?=null,val minMv:Int?=null,val maxMv:Int?=null,val speed:Double?=null,
    val riding:Boolean=false,val charging:Boolean=false,val bootCount:Long?=null){
    companion object{
        fun from(wall:Long,at:Long,b:Battery,speed:Double?=null,riding:Boolean=false,charging:Boolean=false,bootCount:Long?=null)=
            EngineSample(wall,at,b.current,b.voltage,b.soc,b.remaining,b.capacity,b.counters.chargeAh,b.counters.dischargeAh,
                b.cells.size,b.temperatures.maxOrNull(),b.hasProtection||!b.protectionKnown,b.delta,b.cells.minOrNull(),b.cells.maxOrNull(),
                speed?.takeIf{it.isFinite()&&it>=0},riding,charging,bootCount)
    }
    val valid get()=wall>0&&at>=0&&current.isFinite()&&abs(current)<=3276.8&&voltage.isFinite()&&voltage in 1.0..200.0&&
        cells in 1..32&&soc in 0..100&&remaining.isFinite()&&remaining in 0.0..1000.0&&capacity.isFinite()&&capacity in 0.0..1000.0&&
        listOf(inAh,outAh).all{it==null||it.isFinite()&&it>=0}&&speed?.let{it.isFinite()&&it>=0}!=false&&
        deltaMv?.let{it>=0}!=false&&minMv?.let{it in 0..10000}!=false&&maxMv?.let{it in 0..10000}!=false&&bootCount?.let{it>=0}!=false
    val hasCounters get()=inAh?.let{it.isFinite()&&it>=0}==true&&outAh?.let{it.isFinite()&&it>=0}==true
}
/** Proof applies to these exact endpoints, not to a previous counter-calibration flag.
 * Unknown boot identity is acceptable only when the caller has uninterrupted live provenance. */
object EngineGapClock {
    fun proven(beforeWall:Long,beforeElapsed:Long,beforeBoot:Long?,afterWall:Long,afterElapsed:Long,afterBoot:Long?,continuous:Boolean):Boolean {
        if(beforeWall<=0||afterWall<=beforeWall||beforeElapsed<0||afterElapsed<=beforeElapsed)return false
        if(beforeBoot!=null&&afterBoot!=null&&beforeBoot!=afterBoot)return false
        val sameBoot=beforeBoot!=null&&beforeBoot==afterBoot
        return (continuous||sameBoot)&&abs((afterWall-beforeWall)-(afterElapsed-beforeElapsed))<=2000
    }
}
data class EngineAmounts(val input:Double=0.0,val output:Double=0.0,val inWh:Double=0.0,val outWh:Double=0.0){
    val net get()=input-output
    operator fun plus(o:EngineAmounts)=EngineAmounts(input+o.input,output+o.output,inWh+o.inWh,outWh+o.outWh)
}
enum class EngineContext(val label:String){RIDE("骑行"),RIDE_STOP("骑行中停车"),CHARGE("充电中"),STATIC("静置/停车"),INPUT("充入 · 来源未知"),OUTPUT("放出 · 状态未知"),UNKNOWN("状态未知"),OFFLINE("离线缺口")}
enum class EngineJumpKind(val label:String){SOC_ONLY("SOC 跳变"),AH_ONLY("Ah 跳变"),BOTH("SOC/Ah 同时跳变")}
enum class EngineJumpClass(val label:String){
    PROBABLE_CORRECTION("疑似容量修正"),SOC_CALIBRATION("SOC 修正（Ah 基本不变）"),COUNTER_RESET("累计计数回退"),
    CONSISTENT("与实际计数相符"),PROTECTED("存在 BMS 保护 · 独立核验"),UNKNOWN("证据不足")
}
data class EngineJumpEvidence(val before:EngineSample,val after:EngineSample,val kind:EngineJumpKind,val classification:EngineJumpClass,
    val context:EngineContext,val integratedAh:Double?,val counterNet:Double?,val independentBefore:Double?,val independentAfter:Double?,
    val voltageStable:Boolean,val deltaStable:Boolean?,val temperatureStable:Boolean?){
    val deltaAh get()=after.remaining-before.remaining
    val residualAh get()=integratedAh?.let{deltaAh-it}
    val correctionAh get()=residualAh?.takeIf{classification==EngineJumpClass.PROBABLE_CORRECTION}
    val confidence get()=when(classification){
        EngineJumpClass.PROBABLE_CORRECTION->if(voltageStable&&deltaStable!=false&&temperatureStable!=false)BatteryConfidence.MEDIUM else BatteryConfidence.LOW
        EngineJumpClass.SOC_CALIBRATION,EngineJumpClass.CONSISTENT,EngineJumpClass.COUNTER_RESET->BatteryConfidence.MEDIUM
        else->BatteryConfidence.UNKNOWN
    }
    val reason get()=classification.label+" · "+context.label+" · "+if(voltageStable)"电压稳定（辅助证据）" else "电压变化/负载影响待核对"
}
data class EngineEvent(val at:Long,val kind:String,val reason:String,val before:Double?,val after:Double?,val input:Double?=null,val output:Double?=null,val previousAt:Long?=null,
    val jump:EngineJumpEvidence?=null)
data class CapacityEvidence(val start:Long,val end:Long,val ah:Double,val observedAh:Double,val recoveredAh:Double,val rated:Double,val recoveredGaps:Int=0,val detector:DetectorCapacityLink?=null)
data class EngineCycle(val start:Long,val measured:EngineAmounts=EngineAmounts(),val recovered:EngineAmounts=EngineAmounts(),val invalid:Boolean=false,val recoveredGaps:Int=0,val detectorStart:DetectorAnchor?=null)
data class CounterWitness(val start:EngineSample,val totals:EngineAmounts=EngineAmounts())
data class EngineRest(val since:Long,val voltage:Double,val temp:Int,val sinceElapsed:Long?=null,val deltaMv:Int?=null)
data class RestEvidence(val at:Long,val cycle:Long,val voltage:Double,val temp:Int,val remaining:Double,val capacity:Double?=null,
    val qualified:Boolean=false,val restMs:Long?=null,val deltaMv:Int?=null)
data class EngineState(val last:EngineSample,val rated:Double,val remaining:Double?,val basis:BatteryBasis,val confidence:BatteryConfidence,
    val measured:EngineAmounts=EngineAmounts(),val recovered:EngineAmounts=EngineAmounts(),val reference:EngineAmounts=EngineAmounts(),
    val verifiedIn:Boolean=false,val verifiedOut:Boolean=false,val witness:CounterWitness?=null,val cycle:EngineCycle?=null,
    val capacityEvidence:List<CapacityEvidence> = emptyList(),val rest:EngineRest?=null,val restEvidence:List<RestEvidence> = emptyList(),
    val events:List<EngineEvent> = emptyList(),val unknownGaps:Int=0,val sinceFull:Boolean=false,
    val lastFullAt:Long?=null,val correctionSteps:Long=0,val correctionNetAh:Double=0.0){
    // Being numerically available is not proof that a reference is a calibrated estimate.
    val anchoredEstimate get()=remaining!=null&&sinceFull&&confidence in setOf(BatteryConfidence.MEDIUM,BatteryConfidence.HIGH)&&
        basis in setOf(BatteryBasis.FULL,BatteryBasis.INTEGRAL,BatteryBasis.COUNTER)
    val referenceOnly get()=remaining!=null&&!anchoredEstimate
    val qualifiedRestCycles get()=restEvidence.filter{it.qualified}.map{it.cycle}.distinct().size
    val latestFull get()=lastFullAt?:events.lastOrNull{it.kind=="确认满充锚点"}?.at?:cycle?.start
    val learnedCapacity:Double? get(){
        // Verified observed endpoint pairs only. Counter-recovered cycles are reference evidence, not used to activate the learned capacity.
        // A recovered amount cannot qualify even if an older record lost its gap count.
        // Only independent, nonoverlapping confirmed endpoint cycles vote, once each.
        val eligible=capacityEvidence.filter{it.recoveredGaps==0&&it.recoveredAh==0.0&&it.start>0&&it.end>it.start&&
            it.rated==rated&&it.ah.isFinite()&&it.ah in rated*.5..rated*1.5&&
            it.observedAh.isFinite()&&abs(it.ah-it.observedAh)<=.000001}
            .distinctBy{it.start to it.end}.sortedByDescending{it.end}
        val independent=mutableListOf<CapacityEvidence>()
        for(e in eligible)if(independent.none{it.start<e.end&&it.end>e.start})independent+=e
        val a=independent.take(5).map{it.ah}.sorted()
        if(a.size<2)return null
        val median=if(a.size%2==1)a[a.size/2]else (a[a.size/2-1]+a[a.size/2])/2
        return median.takeIf{a.last()-a.first()<=median*.10}
    }
    val capacity get()=learnedCapacity?:rated
    val soc get()=remaining?.let{(it/capacity*100).coerceIn(0.0,100.0)}
}
data class BatteryDisplay(val remaining:Double?,val capacity:Double?,val soc:Double?,val at:Long?,val source:String,val estimated:Boolean,
    val confidence:BatteryConfidence,val offline:Boolean,val learnedCapacity:Double?=null,val fallbackReason:String?=null,val calibrated:Boolean=false){
    val independentReference get()=estimated&&remaining!=null&&(!calibrated||confidence !in setOf(BatteryConfidence.MEDIUM,BatteryConfidence.HIGH))
    val roundedSoc get()=soc?.roundToInt()?.coerceIn(0,100)
    fun reserveCapacity(p:RidePreferences)=RangeReserve.capacity(p.ratedAh,learnedCapacity)
    fun usableWh(p:RidePreferences)=RangeReserve.usableWh(remaining,reserveCapacity(p),p.nominalV,p.reserve)
    fun range(consumption:Double?,p:RidePreferences)=RangeReserve.range(remaining,consumption,p.nominalV,p.reserve,reserveCapacity(p))
}
object BatteryEngine{
    private fun seed(s:EngineSample,rated:Double)=s.remaining.takeIf{it.isFinite()&&it in 0.0..rated}
    private fun event(s:EngineState,e:EngineEvent)=s.copy(events=(s.events+e).takeLast(120))
    private fun validRated(r:Double)=r.takeIf{it.isFinite()&&it in 1.0..1000.0}?:135.0
    fun initial(s:EngineSample,rated:Double):EngineState{
        val r=validRated(rated)
        val initial=seed(s,r)
        return EngineState(s,r,initial,if(initial!=null)BatteryBasis.BMS_SEED else BatteryBasis.UNKNOWN,
            if(initial!=null)BatteryConfidence.LOW else BatteryConfidence.UNKNOWN,witness=if(s.hasCounters)CounterWitness(s)else null,
            events=listOf(EngineEvent(s.wall,"初始参考","首次读取 BMS Ah；非独立满充基准",null,initial)))
    }
    private fun bound(n:Double?,c:Double)=n?.takeIf{it.isFinite()&&it>=-0.05&&it<=c+.05}?.coerceIn(0.0,c)
    private fun integrate(a:EngineSample,b:EngineSample):EngineAmounts{
        val h=(b.at-a.at)/3600000.0
        fun split(x:Double,y:Double):Pair<Double,Double>{
            if(x*y>=0)return ((maxOf(0.0,-x)+maxOf(0.0,-y))/2*h) to ((maxOf(0.0,x)+maxOf(0.0,y))/2*h)
            val fraction=abs(x)/(abs(x)+abs(y))
            return if(x<0) abs(x)*fraction*h/2 to y*(1-fraction)*h/2 else abs(y)*(1-fraction)*h/2 to x*fraction*h/2
        }
        val (i,o)=split(a.current,b.current);val (iw,ow)=split(a.current*a.voltage,b.current*b.voltage)
        return EngineAmounts(i,o,iw,ow)
    }
    private fun counters(a:EngineSample,b:EngineSample):EngineAmounts?{
        val d=CounterReconciliation.between(a.wall,b.wall,a.inAh,a.outAh,b.inAh,b.outAh)?:return null
        return EngineAmounts(d.input,d.output)
    }
    private fun agrees(a:Double,b:Double)=abs(a-b)<=maxOf(.05,a*.08)
    private fun context(b:EngineSample,adjacent:Boolean):EngineContext=when{
        !adjacent->EngineContext.OFFLINE
        b.riding||b.speed?.let{it>=2}==true->if(b.speed?.let{it<=1}==true)EngineContext.RIDE_STOP else EngineContext.RIDE
        b.charging&&b.current<-.1->EngineContext.CHARGE
        abs(b.current)<=.3->if(b.speed?.let{it<=1}==true)EngineContext.STATIC else EngineContext.UNKNOWN
        b.current<0->EngineContext.INPUT
        b.current>0->EngineContext.OUTPUT
        else->EngineContext.UNKNOWN
    }
    private fun jump(s:EngineState,a:EngineSample,b:EngineSample,measured:EngineAmounts?,counter:EngineAmounts?,reset:Boolean,oldRemaining:Double?):EngineState{
        val delta=b.remaining-a.remaining
        val m=measured?.net
        val c=counter?.net
        val socChanged=abs(b.soc-a.soc)>=2
        val ahChanged=abs(delta)>.1&&(m?.let{abs(delta-it)>.2}?:c?.let{abs(delta-it)>.2}?:true)
        // A normal SOC rise/fall across a gap is not a detected jump. Only observe a
        // divergent/unknown endpoint, SOC-only change or a counter reset as available evidence.
        if(m==null&&c!=null&&!reset&&abs(delta)>.1&&abs(delta-c)<=.2)return s
        if(!socChanged&&!ahChanged)return s
        val kind=when{socChanged&&ahChanged->EngineJumpKind.BOTH;socChanged->EngineJumpKind.SOC_ONLY;else->EngineJumpKind.AH_ONLY}
        // Voltage is deliberately only supporting evidence: ordinary load sag and relaxation are not a measured Ah change.
        val voltageStable=abs(b.voltage-a.voltage)<=.003*b.cells
        val deltaStable=if(a.deltaMv!=null&&b.deltaMv!=null)abs(b.deltaMv-a.deltaMv)<=10 else null
        val tempStable=if(a.temp!=null&&b.temp!=null)abs(b.temp-a.temp)<=2 else null
        val cls=when{
            a.protection||b.protection->EngineJumpClass.PROTECTED
            reset->EngineJumpClass.COUNTER_RESET
            m==null->EngineJumpClass.UNKNOWN
            socChanged&&abs(delta)<=.1&&abs(delta-m)<=.1->EngineJumpClass.SOC_CALIBRATION
            c==null||abs(c-m)>maxOf(.03,abs(m)*.1)||counter==null||measured==null||
                abs(counter.input-measured.input)>maxOf(.03,measured.input*.1)||abs(counter.output-measured.output)>maxOf(.03,measured.output*.1)->EngineJumpClass.UNKNOWN
            abs(delta-m)>.2&&abs(delta)>.1->EngineJumpClass.PROBABLE_CORRECTION
            abs(delta-m)<=.2->EngineJumpClass.CONSISTENT
            else->EngineJumpClass.UNKNOWN
        }
        val e=EngineJumpEvidence(a,b,kind,cls,context(b,measured!=null),m,c,oldRemaining,s.remaining,voltageStable,deltaStable,tempStable)
        val residue=e.correctionAh
        val eventKind=when(cls){
            EngineJumpClass.PROBABLE_CORRECTION,EngineJumpClass.SOC_CALIBRATION->"BMS SOC/Ah 修正"
            EngineJumpClass.CONSISTENT->"BMS SOC 变化 · 实测相符"
            EngineJumpClass.COUNTER_RESET->"BMS 容量变化 · 计数重置"
            EngineJumpClass.PROTECTED->"BMS 容量变化 · 保护状态"
            EngineJumpClass.UNKNOWN->"BMS 容量变化 · 待核对"
        }
        return event(s.copy(correctionSteps=s.correctionSteps+if(residue!=null)1 else 0,correctionNetAh=s.correctionNetAh+(residue?:0.0)),
            EngineEvent(b.wall,eventKind,e.reason+"；不作为真实充放电",a.remaining,b.remaining,counter?.input,counter?.output,a.wall,e))
    }
    fun step(old:EngineState?,sample:EngineSample,rated:Double,continuous:Boolean):EngineState?{
        if(!sample.valid)return old
        val r=validRated(rated)
        if(old==null)return initial(sample,r)
        val a=old.last
        val sameBoot=a.bootCount!=null&&sample.bootCount!=null&&a.bootCount==sample.bootCount
        val differentBoot=a.bootCount!=null&&sample.bootCount!=null&&a.bootCount!=sample.bootCount
        if(sample==a||!differentBoot&&(continuous||sameBoot)&&sample.at<=a.at)return old
        // Equal clocks with different values cannot establish a new interval, even for legacy checkpoints.
        if(!differentBoot&&sample.wall==a.wall&&sample.at==a.at)return old
        // A changed cell count or configured capacity is a new estimation baseline, not a capacity measurement.
        if(a.cells!=sample.cells||abs(old.rated-r)>.01){
            val next=initial(sample,r)
            return event(next.copy(events=old.events,unknownGaps=old.unknownGaps+1,correctionSteps=old.correctionSteps,correctionNetAh=old.correctionNetAh,lastFullAt=old.latestFull),EngineEvent(sample.wall,"基准重建","串数或额定配置变化，旧学习不应用",old.remaining,next.remaining))
        }
        val dt=sample.at-a.at
        val adjacent=continuous&&!differentBoot&&dt in 1..2500
        // Adjacent physical observations in one live session use elapsed time only. A wall
        // adjustment invalidates counter-gap/witness duration, not observed current integration.
        // A persisted boot-count allows comparing elapsed and wall clocks after app process
        // restart. A changed/partially known boot can only establish a bounded counter reference.
        val wallDt=sample.wall-a.wall
        val clocksAgree=dt>0&&wallDt>0&&abs(wallDt-dt)<=2000
        val clockCheckRequired=(continuous&&!differentBoot)||sameBoot
        val timeConsistent=wallDt>0&&(!clockCheckRequired||clocksAgree)
        // A legacy / unavailable boot count is not proof of a shared monotonic epoch
        // across a process restart. Preserve older checkpoints, but restore only a bounded
        // low-confidence reference unless the service remained continuous or boot matches.
        val provenGapClock=EngineGapClock.proven(a.wall,a.at,a.bootCount,sample.wall,sample.at,sample.bootCount,continuous)
        val delta=if(timeConsistent)counters(a,sample)else null
        val reset=a.hasCounters&&sample.hasCounters&&(sample.inAh!!<a.inAh!!||sample.outAh!!<a.outAh!!)
        var s=old.copy(last=sample)
        if(!adjacent){
            val verified=old.verifiedIn&&old.verifiedOut&&provenGapClock
            val next=if(delta!=null)bound(old.remaining?.plus(delta.net),old.capacity)else null
            val accepted=next!=null&&delta!=null
            val known=accepted&&verified
            s=s.copy(remaining=if(accepted)next else null,
                basis=if(known)BatteryBasis.COUNTER else if(accepted)BatteryBasis.COUNTER_REFERENCE else BatteryBasis.UNKNOWN,
                confidence=if(known&&old.sinceFull&&old.confidence in setOf(BatteryConfidence.MEDIUM,BatteryConfidence.HIGH))BatteryConfidence.MEDIUM else if(accepted)BatteryConfidence.LOW else BatteryConfidence.UNKNOWN,
                recovered=if(known)old.recovered+delta!! else old.recovered,reference=if(accepted&&!known)old.reference+delta!! else old.reference,
                // Historical counter qualification must not survive an unproved interval.
                verifiedIn=old.verifiedIn&&provenGapClock&&!reset&&delta!=null,verifiedOut=old.verifiedOut&&provenGapClock&&!reset&&delta!=null,
                cycle=old.cycle?.let{if(known)it.copy(recovered=it.recovered+delta!!,recoveredGaps=it.recoveredGaps+1)else it.copy(invalid=true)},
                sinceFull=old.sinceFull&&known,rest=null,witness=if(sample.hasCounters)CounterWitness(sample)else null,
                unknownGaps=old.unknownGaps+if(known)0 else 1)
            s=event(s,EngineEvent(sample.wall,if(known)"离线计数恢复"else if(accepted)"离线计数参考"else "离线缺口未知",
                when{
                    reset->"累计计数回退"
                    known->"双方向实测对账及时间基准通过；仅恢复 Ah，未知时间/Wh/行程"
                    accepted&&!provenGapClock->"重启或计时基准未确认；仅计数参考 Ah"
                    accepted->"计数尚未双方向验证"
                    clockCheckRequired&&!clocksAgree->"同一启动周期时间基准不一致；不恢复容量"
                    else->"计数缺失、时间异常或容量越界"
                },
                old.remaining,s.remaining,delta?.input,delta?.output,a.wall))
            s=jump(s,a,sample,null,delta,reset,old.remaining)
            return restStep(s,sample,adjacent=false)
        }
        val m=integrate(a,sample)
        val remaining=bound(old.remaining?.plus(m.net),old.capacity)
        val invalid=old.remaining!=null&&remaining==null
        s=s.copy(measured=old.measured+m,remaining=remaining,
            basis=if(invalid||remaining==null)BatteryBasis.UNKNOWN else if(old.basis==BatteryBasis.FULL&&m.input+m.output>0)BatteryBasis.INTEGRAL else old.basis,
            confidence=if(invalid||remaining==null)BatteryConfidence.UNKNOWN else old.confidence,
            cycle=old.cycle?.let{it.copy(measured=it.measured+m)},sinceFull=old.sinceFull)
        if(invalid)s=event(s,EngineEvent(sample.wall,"容量越界","积分超出有效容量范围；等待校准",old.remaining,null))
        s=jump(s,a,sample,m,delta,reset,old.remaining)
        if(reset){
            s=event(s.copy(verifiedIn=false,verifiedOut=false,witness=if(sample.hasCounters)CounterWitness(sample)else null),EngineEvent(sample.wall,"计数回退","取消计数可信资格；连续积分仍有效",old.remaining,s.remaining))
        }else if(!timeConsistent){
            s=event(s.copy(verifiedIn=false,verifiedOut=false,witness=if(sample.hasCounters)CounterWitness(sample)else null,
                cycle=s.cycle?.copy(invalid=true),rest=null),
                EngineEvent(sample.wall,"时间基准变化","单调时间连续积分保留；计数对账及端点周期时间重新核验",old.remaining,s.remaining,previousAt=a.wall))
        }else if(!sample.hasCounters){
            s=s.copy(witness=null,verifiedIn=false,verifiedOut=false)
        }else{
            val w=old.witness
            if(w==null)s=s.copy(witness=CounterWitness(sample))
            else{
                val totals=w.totals+m
                val elapsed=sample.wall-w.start.wall
                if(elapsed>=60000&&totals.input+totals.output>=1.0||elapsed>=3600000){
                    val cd=counters(w.start,sample)
                    val inGood=cd!=null&&agrees(totals.input,cd.input)
                    val outGood=cd!=null&&agrees(totals.output,cd.output)
                    s=s.copy(verifiedIn=inGood&&(old.verifiedIn||totals.input>=1),verifiedOut=outGood&&(old.verifiedOut||totals.output>=1),witness=CounterWitness(sample))
                    if((old.verifiedIn&&!s.verifiedIn)||(old.verifiedOut&&!s.verifiedOut))
                        s=event(s,EngineEvent(sample.wall,"计数对账失败","取消计数可信资格",old.remaining,s.remaining,cd?.input,cd?.output))
                }else s=s.copy(witness=w.copy(totals=totals))
            }
        }
        return restStep(s,sample,timeConsistent)
    }
    private fun restStep(s:EngineState,b:EngineSample,adjacent:Boolean):EngineState{
        val temp=b.temp
        if(abs(b.current)>.3||temp==null||temp !in -20..60||b.protection||b.riding||b.charging||
            b.speed?.let{it>1}==true||b.deltaMv?.let{it>50}==true)return s.copy(rest=null)
        val prior=s.rest.takeIf{adjacent&&it!=null&&it.sinceElapsed!=null&&b.at>=it.sinceElapsed&&
            abs(it.voltage-b.voltage)<=.003*b.cells&&abs(it.temp-temp)<=2&&
            (it.deltaMv==null||b.deltaMv==null||abs(it.deltaMv-b.deltaMv)<=10)}
        val resting=prior?:EngineRest(b.wall,b.voltage,temp,b.at,b.deltaMv)
        var out=s.copy(rest=resting)
        val rested=b.at-(resting.sinceElapsed?:b.at)
        if(rested<300000)return out
        // Learn only from a full anchor and uninterrupted measured integration, never from an unresolved or recovered gap.
        // Nominal capacity remains a configured reference until two user-confirmed endpoint cycles agree.
        val cycle=s.cycle
        if(s.sinceFull&&cycle!=null&&!cycle.invalid&&cycle.recoveredGaps==0&&s.remaining!=null&&
            s.confidence in setOf(BatteryConfidence.MEDIUM,BatteryConfidence.HIGH)&&
            s.restEvidence.lastOrNull()?.let{b.wall-it.at>=900000}!=false){
            out=out.copy(restEvidence=(s.restEvidence+RestEvidence(b.wall,cycle.start,b.voltage,temp,s.remaining,s.capacity,true,rested,b.deltaMv)).takeLast(240))
        }
        // Only reconstruct a separately labelled low-confidence reference when the independent estimate is unknown.
        // Two independently anchored earlier cycles must agree at similar temperature/voltage/capacity. Never overwrite a valid estimate.
        if(s.remaining==null){
            val matches=s.restEvidence.filter{
                it.qualified&&it.cycle!=cycle?.start&&it.capacity?.let{c->abs(c-s.capacity)<=s.capacity*.05}==true&&
                    abs(it.temp-temp)<=3&&abs(it.voltage-b.voltage)<=.003*b.cells&&b.wall-it.at in 0..90L*86400000&&
                    (it.deltaMv==null||b.deltaMv==null||abs(it.deltaMv-b.deltaMv)<=10)
            }
            val byCycle=matches.groupBy{it.cycle}.values.map{v->v.minBy{abs(it.voltage-b.voltage)}.remaining}
            if(byCycle.size>=2&&byCycle.max()-byCycle.min()<=s.capacity*.05){
                val n=bound(byCycle.average(),s.capacity)
                if(n!=null)out=event(out.copy(remaining=n,basis=BatteryBasis.REST_REFERENCE,confidence=BatteryConfidence.LOW,sinceFull=false),
                    EngineEvent(b.wall,"静置模型参考恢复","两次历史独立锚点周期一致；非实测剩余容量",null,n))
            }
        }
        return out
    }
    /** User verified manufacturer's normal-use endpoints, never requests deep discharge or changes to BMS. */
    fun full(s:EngineState):EngineState?{
        if(s.last.protection||s.last.soc<90||abs(s.last.current)>.3||s.rest?.let{s.last.wall-it.since>=60000}!=true)return null
        return event(s.copy(remaining=s.capacity,basis=BatteryBasis.FULL,confidence=if(s.learnedCapacity!=null)BatteryConfidence.HIGH else BatteryConfidence.MEDIUM,
            cycle=EngineCycle(s.last.wall),sinceFull=true,lastFullAt=s.last.wall),EngineEvent(s.last.wall,"确认满充锚点","用户确认正常充满；容量采用已学习或配置额定",s.remaining,s.capacity))
    }
    fun lower(s:EngineState):EngineState?{
        val cycle=s.cycle?:return null
        if(cycle.invalid||!s.sinceFull||s.last.protection||abs(s.last.current)>.3||s.rest?.let{s.last.wall-it.since>=60000}!=true)return null
        val observed=cycle.measured.output-cycle.measured.input
        val recovered=cycle.recovered.output-cycle.recovered.input
        val net=observed+recovered
        if(net !in s.rated*.5..s.rated*1.5||s.last.wall-cycle.start<1800000)return null
        // One sample per distinct endpoint cycle; no BMS SOC denominator. Gaps are explicitly reference only.
        val evidence=CapacityEvidence(cycle.start,s.last.wall,net,observed,cycle.recovered.input+cycle.recovered.output,s.rated,cycle.recoveredGaps)
        val next=s.copy(capacityEvidence=(s.capacityEvidence+evidence).takeLast(20),cycle=null,sinceFull=false,
            remaining=0.0,basis=BatteryBasis.INTEGRAL,confidence=BatteryConfidence.MEDIUM)
        return event(next,EngineEvent(s.last.wall,"确认正常使用下限","本次可用容量 "+net+" Ah；用户确认端点，不等于化学满容量",s.remaining,0.0))
    }
    /** Preserve the last admitted state while invalidating the interval's proof.
     * The next accepted observation is a new gap, never continuous integration. */
    fun invalidateInterval(s:EngineState):EngineState=s.copy(verifiedIn=false,verifiedOut=false,witness=null,rest=null,
        cycle=s.cycle?.copy(invalid=true))
    fun display(s:EngineState?,raw:Battery?,rawAt:Long?,mode:BatterySource,live:Boolean):BatteryDisplay{
        val freshState=s?.takeIf{!live||rawAt!=null&&abs(rawAt-it.last.wall)<=5000}
        val dash=freshState?.takeIf{it.remaining!=null}
        val safety=when{
            raw?.protection?.let{it!=0L}==true->"BMS 保护"
            raw?.soc?.let{it<=10}==true->"BMS 低电量"
            else->null
        }
        val fallback=if(mode!=BatterySource.FUSION)safety else when{
            safety!=null->safety
            s==null->"尚无独立基准"
            freshState==null->"独立采样过期"
            dash==null->"独立容量未知"
            !dash.sinceFull->"尚未校准满充"
            !dash.anchoredEstimate->"独立可信度不足"
            else->null
        }
        val useDash=(mode==BatterySource.DASH&&safety==null)||mode==BatterySource.FUSION&&fallback==null
        val learned=s?.learnedCapacity
        if(useDash)return BatteryDisplay(dash?.remaining,dash?.capacity,dash?.soc,dash?.last?.wall,
            if(mode==BatterySource.FUSION)"融合 · "+(dash?.basis?.label?:"无数据") else when{
                dash==null->"Dash · 无有效估算"
                dash.referenceOnly->"Dash 独立参考 · "+dash.basis.label
                else->"Dash · "+dash.basis.label
            },true,dash?.let{if(it.referenceOnly)BatteryConfidence.LOW else it.confidence}?:BatteryConfidence.UNKNOWN,!live,learned,null,dash?.anchoredEstimate==true)
        return BatteryDisplay(raw?.remaining,raw?.capacity,raw?.soc?.toDouble(),rawAt,if(mode==BatterySource.FUSION)"融合 · BMS 参考"+(fallback?.let{" · "+it}?:"") else if(mode==BatterySource.DASH&&safety!=null)"BMS 安全优先 · "+safety else "BMS 原始",false,BatteryConfidence.LOW,!live,learned,fallback,dash?.anchoredEstimate==true)
    }
}
