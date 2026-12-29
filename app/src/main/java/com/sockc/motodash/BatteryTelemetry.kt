package com.sockc.motodash

import kotlin.math.abs

/** Raw, time-stamped BMS readings. SOC changes are observations, not energy consumption. */
data class BatteryLogPoint(val at:Long,val voltage:Double,val current:Double,val power:Int,val soc:Int,
    val remaining:Double,val delta:Int,val temp:Int,val mos:Int,val cells:String,val event:String="",
    val speed:Double?=null,val source:String="",val cumIn:Double?=null,val cumOut:Double?=null,val ahChange:Double?=null,val integratedAh:Double?=null){
    companion object{
        fun from(at:Long,b:Battery,event:String="",speed:SpeedReading?=null)=BatteryLogPoint(at,b.voltage,b.current,b.power,b.soc,
            b.remaining,b.delta,b.temperatures.maxOrNull()?:b.mos,b.mos,b.cells.joinToString(","),event,speed?.kmh,speed?.source?.name.orEmpty(),b.counters.chargeAh,b.counters.dischargeAh)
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
    private data class GapBaseline(val pack:String,val at:Long,val elapsed:Long)
    private var pendingBaseline:GapBaseline?=null
    internal var recoveryClock:CounterGapClock?=null;private set
    fun reset(){reset(BatteryLogRecoveryReason.SAMPLE_UNAVAILABLE)}
    internal fun reset(reason:BatteryLogRecoveryReason){
        // Repeated missing-sample polling must not erase a known transport close.
        if(pack!=null||pendingRecovery!=BatteryLogRecoveryReason.TRANSPORT_CLOSED||reason==BatteryLogRecoveryReason.TRANSPORT_CLOSED)
            pendingRecovery=reason
        val currentPack=pack;val last=previous
        if(reason==BatteryLogRecoveryReason.PACK_CHANGED||reason==BatteryLogRecoveryReason.CLOCK_RESET)pendingBaseline=null
        else if(currentPack!=null&&last!=null)pendingBaseline=GapBaseline(currentPack,last.at,previousAt)
        pack=null;previous=null;previousAt=0;savedAt=0;recent.clear();eventUntil=0;alarms=null;chargeStop.reset()
    }
    /** The already observed physical reading, including its original timestamp and integral fields. */
    internal fun observedPoint(key:String,elapsed:Long):BatteryLogPoint?=previous?.takeIf{pack==key&&previousAt==elapsed}
    fun step(key:String,elapsed:Long,wall:Long,b:Battery,speed:SpeedReading?,riding:Boolean):List<BatteryLogPoint>{
        if(pack!=key||elapsed<previousAt||elapsed-previousAt>2500){
            val reason=when{
                pack==null->pendingRecovery
                pack!=key->BatteryLogRecoveryReason.PACK_CHANGED
                elapsed<previousAt->BatteryLogRecoveryReason.CLOCK_RESET
                else->BatteryLogRecoveryReason.SAMPLE_GAP
            }
            reset(reason);pack=key
        }
        if(previous!=null&&elapsed<=previousAt)return emptyList()
        val old=previous
        if(old==null){
            recoveryReason=pendingRecovery
            recoveryClock=pendingBaseline?.takeIf{it.pack==key&&elapsed>it.elapsed}
                ?.let{CounterGapClock(it.at,elapsed-it.elapsed)}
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
        if(prior!=null)(prior-currentAlarms).forEach{out+=p.copy(event="BMS 恢复 "+it)}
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

