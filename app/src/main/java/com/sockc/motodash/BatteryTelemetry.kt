package com.sockc.motodash

import kotlin.math.abs

/** Raw, time-stamped BMS readings. SOC changes are observations, not energy consumption. */
data class BatteryLogPoint(val at:Long,val voltage:Double,val current:Double,val power:Int,val soc:Int,
    val remaining:Double,val delta:Int,val temp:Int,val mos:Int,val cells:String,val event:String="",
    val speed:Double?=null,val source:String="",val cumIn:Double?=null,val cumOut:Double?=null,val ahChange:Double?=null,val integratedAh:Double?=null){
    companion object{
        fun from(at:Long,b:Battery,event:String="",speed:SpeedReading?=null)=BatteryLogPoint(at,b.voltage,b.current,b.power,b.soc,
            b.remaining,b.delta,(if(b.family==BmsFamily.ANT)b.temperatures.maxOrNull()?:b.mos else b.maxTemperature?:BMS_UNKNOWN_TEMPERATURE),b.mos,b.cells.joinToString(","),event,speed?.kmh,speed?.source?.name.orEmpty(),b.counters.chargeAh,b.counters.dischargeAh)
    }
}
class BatteryLogSampler{
    private var pack:String?=null
    private var previous:BatteryLogPoint?=null
    private var previousAt=0L
    private var savedAt=0L
    private val recent=ArrayDeque<BatteryLogPoint>()
    private var eventUntil=0L
    private var alarms:Set<String>?=null
    private val chargeStop=ChargeStopObservation()
    private var pendingRecovery=BatteryLogRecoveryReason.INITIAL
    internal var recoveryReason=BatteryLogRecoveryReason.INITIAL;private set
    private var pendingBaseline:CounterGapBaseline?=null
    internal var recoveryBaseline:CounterGapBaseline?=null;private set
    internal var recoveryClock:CounterGapClock?=null;private set
    fun reset(){reset(BatteryLogRecoveryReason.SAMPLE_UNAVAILABLE)}
    internal fun reset(reason:BatteryLogRecoveryReason,latest:CounterGapBaseline?=null):CounterGapBaseline?{
        // The BLE receive path can have a newer real sample than the periodic history tick.
        // Select the exact latest same-pack acquisition, never reconstruct its wall clock.
        val oldPending=pendingBaseline
        val currentPack=pack;val last=previous
        val prior=if(currentPack!=null&&last!=null)CounterGapBaseline(currentPack,last,previousAt) else oldPending
        val boundaryReasons=setOf(BatteryLogRecoveryReason.PACK_CHANGED,BatteryLogRecoveryReason.CLOCK_RESET)
        var effective=reason
        val candidate=when{
            reason in boundaryReasons||currentPack==null&&pendingRecovery in boundaryReasons->null
            prior==null->latest
            latest==null->prior
            prior.pack!=latest.pack->{effective=BatteryLogRecoveryReason.PACK_CHANGED;null}
            latest.elapsed<prior.elapsed->prior // receive cache was older than the sampler
            latest.elapsed==prior.elapsed->{
                val merged=PhysicalSample.merge(prior.point,latest.point)
                if(merged==null){effective=BatteryLogRecoveryReason.CLOCK_RESET;null}else prior.copy(point=merged)
            }
            latest.point.at<=prior.point.at||
                abs((latest.point.at-prior.point.at).toDouble()-(latest.elapsed-prior.elapsed).toDouble())>2000->{
                effective=BatteryLogRecoveryReason.CLOCK_RESET;null
            }
            else->latest
        }
        // Repeated missing-sample polling must not erase a known transport close or clock boundary.
        if(currentPack!=null||effective in boundaryReasons||
            effective==BatteryLogRecoveryReason.TRANSPORT_CLOSED&&pendingRecovery !in boundaryReasons||
            pendingRecovery==BatteryLogRecoveryReason.INITIAL)pendingRecovery=effective
        pendingBaseline=candidate
        pack=null;previous=null;previousAt=0;savedAt=0;recent.clear();eventUntil=0;alarms=null;chargeStop.reset()
        return candidate?.takeUnless{it==oldPending}
    }
    /** The already observed physical reading, including its original timestamp and integral fields. */
    internal fun observedPoint(key:String,elapsed:Long):BatteryLogPoint?=previous?.takeIf{pack==key&&previousAt==elapsed}
    fun step(key:String,elapsed:Long,wall:Long,b:Battery,speed:SpeedReading?,riding:Boolean):List<BatteryLogPoint>{
        // Same monotonic acquisition timestamp is a stale/repeated observation, never a new physical sample.
        if(pack==key&&previous!=null&&elapsed==previousAt)return emptyList()
        val baseline=pendingBaseline
        val wallJump=previous?.let{abs((wall-it.at).toDouble()-(elapsed-previousAt).toDouble())>2000.0||wall<=it.at}==true
        val pendingClockJump=baseline?.takeIf{it.pack==key}?.let{
            elapsed<=it.elapsed||wall<=it.point.at||abs((wall-it.point.at).toDouble()-(elapsed-it.elapsed).toDouble())>2000.0
        }==true
        if(pack!=key||elapsed<previousAt||elapsed-previousAt>2500||wallJump||pendingClockJump){
            val reason=when{
                pack!=null&&pack!=key||baseline!=null&&baseline.pack!=key->BatteryLogRecoveryReason.PACK_CHANGED
                elapsed<previousAt&&pack==key||wallJump||pendingClockJump->BatteryLogRecoveryReason.CLOCK_RESET
                pack==null->pendingRecovery
                else->BatteryLogRecoveryReason.SAMPLE_GAP
            }
            reset(reason);pack=key
        }
        if(previous!=null&&elapsed<=previousAt)return emptyList()
        val old=previous
        if(old==null){
            recoveryReason=pendingRecovery
            recoveryBaseline=pendingBaseline?.takeIf{it.pack==key&&elapsed>it.elapsed&&wall>it.point.at}
            recoveryClock=recoveryBaseline?.let{CounterGapClock(it.point.at,elapsed-it.elapsed)}
            pendingBaseline=null;pendingRecovery=BatteryLogRecoveryReason.INITIAL
        }
        val dt=(elapsed-previousAt)/3600000.0
        val p=BatteryLogPoint.from(wall,b,speed=speed).copy(ahChange=old?.let{b.remaining-it.remaining},
            integratedAh=old?.let{-(b.current+it.current)/2*dt})
        val event=if(old==null)"连接/恢复" else if(abs(p.soc-old.soc)>=2&&abs(p.remaining-old.remaining)>0.1&&
            abs(p.remaining-old.remaining)>abs((p.current+old.current)/2*dt)+0.2)"SOC/Ah 跳变"
        else if(abs(p.soc-old.soc)>=2)"SOC 跳变"
        else if(p.ahChange!=null&&p.integratedAh!=null&&abs(p.ahChange-p.integratedAh)>0.2&&abs(p.ahChange)>0.1)"Ah 异常" else ""
        previous=p;previousAt=elapsed
        while(recent.isNotEmpty()&&wall-recent.first().at>60000)recent.removeFirst()
        val out=mutableListOf<BatteryLogPoint>()
        if(chargeStop.step(elapsed,b.current,b.power,b.soc,riding||speed?.kmh?.let{it>=2}==true))out+=p.copy(event="BMS 充入停止观察（低SOC，原因未知）")
        val currentAlarms=UnifiedBatteryStatus.reported(b)
        val prior=alarms
        (currentAlarms-(prior?:emptySet())).forEach{out+=p.copy(event="BMS "+(if(prior==null)"首次观察 " else "触发 ")+it)}
        if(prior!=null&&b.protectionKnown)(prior-currentAlarms).forEach{out+=p.copy(event="BMS 恢复 "+it)}
        alarms=currentAlarms
        if(event.startsWith("SOC")||event.startsWith("Ah")){
            out+=recent.map{it.copy(event="跳变前")}
            eventUntil=elapsed+60000
        }
        val period=if(riding||speed?.kmh?.let{it>=2}==true||b.power>=100)1000L else if(b.current< -1&&b.power< -100)5000L else 30000L
        if(event.isNotEmpty()||elapsed<=eventUntil||elapsed-savedAt>=period){
            out+=p.copy(event=event.ifEmpty{if(elapsed<=eventUntil)"跳变后" else ""});savedAt=elapsed
        }
        recent.addLast(p);while(recent.size>120)recent.removeFirst()
        return out
    }
}

