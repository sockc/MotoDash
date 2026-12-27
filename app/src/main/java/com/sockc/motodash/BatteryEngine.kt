package com.sockc.motodash

import kotlin.math.abs
import kotlin.math.roundToInt

enum class BatterySource(val label:String){BMS("BMS 原始"),DASH("Dash 独立估算"),FUSION("智能融合")}
enum class BatteryBasis(val label:String){BMS_SEED("BMS 初始参考"),FULL("手动确认满充"),INTEGRAL("连续积分"),COUNTER("计数恢复"),COUNTER_REFERENCE("计数恢复 · 待验证"),REST_REFERENCE("静置模型参考"),UNKNOWN("缺口未知")}
enum class BatteryConfidence(val label:String){LOW("参考"),MEDIUM("中等"),HIGH("较高"),UNKNOWN("未知")}
data class EngineSample(val wall:Long,val at:Long,val current:Double,val voltage:Double,val soc:Int,val remaining:Double,val capacity:Double,
    val inAh:Double?,val outAh:Double?,val cells:Int,val temp:Int?,val protection:Boolean=false){
    companion object{
        fun from(wall:Long,at:Long,b:Battery)=EngineSample(wall,at,b.current,b.voltage,b.soc,b.remaining,b.capacity,b.counters.chargeAh,b.counters.dischargeAh,b.cells.size,b.temperatures.maxOrNull(),b.protection!=0L)
    }
    val valid get()=wall>0&&at>=0&&current.isFinite()&&abs(current)<=3276.8&&voltage.isFinite()&&voltage in 1.0..200.0&&cells in 1..32&&soc in 0..100
    val hasCounters get()=inAh?.let{it.isFinite()&&it>=0}==true&&outAh?.let{it.isFinite()&&it>=0}==true
}
data class EngineAmounts(val input:Double=0.0,val output:Double=0.0,val inWh:Double=0.0,val outWh:Double=0.0){
    val net get()=input-output
    operator fun plus(o:EngineAmounts)=EngineAmounts(input+o.input,output+o.output,inWh+o.inWh,outWh+o.outWh)
}
data class EngineEvent(val at:Long,val kind:String,val reason:String,val before:Double?,val after:Double?,val input:Double?=null,val output:Double?=null,val previousAt:Long?=null)
data class CapacityEvidence(val start:Long,val end:Long,val ah:Double,val observedAh:Double,val recoveredAh:Double,val rated:Double,val recoveredGaps:Int=0)
data class EngineCycle(val start:Long,val measured:EngineAmounts=EngineAmounts(),val recovered:EngineAmounts=EngineAmounts(),val invalid:Boolean=false,val recoveredGaps:Int=0)
data class CounterWitness(val start:EngineSample,val totals:EngineAmounts=EngineAmounts())
data class EngineRest(val since:Long,val voltage:Double,val temp:Int)
data class RestEvidence(val at:Long,val cycle:Long,val voltage:Double,val temp:Int,val remaining:Double)
data class EngineState(val last:EngineSample,val rated:Double,val remaining:Double?,val basis:BatteryBasis,val confidence:BatteryConfidence,
    val measured:EngineAmounts=EngineAmounts(),val recovered:EngineAmounts=EngineAmounts(),val reference:EngineAmounts=EngineAmounts(),
    val verifiedIn:Boolean=false,val verifiedOut:Boolean=false,val witness:CounterWitness?=null,val cycle:EngineCycle?=null,
    val capacityEvidence:List<CapacityEvidence> = emptyList(),val rest:EngineRest?=null,val restEvidence:List<RestEvidence> = emptyList(),
    val events:List<EngineEvent> = emptyList(),val unknownGaps:Int=0,val sinceFull:Boolean=false){
    val learnedCapacity:Double? get(){
        // Verified observed endpoint pairs only. Counter-recovered cycles are reference evidence, not used to activate the learned capacity.
        val a=capacityEvidence.filter{it.recoveredGaps==0}.takeLast(5).map{it.ah}.sorted()
        if(a.size<2)return null
        val median=if(a.size%2==1)a[a.size/2]else (a[a.size/2-1]+a[a.size/2])/2
        return median.takeIf{a.last()-a.first()<=median*.10}
    }
    val capacity get()=learnedCapacity?:rated
    val soc get()=remaining?.let{(it/capacity*100).coerceIn(0.0,100.0)}
}
data class BatteryDisplay(val remaining:Double?,val capacity:Double?,val soc:Double?,val at:Long?,val source:String,val estimated:Boolean,
    val confidence:BatteryConfidence,val offline:Boolean,val learnedCapacity:Double?=null,val fallbackReason:String?=null,val calibrated:Boolean=false){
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
        return EngineState(s,r,seed(s,r),BatteryBasis.BMS_SEED,BatteryConfidence.LOW,witness=if(s.hasCounters)CounterWitness(s)else null,
            events=listOf(EngineEvent(s.wall,"初始参考","首次读取 BMS Ah；非独立满充基准",null,seed(s,r))))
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
    fun step(old:EngineState?,sample:EngineSample,rated:Double,continuous:Boolean):EngineState?{
        if(!sample.valid)return old
        val r=validRated(rated)
        if(old==null)return initial(sample,r)
        val a=old.last
        if(continuous&&sample.at<=a.at)return old
        // A changed cell count or configured capacity is a new estimation baseline, not a capacity measurement.
        if(a.cells!=sample.cells||abs(old.rated-r)>.01){
            val next=initial(sample,r)
            return event(next.copy(events=old.events,unknownGaps=old.unknownGaps+1),EngineEvent(sample.wall,"基准重建","串数或额定配置变化，旧学习不应用",old.remaining,next.remaining))
        }
        val dt=sample.at-a.at
        val adjacent=continuous&&dt in 1..2500&&sample.wall>=a.wall&&abs((sample.wall-a.wall)-dt)<=2000
        val delta=counters(a,sample)
        val reset=a.hasCounters&&sample.hasCounters&&(sample.inAh!!<a.inAh!!||sample.outAh!!<a.outAh!!)
        var s=old.copy(last=sample)
        if(!adjacent){
            val verified=old.verifiedIn&&old.verifiedOut
            val next=if(delta!=null)bound(old.remaining?.plus(delta.net),old.capacity)else null
            val accepted=next!=null&&delta!=null
            val known=accepted&&verified
            s=s.copy(remaining=if(accepted)next else null,
                basis=if(known)BatteryBasis.COUNTER else if(accepted)BatteryBasis.COUNTER_REFERENCE else BatteryBasis.UNKNOWN,
                confidence=if(known&&old.sinceFull&&old.confidence!=BatteryConfidence.LOW)BatteryConfidence.MEDIUM else if(accepted)BatteryConfidence.LOW else BatteryConfidence.UNKNOWN,
                recovered=if(known)old.recovered+delta!! else old.recovered,reference=if(accepted&&!known)old.reference+delta!! else old.reference,
                verifiedIn=old.verifiedIn&&!reset,verifiedOut=old.verifiedOut&&!reset,
                cycle=old.cycle?.let{if(known)it.copy(recovered=it.recovered+delta!!,recoveredGaps=it.recoveredGaps+1)else it.copy(invalid=true)},
                sinceFull=old.sinceFull&&known,rest=null,witness=if(sample.hasCounters)CounterWitness(sample)else null,
                unknownGaps=old.unknownGaps+if(known)0 else 1)
            s=event(s,EngineEvent(sample.wall,if(known)"离线计数恢复"else if(accepted)"离线计数参考"else "离线缺口未知",
                if(reset)"累计计数回退"else if(known)"双方向实测对账通过；仅恢复 Ah，未知时间/Wh/行程"else if(accepted)"计数尚未双方向验证"else "计数缺失、时间异常或容量越界",
                old.remaining,s.remaining,delta?.input,delta?.output,a.wall))
            return restStep(s,sample,adjacent=false)
        }
        val m=integrate(a,sample)
        var remaining=bound(old.remaining?.plus(m.net),old.capacity)
        val invalid=old.remaining!=null&&remaining==null
        s=s.copy(measured=old.measured+m,remaining=remaining,
            basis=if(invalid||remaining==null)BatteryBasis.UNKNOWN else if(old.basis==BatteryBasis.FULL&&m.input+m.output>0)BatteryBasis.INTEGRAL else old.basis,
            confidence=if(invalid||remaining==null)BatteryConfidence.UNKNOWN else old.confidence,
            cycle=old.cycle?.let{it.copy(measured=it.measured+m)},sinceFull=old.sinceFull)
        if(invalid)s=event(s,EngineEvent(sample.wall,"容量越界","积分超出有效容量范围；等待校准",old.remaining,null))
        if(abs((sample.remaining-a.remaining)-m.net)>.2||abs(sample.soc-a.soc)>=2){
            s=event(s,EngineEvent(sample.wall,"BMS SOC/Ah 修正","仅记录 BMS 跳变，不加入真实充放电",a.remaining,sample.remaining))
        }
        if(reset){
            s=event(s.copy(verifiedIn=false,verifiedOut=false,witness=if(sample.hasCounters)CounterWitness(sample)else null),EngineEvent(sample.wall,"计数回退","取消计数可信资格；连续积分仍有效",old.remaining,s.remaining))
        }else if(!sample.hasCounters){
            s=s.copy(witness=null)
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
        return restStep(s,sample,true)
    }
    private fun restStep(s:EngineState,b:EngineSample,adjacent:Boolean):EngineState{
        val temp=b.temp
        if(abs(b.current)>.3||temp==null||temp !in -20..60||b.protection)return s.copy(rest=null)
        val prior=s.rest.takeIf{adjacent&&it!=null&&abs(it.voltage-b.voltage)<=.02*b.cells&&abs(it.temp-temp)<=2}
        val resting=prior?:EngineRest(b.wall,b.voltage,temp)
        var out=s.copy(rest=resting)
        if(b.wall-resting.since<300000)return out
        // Collect only after a confirmed full anchor and learned endpoint capacity.
        val cycle=s.cycle
        if(s.sinceFull&&cycle!=null&&!cycle.invalid&&s.learnedCapacity!=null&&s.remaining!=null&&
            s.restEvidence.lastOrNull()?.let{b.wall-it.at>=900000}!=false){
            out=out.copy(restEvidence=(s.restEvidence+RestEvidence(b.wall,cycle.start,b.voltage,temp,s.remaining)).takeLast(240))
        }
        // Never learn and correct from the same unresolved gap; need two earlier cycles and agreement.
        if(s.remaining==null&&s.learnedCapacity!=null){
            val matches=s.restEvidence.filter{abs(it.temp-temp)<=3&&abs(it.voltage-b.voltage)<=.01*b.cells&&b.wall-it.at in 0..90L*86400000}
            val byCycle=matches.groupBy{it.cycle}.values.map{v->v.minBy{abs(it.voltage-b.voltage)}.remaining}
            if(byCycle.size>=2&&byCycle.max()-byCycle.min()<=s.capacity*.05){
                val n=bound(byCycle.average(),s.capacity)
                if(n!=null)out=event(out.copy(remaining=n,basis=BatteryBasis.REST_REFERENCE,confidence=BatteryConfidence.LOW),
                    EngineEvent(b.wall,"静置模型参考恢复","两次历史独立锚点周期一致；非实测剩余容量",null,n))
            }
        }
        return out
    }
    /** User verified manufacturer's normal-use endpoints, never requests deep discharge or changes to BMS. */
    fun full(s:EngineState):EngineState?{
        if(s.last.protection||s.last.soc<90||abs(s.last.current)>.3||s.rest?.let{s.last.wall-it.since>=60000}!=true)return null
        return event(s.copy(remaining=s.capacity,basis=BatteryBasis.FULL,confidence=if(s.learnedCapacity!=null)BatteryConfidence.HIGH else BatteryConfidence.MEDIUM,
            cycle=EngineCycle(s.last.wall),sinceFull=true),EngineEvent(s.last.wall,"确认满充锚点","用户确认正常充满；容量采用已学习或配置额定",s.remaining,s.capacity))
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
    fun display(s:EngineState?,raw:Battery?,rawAt:Long?,mode:BatterySource,live:Boolean):BatteryDisplay{
        val freshState=s?.takeIf{!live||rawAt!=null&&abs(rawAt-it.last.wall)<=5000}
        val dash=freshState?.takeIf{it.remaining!=null}
        val fallback=if(mode!=BatterySource.FUSION)null else when{
            raw?.protection?.let{it!=0L}==true->"BMS 保护"
            raw?.soc?.let{it<=10}==true->"BMS 低电量"
            s==null->"尚无独立基准"
            freshState==null->"独立采样过期"
            dash==null->"独立容量未知"
            !dash.sinceFull->"尚未校准满充"
            dash.confidence !in setOf(BatteryConfidence.MEDIUM,BatteryConfidence.HIGH)->"独立可信度不足"
            else->null
        }
        val useDash=mode==BatterySource.DASH||mode==BatterySource.FUSION&&fallback==null
        val learned=s?.learnedCapacity
        if(useDash)return BatteryDisplay(dash?.remaining,dash?.capacity,dash?.soc,dash?.last?.wall,
            if(mode==BatterySource.FUSION)"融合 · "+(dash?.basis?.label?:"无数据") else "Dash · "+(dash?.basis?.label?:"无数据"),true,dash?.confidence?:BatteryConfidence.UNKNOWN,!live,learned,null,dash?.sinceFull==true)
        return BatteryDisplay(raw?.remaining,raw?.capacity,raw?.soc?.toDouble(),rawAt,if(mode==BatterySource.FUSION)"融合 · BMS 参考"+(fallback?.let{" · "+it}?:"") else "BMS 原始",false,BatteryConfidence.LOW,!live,learned,fallback,dash?.sinceFull==true)
    }
}
