package com.sockc.motodash

import kotlin.math.abs
import kotlin.math.max

internal enum class CorrectionClass(val label:String){
    CAPACITY("疑似容量修正"),SOC_ONLY("SOC 修正（Ah 基本不变）"),COUNTER_RESET("累计计数回退 / 重置"),
    CONSISTENT("容量变化与积分相符"),UNKNOWN("容量变化 · 证据不足")
}
internal enum class CorrectionState(val label:String){
    RIDE("骑行会话内"),RIDE_STOP("骑行会话内 · 静止样本"),
    CHARGE("充入会话内"),CHARGE_IDLE("充入会话内 · 近零电流"),
    AFTER_RIDE("骑行结束后"),AFTER_CHARGE("充入结束后"),
    REST("静置样本"),LOW_UNKNOWN("近零电流 · 状态未知"),
    INPUT("充入样本 · 来源未确认"),OUTPUT("放电样本 · 状态未知"),UNKNOWN("状态未知 / 离线缺口")
}
internal enum class CorrectionVoltageEvidence(val label:String){
    STABLE_NEAR_ZERO("近零电流、相邻端电压稳定"),
    STABLE_LOAD("电流条件相近、端电压稳定"),
    LOAD_CHANGE("电流变化，端电压受负载/充入影响"),
    VOLTAGE_CHANGE("端电压变化，不能独立判断容量"),
    UNKNOWN("电压辅助证据不足")
}
internal data class CorrectionEvidence(val classification:CorrectionClass,val voltage:CorrectionVoltageEvidence,
    val integrated:Double?,val counterNet:Double?,val residual:Double?){
    val counterAgrees:Boolean get()=integrated!=null&&counterNet!=null&&abs(counterNet-integrated)<=max(.03,abs(integrated)*.1)
    val confidenceLabel:String get()=when{
        classification==CorrectionClass.COUNTER_RESET->"计数器回退证据"
        classification==CorrectionClass.CAPACITY&&counterAgrees->"积分与计数交叉核验 · 疑似修正"
        classification==CorrectionClass.CONSISTENT&&counterAgrees->"积分与计数相符"
        classification==CorrectionClass.SOC_ONLY->"相邻 SOC/Ah 变化 · 非容量证明"
        else->"证据不足 · 原因未知"
    }
    val summary:String get()=confidenceLabel+" · "+voltage.label+"（电压仅作参考）"
}
internal data class CorrectionContext(val state:CorrectionState,val session:SessionRecord?=null){
    val key get()=state.name+"|"+(session?.id?:"")
}
internal object CapacityCorrection {
    const val GROUP_GAP=120000L
    const val GROUP_SPAN=600000L
    fun jumpLabel(p:BatteryLogPoint)=p.event in setOf("SOC/Ah 跳变","SOC 跳变","Ah 异常")
    fun nearZero(p:BatteryLogPoint)=p.current.isFinite()&&abs(p.current)<=0.2&&abs(p.power.toLong())<=20L
    fun monotonic(a:BatteryLogPoint,b:BatteryLogPoint)=listOf(a.cumIn to b.cumIn,a.cumOut to b.cumOut).all{(x,y)->x!=null&&y!=null&&x.isFinite()&&y.isFinite()&&y>=x}
    fun counterNet(a:BatteryLogPoint,b:BatteryLogPoint):Double?=if(monotonic(a,b)) (b.cumIn!!-a.cumIn!!)-(b.cumOut!!-a.cumOut!!) else null
    fun sameCounter(a:BatteryLogPoint,b:BatteryLogPoint)=monotonic(a,b)&&abs(b.cumIn!!-a.cumIn!!)<=.001000001&&abs(b.cumOut!!-a.cumOut!!)<=.001000001
    fun integrated(a:BatteryLogPoint,b:BatteryLogPoint):Double?{
        if(b.at-a.at !in 1..2500L||!a.current.isFinite()||!b.current.isFinite())return null
        val stored=b.integratedAh?.takeIf{it.isFinite()}?:return null
        val fromCurrent=-(a.current+b.current)/2*(b.at-a.at)/3600000.0
        return stored.takeIf{abs(it-fromCurrent)<=max(.02,abs(fromCurrent)*.1)}
    }
    /** Auxiliary voltage continuity, never an OCV→Ah conversion. A stable voltage alone
     * cannot identify a correction; changing current, temperature or cells invalidate
     * the comparable-load voltage cue. Two near-zero-current points are not proof of rest. */
    fun voltageEvidence(a:BatteryLogPoint?,b:BatteryLogPoint):CorrectionVoltageEvidence{
        if(a==null||b.at-a.at !in 1..2500L||listOf(a.voltage,b.voltage).any{!it.isFinite()||it<=0||it>150}||
            !a.current.isFinite()||!b.current.isFinite())return CorrectionVoltageEvidence.UNKNOWN
        val loadChanged=abs(b.current-a.current)>max(.5,max(abs(a.current),abs(b.current))*.1)
        if(loadChanged)return CorrectionVoltageEvidence.LOAD_CHANGE
        if(a.temp.knownBmsTemperature()==null||b.temp.knownBmsTemperature()==null)return CorrectionVoltageEvidence.UNKNOWN
        if(abs(b.temp.toLong()-a.temp.toLong())>2||abs(b.delta.toLong()-a.delta.toLong())>10)return CorrectionVoltageEvidence.UNKNOWN
        // Pack-dependent tolerance is descriptive, not an electrochemical model or alarm threshold.
        val stable=abs(b.voltage-a.voltage)<=max(.03,max(a.voltage,b.voltage)*.0005)
        if(!stable)return CorrectionVoltageEvidence.VOLTAGE_CHANGE
        return if(nearZero(a)&&nearZero(b))CorrectionVoltageEvidence.STABLE_NEAR_ZERO else CorrectionVoltageEvidence.STABLE_LOAD
    }
    fun evidence(a:BatteryLogPoint?,b:BatteryLogPoint):CorrectionEvidence{
        val actual=a?.let{integrated(it,b)}
        val counters=if(actual!=null)a?.let{counterNet(it,b)}else null
        return CorrectionEvidence(classify(a,b),voltageEvidence(a,b),actual,counters,
            if(a!=null&&actual!=null&&a.remaining.isFinite()&&b.remaining.isFinite())b.remaining-a.remaining-actual else null)
    }
    fun classify(before:BatteryLogPoint?,after:BatteryLogPoint):CorrectionClass{
        val a=before?:return CorrectionClass.UNKNOWN
        if(a.remaining.isNaN()||after.remaining.isNaN()||!a.remaining.isFinite()||!after.remaining.isFinite())return CorrectionClass.UNKNOWN
        val reset=listOf(a.cumIn to after.cumIn,a.cumOut to after.cumOut).any{(x,y)->x!=null&&y!=null&&x.isFinite()&&y.isFinite()&&y<x}
        if(reset)return CorrectionClass.COUNTER_RESET
        val actual=integrated(a,after)?:return CorrectionClass.UNKNOWN
        val delta=after.remaining-a.remaining
        val residual=delta-actual
        // SOC-only observations are not capacity estimates. Require a real adjacent sample.
        if(abs(after.soc-a.soc)>=2&&abs(delta)<=.1&&abs(residual)<=.1)return CorrectionClass.SOC_ONLY
        val net=counterNet(a,after)?:return CorrectionClass.UNKNOWN
        if(abs(net-actual)>max(.03,abs(actual)*.1))return CorrectionClass.UNKNOWN
        return when{
            abs(residual)>.2&&abs(delta)>.1->CorrectionClass.CAPACITY
            abs(residual)<=.2->CorrectionClass.CONSISTENT
            else->CorrectionClass.UNKNOWN
        }
    }
    fun residual(a:BatteryLogPoint?,b:BatteryLogPoint):Double?{
        val before=a?:return null
        if(classify(before,b)!=CorrectionClass.CAPACITY)return null
        return integrated(before,b)?.let{b.remaining-before.remaining-it}
    }
    fun canContinue(a:BatteryLogPoint,b:BatteryLogPoint,context:(BatteryLogPoint)->CorrectionContext):Boolean{
        if(b.at-a.at !in 1..45000L||context(a).key!=context(b).key||!monotonic(a,b))return false
        if(nearZero(a)&&nearZero(b))return sameCounter(a,b)
        // Only group non-idle observations in a known continuous session. Never infer missing charging from a jump.
        val state=context(a)
        return state.session!=null&&state.state in setOf(CorrectionState.RIDE,CorrectionState.RIDE_STOP,CorrectionState.CHARGE,CorrectionState.CHARGE_IDLE)
    }
}
/** Read-only session interval lookup; movement and charging source are never inferred solely from a current sign. */
internal class CorrectionContextIndex(rows:List<SessionRecord>){
    private val start=rows.distinctBy{it.id}.filter{it.end>=it.start}.sortedBy{it.start}
    private val prefix=start.runningFold(Long.MIN_VALUE){v,r->maxOf(v,r.end)}.drop(1)
    private val end=start.sortedBy{it.end}
    private fun <T> upper(list:List<T>,at:Long,key:(T)->Long):Int{
        var l=0;var r=list.size
        while(l<r){val m=(l+r)/2;if(key(list[m])<=at)l=m+1 else r=m}
        return l-1
    }
    fun context(p:BatteryLogPoint):CorrectionContext{
        val validSpeed=p.speed?.takeIf{it.isFinite()&&p.source.isNotBlank()}
        var i=upper(start,p.at){it.start}
        var match:SessionRecord?=null
        while(i>=0&&prefix[i]>=p.at){
            val s=start[i]
            if(p.at in s.start..s.end){
                if(match!=null)return CorrectionContext(CorrectionState.UNKNOWN)
                match=s
            }
            i--
        }
        if(match!=null){
            return when(match.kind){
                SessionKind.RIDE->CorrectionContext(if(validSpeed!=null&&validSpeed<=1.0)CorrectionState.RIDE_STOP else CorrectionState.RIDE,match)
                SessionKind.CHARGE->CorrectionContext(when{
                    validSpeed!=null&&validSpeed>=2->CorrectionState.UNKNOWN
                    CapacityCorrection.nearZero(p)->CorrectionState.CHARGE_IDLE
                    p.current<-.1&&p.power< -10->CorrectionState.CHARGE
                    else->CorrectionState.UNKNOWN
                },match)
            }
        }
        val prior=end.getOrNull(upper(end,p.at){it.end})
        if(prior!=null&&p.at-prior.end in 1..300000L&&CapacityCorrection.nearZero(p)&&(validSpeed==null||validSpeed<=1.0)){
            return CorrectionContext(if(prior.kind==SessionKind.RIDE)CorrectionState.AFTER_RIDE else CorrectionState.AFTER_CHARGE,prior)
        }
        return CorrectionContext(when{
            CapacityCorrection.nearZero(p)&&validSpeed!=null&&validSpeed<=1.0->CorrectionState.REST
            CapacityCorrection.nearZero(p)->CorrectionState.LOW_UNKNOWN
            p.current<-.1&&p.power< -10->CorrectionState.INPUT
            p.current>.2&&p.power>20->CorrectionState.OUTPUT
            else->CorrectionState.UNKNOWN
        })
    }
}
internal data class CorrectionSlice(val count:Int,val up:Double,val down:Double){val net get()=up-down}
internal data class CorrectionTotals(val groups:Int,val steps:Int,val up:Double,val down:Double,val unknown:Int,val socOnly:Int,val counterEvents:Int,val byState:Map<CorrectionState,CorrectionSlice>,val byDay:Map<java.time.LocalDate,CorrectionSlice>){
    val net get()=up-down
    companion object{
        fun from(rows:List<BatteryAnomaly>):CorrectionTotals{
            val jumps=rows.flatMap{it.selectedJumps}
            val measured=jumps.mapNotNull{j->j.correctionAh?.let{j to it}}
            fun slice(list:List<Pair<BatteryJump,Double>>)=CorrectionSlice(list.size,list.sumOf{it.second.coerceAtLeast(0.0)},list.sumOf{(-it.second).coerceAtLeast(0.0)})
            val total=slice(measured)
            return CorrectionTotals(rows.count{a->a.kind==BatteryAnomalyKind.CALIBRATION&&a.selectedJumps.isNotEmpty()},measured.size,total.up,total.down,
                jumps.count{it.classification==CorrectionClass.UNKNOWN},jumps.count{it.classification==CorrectionClass.SOC_ONLY},
                rows.count{it.kind==BatteryAnomalyKind.COUNTER}+jumps.count{it.classification==CorrectionClass.COUNTER_RESET},
                measured.groupBy{it.first.context.state}.mapValues{slice(it.value)},
                measured.groupBy{java.time.Instant.ofEpochMilli(it.first.after.at).atZone(java.time.ZoneId.systemDefault()).toLocalDate()}.mapValues{slice(it.value)})
        }
    }
}
