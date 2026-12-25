package com.sockc.motodash

import kotlin.math.abs

/** Raw, time-stamped BMS readings. SOC changes are observations, not energy consumption. */
data class BatteryLogPoint(val at:Long,val voltage:Double,val current:Double,val power:Int,val soc:Int,
    val remaining:Double,val delta:Int,val temp:Int,val mos:Int,val cells:String,val event:String="",
    val speed:Double?=null,val source:String=""){
    companion object{
        fun from(at:Long,b:Battery,event:String="",speed:SpeedReading?=null)=BatteryLogPoint(at,b.voltage,b.current,b.power,b.soc,
            b.remaining,b.delta,b.temperatures.maxOrNull()?:b.mos,b.mos,b.cells.joinToString(","),event,speed?.kmh,speed?.source?.name.orEmpty())
    }
}
class BatteryLogSampler{
    private var pack:String?=null
    private var previous:BatteryLogPoint?=null
    private var previousAt=0L
    private var savedAt=0L
    private val recent=ArrayDeque<BatteryLogPoint>()
    private var eventUntil=0L
    fun reset(){pack=null;previous=null;previousAt=0;savedAt=0;recent.clear();eventUntil=0}
    fun step(key:String,elapsed:Long,wall:Long,b:Battery,speed:SpeedReading?,riding:Boolean):List<BatteryLogPoint>{
        if(pack!=key||elapsed<previousAt||elapsed-previousAt>5000){reset();pack=key}
        if(previous!=null&&elapsed<=previousAt)return emptyList()
        val p=BatteryLogPoint.from(wall,b,speed=speed)
        val old=previous
        val dt=(elapsed-previousAt)/3600000.0
        val event=if(old==null)"连接/恢复" else if(abs(p.soc-old.soc)>=2&&abs(p.remaining-old.remaining)>0.1&&
            abs(p.remaining-old.remaining)>abs((p.current+old.current)/2*dt)+0.2)"SOC/Ah 跳变"
        else if(abs(p.soc-old.soc)>=2)"SOC 跳变" else ""
        previous=p;previousAt=elapsed
        while(recent.isNotEmpty()&&wall-recent.first().at>60000)recent.removeFirst()
        val out=mutableListOf<BatteryLogPoint>()
        if(event.startsWith("SOC")){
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
