package com.sockc.motodash

import kotlin.math.abs
import java.util.Locale

/** Why the sampler has no monotonic baseline. A sparse sample is NOT proof of a GATT loss. */
enum class BatteryLogRecoveryReason(val label:String){
    INITIAL("初始基准"),SAMPLE_GAP("采样间隔"),TRANSPORT_CLOSED("蓝牙连接已关闭"),
    SAMPLE_UNAVAILABLE("无新鲜读数"),PACK_CHANGED("采集对象切换"),CLOCK_RESET("采样时钟重建")
}

/** Immutable context from the charge tracker on both sides of the current sample.
 * A monitor session is not, by itself, proof that charge came from an external charger. */
internal data class CounterGapCharge(
    val pack:String,val sessionId:String,val start:Long,val beforeAt:Long,val afterAt:Long,
    val beforeChargeSeconds:Long?,val afterChargeSeconds:Long?
){
    fun contains(pack:String,a:Long,b:Long)=this.pack==pack&&a>=start&&a<b&&beforeAt<afterAt&&
        a<=beforeAt+2500L&&abs((b-afterAt).toDouble())<=1000.0
    companion object{
        fun from(before:SessionRecord?,after:SessionRecord?):CounterGapCharge?{
            if(before==null||after==null||before.id!=after.id||before.pack!=after.pack||
                before.kind!=SessionKind.CHARGE||after.kind!=SessionKind.CHARGE||!after.qualified||
                before.evidence?.chargeProof?.phase!=ChargePhase.CHARGING||
                after.evidence?.chargeProof?.phase!=ChargePhase.CHARGING||after.end<=before.end)return null
            return CounterGapCharge(after.pack,after.id,after.start,before.end,after.end,
                before.evidence?.lastChargeSeconds,after.evidence?.lastChargeSeconds)
        }
    }
}
internal data class CounterGapClock(val priorWall:Long,val observedMillis:Long)
/** Last actual acquisition before the gap; not merely the last periodically archived row.
 * In-process monotonic time does not survive a process/clock reset. */
internal data class CounterGapBaseline(val pack:String,val point:BatteryLogPoint,val elapsed:Long){
    fun archivePoint()=point.copy(event=CounterGapClassifier.BASELINE_EVENT+" · 单调采样 "+elapsed+" ms")
}
internal data class CounterGapContext(
    val reason:BatteryLogRecoveryReason=BatteryLogRecoveryReason.INITIAL,
    val charge:CounterGapCharge?=null,
    val clock:CounterGapClock?=null,
    val baseline:CounterGapBaseline?=null,
    val requirePhysicalClock:Boolean=false,
    val counterLedgerOwnsNotice:Boolean=false
)
internal enum class CounterGapKind{NORMAL,UNKNOWN,RESET,IMPLAUSIBLE}
internal data class CounterGapDecision(val kind:CounterGapKind,val point:BatteryLogPoint,val chargeSessionId:String?=null)

/** Classifies an ARCHIVAL counter observation; no write into energy accounting.
 * Recovered charge is already coordinated by PersistentChargeTracker for unintegrated
 * intervals. These raw deltas may overlap its measured/recovered evidence: never add
 * the event's quantity (or endpoint-current approximation) to actual charge again. */
internal object CounterGapClassifier{
    const val NORMAL_PREFIX="正常计数补偿"
    const val UNKNOWN_PREFIX="BMS 离线计数差"
    const val WARNING_PREFIX="BMS 计数变化异常"
    const val RESET_PREFIX="BMS 累计计数器重置"
    const val BASELINE_EVENT="计数补偿前"
    const val UNCERTAIN_CLOCK="采集或时钟基准变化"
    const val CLOCK_BREAK_EVENT="采样基准变化 · 不跨段核算"
    private const val QUANTUM=.001000001
    private const val MAX_SHORT_MS=120000L
    /** Exact timestamp buckets can contain several event labels; merge only identical
     * physical evidence and do not choose a contradictory duplicate. */
    fun endpoint(bucket:List<BatteryLogPoint>):BatteryLogPoint?{
        var result:BatteryLogPoint?=null
        for(p in bucket){
            if(PhysicalSample.legacyReferenceOnly(p))continue
            if(PhysicalSample.conflict(p))return null
            result=if(result==null)p else PhysicalSample.merge(result,p)?:return null
        }
        return result
    }
    // Runtime requires exact raw endpoint+monotonic evidence. Archive-only replay
    // remains available for diagnostics but cannot establish normal compensation.
    fun physicalBaseline(pack:String,current:BatteryLogPoint,context:CounterGapContext):BatteryLogPoint?{
        val a=context.baseline?.takeIf{it.pack==pack&&it.elapsed>=0}?.point?:return null
        val clock=context.clock?:return null
        if(context.reason in setOf(BatteryLogRecoveryReason.PACK_CHANGED,BatteryLogRecoveryReason.CLOCK_RESET)||
            clock.priorWall!=a.at||clock.observedMillis<=0||current.at<=a.at||
            abs((current.at-a.at).toDouble()-clock.observedMillis.toDouble())>2000)return null
        return a
    }
    fun clockBreak(event:String)=event==CLOCK_BREAK_EVENT||event.startsWith(UNKNOWN_PREFIX)&&event.contains(UNCERTAIN_CLOCK)
    private fun valid(v:Double?)=v!=null&&v.isFinite()&&v>=0.0
    private fun validEndpoint(p:BatteryLogPoint)=p.current.isFinite()&&abs(p.current)<=3276.8&&
        p.voltage.isFinite()&&p.voltage>0&&p.voltage<=150
    private fun moving(p:BatteryLogPoint)=p.speed?.let{it.isFinite()&&it>=2}==true
    private fun inbound(p:BatteryLogPoint)=p.current< -1.0&&p.power< -100
    private fun outbound(p:BatteryLogPoint)=p.current>1.0&&p.power>100
    private fun matches(actual:Double,expected:Double)=expected.isFinite()&&expected>0&&abs(actual-expected)<=maxOf(.005,expected*.2)
    fun classify(pack:String,prior:BatteryLogPoint?,current:BatteryLogPoint,context:CounterGapContext):CounterGapDecision?{
        val a=prior?:return null
        val b=current
        if(a.at<=0||b.at<=a.at||listOf(a.cumIn,a.cumOut,b.cumIn,b.cumOut).any{!valid(it)})return null
        val input=b.cumIn!!-a.cumIn!!;val output=b.cumOut!!-a.cumOut!!
        if(input in 0.0..QUANTUM&&output in 0.0..QUANTUM)return null
        val elapsed=b.at-a.at
        val compatibleClock=context.clock?.takeIf{it.priorWall==a.at&&it.observedMillis>0&&
            abs(it.observedMillis.toDouble()-elapsed.toDouble())<=2000}
        // Monotonic interval is authoritative when paired with both physical endpoints.
        val interval=compatibleClock?.observedMillis?:elapsed
        val suffix=" · %.1f s · %s".format(Locale.ROOT,interval/1000.0,context.reason.label)+
            (compatibleClock?.let{" · 单调间隔 "+it.observedMillis+" ms"+(context.baseline?.let{a0->" · 基准 "+a0.elapsed+" ms"}?:"")}?:" · 仅归档时间")
        val deltaText="充入 %+.3f Ah / 放出 %.3f Ah".format(Locale.ROOT,input,output)
        fun decision(kind:CounterGapKind,prefix:String,detail:String,id:String?=null)=
            CounterGapDecision(kind,b.copy(event="$prefix · $deltaText（$detail）$suffix"),id)
        // An archived wall-clock interval alone cannot prove an impossible current:
        // wall time may have changed during a disconnect, restart or device switch.
        val clock=context.clock?.takeIf{it.priorWall==a.at&&it.observedMillis>0}
        if(context.reason in setOf(BatteryLogRecoveryReason.PACK_CHANGED,BatteryLogRecoveryReason.CLOCK_RESET)||
            clock?.let{abs(it.observedMillis.toDouble()-elapsed.toDouble())>2000}==true||
            (context.requirePhysicalClock&&physicalBaseline(pack,b,context)?.let{PhysicalSample.merge(it,a)}==null))
            return decision(CounterGapKind.UNKNOWN,UNKNOWN_PREFIX,"$UNCERTAIN_CLOCK，来源待核对")
        if(input<0||output<0)return CounterGapDecision(CounterGapKind.RESET,b.copy(event="$RESET_PREFIX/回退"))
        if(CounterReconciliation.between(0L,interval,a.cumIn,a.cumOut,b.cumIn,b.cumOut)==null){
            return if(clock!=null&&input+output>clock.observedMillis/3600000.0*3276.8+.1)
                decision(CounterGapKind.IMPLAUSIBLE,WARNING_PREFIX,"经单调时钟核验，超出协议计数合理范围")
            else decision(CounterGapKind.UNKNOWN,UNKNOWN_PREFIX,"时间或计数边界待核对")
        }
        if(!validEndpoint(a)||!validEndpoint(b))return decision(CounterGapKind.UNKNOWN,UNKNOWN_PREFIX,"来源未知，待核对")
        // The rough current/time comparison is a consistency cue only. Intermediate
        // sample continuity and external charger identity are not inferred from endpoints.
        val charge=context.charge?.takeIf{it.contains(pack,a.at,b.at)}
        val seconds=interval/1000.0
        val observedChargeSeconds=charge?.takeIf{it.beforeAt==a.at}?.let{c->
            val lo=c.beforeChargeSeconds;val hi=c.afterChargeSeconds
            if(lo!=null&&hi!=null&&lo>=0&&hi>=lo&&(hi-lo).toDouble()<=seconds+5.0)(hi-lo).toDouble()else null
        }
        val comparisonSeconds=if(interval<=MAX_SHORT_MS)seconds else observedChargeSeconds?.takeIf{it>0}
        val sameCharging=charge!=null&&!moving(a)&&!moving(b)&&inbound(a)&&inbound(b)&&output<=QUANTUM&&
            comparisonSeconds!=null&&matches(input,-(a.current+b.current)*comparisonSeconds/7200.0)
        if(sameCharging)return decision(CounterGapKind.NORMAL,NORMAL_PREFIX,"会话内充入方向一致，外部来源未独立确认",charge!!.sessionId)
        if(interval<=MAX_SHORT_MS){
            val consistentIn=inbound(a)&&inbound(b)&&output<=QUANTUM&&matches(input,-(a.current+b.current)*seconds/7200.0)
            val consistentOut=outbound(a)&&outbound(b)&&input<=QUANTUM&&matches(output,(a.current+b.current)*seconds/7200.0)
            if(consistentIn&&moving(a)&&moving(b))return decision(CounterGapKind.NORMAL,NORMAL_PREFIX,"行驶中回充方向一致，来源推定")
            if(consistentOut)return decision(CounterGapKind.NORMAL,NORMAL_PREFIX,"放电方向一致，区间推定")
            if(consistentIn&&!moving(a)&&!moving(b))return decision(CounterGapKind.NORMAL,NORMAL_PREFIX,"充入方向一致，来源未确认")
        }
        // A gap, two quiet endpoints or a plausible nonzero delta alone does not prove
        // an anomalous idle drain, charging, or regeneration. Preserve unknown evidence.
        return decision(CounterGapKind.UNKNOWN,UNKNOWN_PREFIX,"来源未知，待核对")
    }
}
