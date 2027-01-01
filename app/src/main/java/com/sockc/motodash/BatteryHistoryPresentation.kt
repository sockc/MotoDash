package com.sockc.motodash

import java.time.LocalDate
import java.time.ZoneId

data class HistoryWindow(val from:Long,val to:Long){
    init{require(from<=to)}
    companion object{
        fun dates(start:String,end:String,zone:ZoneId=ZoneId.systemDefault()):HistoryWindow?=runCatching{
            HistoryWindow(LocalDate.parse(start).atStartOfDay(zone).toInstant().toEpochMilli(),
                LocalDate.parse(end).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()-1)
        }.getOrNull()
    }
}
enum class BatteryHistoryMetric(val label:String,val unit:String,val digits:Int){
    VOLTAGE("总电压","V",2),CURRENT("电流","A",2),POWER("功率","W",0),SOC("SOC","%",0),
    REMAIN("剩余容量","Ah",3),DELTA("压差","mV",0),TEMP("温度","°C",0),MOS("MOS温度","°C",0),
    SPEED("时速","km/h",1),MIN("最低单体","V",3),MAX("最高单体","V",3),
    IN("累计充入","Ah",3),OUT("累计放出","Ah",3),DEVIATION("容量偏差","Ah",3);
    fun value(p:BatteryLogPoint):Double?=(when(this){
        VOLTAGE->p.voltage;CURRENT->p.current;POWER->p.power.toDouble();SOC->p.soc.toDouble()
        REMAIN->p.remaining;DELTA->p.delta.toDouble();TEMP->p.temp.knownBmsTemperature()?.toDouble();MOS->p.mos.knownBmsTemperature()?.toDouble();SPEED->p.speed
        MIN,MAX->p.cells.split(",").mapNotNull{it.toIntOrNull()?.takeIf{n->n in 500..5000}}.let{if(this==MIN)it.minOrNull() else it.maxOrNull()}?.div(1000.0)
        IN->p.cumIn;OUT->p.cumOut;DEVIATION->p.ahChange?.let{a->p.integratedAh?.let{a-it}}
    })?.takeIf{it.isFinite()}
}
data class HistoryDot(val at:Long,val value:Double,val breakBefore:Boolean=false)
data class HistoryTrace(val dots:List<HistoryDot>,val samples:Int,val gaps:Int)
data class BatteryTraceResult(val traces:List<HistoryTrace>,val sampleCount:Int)
/** Fixed-size time buckets retain actual extrema and points; no synthesized samples.
 * Mark gaps on the next retained sample, even when intermediate rows are thinned. */
class BatteryTraceBuilder(private val window:HistoryWindow,private val metrics:List<BatteryHistoryMetric>,buckets:Int=500){
    private val width=((window.to-window.from)/buckets.coerceAtLeast(1)+1).coerceAtLeast(1)
    private class State{
        var first:HistoryDot?=null;var last:HistoryDot?=null;var min:HistoryDot?=null;var max:HistoryDot?=null
        var previousAt:Long?=null;var bucket:Long?=null;var count=0;var gaps=0;var missing=false;var gapAt:Long?=null
        val out=mutableListOf<HistoryDot>()
        fun flush(){listOfNotNull(first,min,max,last).distinctBy{it.at}.sortedBy{it.at}.forEach{dot->out+=if(gapAt?.let{dot.at>=it}==true)dot.copy(breakBefore=true) else dot};first=null;last=null;min=null;max=null;bucket=null;gapAt=null}
    }
    private val states=metrics.map{State()}
    private var lastAt:Long?=null
    private var samples=0
    fun accept(p:BatteryLogPoint,breakBefore:Boolean=false){
        if(p.at !in window.from..window.to)return
        // Event rows may repeat the exact physical sample.
        if(lastAt==p.at)return
        val previous=lastAt;lastAt=p.at;samples++
        states.forEachIndexed{i,s->
            val value=metrics[i].value(p)
            if(value==null){s.missing=true;return@forEachIndexed}
            val gap=s.previousAt?.let{breakBefore||p.at-it>45000L||s.missing||p.event=="连接/恢复"}==true||previous?.let{p.at-it>45000L}==true
            val bucket=(p.at-window.from)/width
            if(s.bucket!=bucket)s.flush()
            if(gap){s.gaps++;if(s.gapAt==null)s.gapAt=p.at}
            val dot=HistoryDot(p.at,value,gap)
            s.bucket=bucket;s.count++;s.previousAt=p.at;s.missing=false
            if(s.first==null)s.first=dot
            s.last=dot
            if(s.min==null||value<s.min!!.value)s.min=dot
            if(s.max==null||value>s.max!!.value)s.max=dot
        }
    }
    fun result():BatteryTraceResult{
        states.forEach{it.flush()}
        return BatteryTraceResult(states.map{HistoryTrace(it.out.toList(),it.count,it.gaps)},samples)
    }
}
object BatteryHistoryEvents{
    fun type(event:String)=when{
        event.startsWith("BMS ")&&event.contains("保护·")->"保护"
        event.startsWith("BMS ")&&event.contains("告警·")->"BMS告警"
        event.startsWith("SOC")||event.startsWith("Ah")||event.startsWith("跳变")->"SOC/Ah"
        event.startsWith("BMS 离线")||event.startsWith("BMS 累计")->"离线计数"
        event=="连接/恢复"->"连接"
        else->"其他"
    }
    fun confirmed(event:String)=event.startsWith("BMS 触发 ")
    /** Group only first observations, never turn a reconnect into a new trigger. */
    fun groups(rows:List<BatteryLogPoint>):List<List<BatteryLogPoint>>{
        val first=rows.filter{it.event.startsWith("BMS 首次观察 ")}.groupBy{it.event}.values
        val rest=rows.filterNot{it.event.startsWith("BMS 首次观察 ")}.map{listOf(it)}
        return (first+rest).map{it.sortedByDescending{p->p.at}}.sortedByDescending{it.first().at}
    }
}
fun csvCell(value:Any?):String="\""+(value?.toString()?:"").replace("\"","\"\"")+"\""
