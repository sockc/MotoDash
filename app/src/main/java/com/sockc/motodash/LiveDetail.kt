package com.sockc.motodash

/** Memory-only recent samples; no replacement for persisted BMS history. */
data class LiveDetailPoint(val at:Long,val wall:Long,val speed:Double?,val power:Double?,val voltage:Double?,val current:Double?,
    val soc:Double?,val remaining:Double?,val delta:Double?,val temp:Double?,val mos:Double?)
enum class LiveMetric(val label:String,val unit:String,val digits:Int){
    SPEED("时速","km/h",1),POWER("功率","kW",2),VOLTAGE("总电压","V",2),CURRENT("电流","A",2),
    SOC("SOC","%",0),REMAINING("剩余容量","Ah",2),DELTA("压差","mV",0),TEMPERATURE("最高温度","°C",0),MOS("MOS温度","°C",0);
    fun value(p:LiveDetailPoint):Double?=when(this){SPEED->p.speed;POWER->p.power;VOLTAGE->p.voltage;CURRENT->p.current;SOC->p.soc;REMAINING->p.remaining;DELTA->p.delta;TEMPERATURE->p.temp;MOS->p.mos}
}
object LiveDetail{
    const val WINDOW_MS=15*60*1000L
    fun append(old:List<LiveDetailPoint>,p:LiveDetailPoint):List<LiveDetailPoint>{
        val base=old.takeIf{it.lastOrNull()?.let{q->p.at>q.at&&p.wall>q.wall&&kotlin.math.abs((p.wall-q.wall)-(p.at-q.at))<=2000}!=false}.orEmpty()
        return (base.filter{it.at>=p.at-WINDOW_MS}+p).takeLast(1000)
    }
}
