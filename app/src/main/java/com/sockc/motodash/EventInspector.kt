package com.sockc.motodash

/** The original event identity and exact wall-clock timestamp are never replaced with a nearby sample. */
internal data class EventFocus(val at:Long,val label:String,val id:String,val metric:BatteryHistoryMetric,val comparison:BatteryHistoryMetric){
    fun window(minutes:Int):HistoryWindow {
        val span=minutes.coerceIn(1,30)*60000L
        return HistoryWindow((at-span).coerceAtLeast(0),at+span)
    }
    companion object{
        fun of(pack:String,at:Long,event:String,label:String=event):EventFocus{
            val pair=when{
                event.startsWith("SOC")||event.startsWith("Ah")||event.contains("低电量")||event=="SOC"->BatteryHistoryMetric.REMAIN to BatteryHistoryMetric.SOC
                event.contains("压差")||event=="DELTA"->BatteryHistoryMetric.DELTA to BatteryHistoryMetric.MIN
                event.contains("温度")||event.contains("高温")||event.contains("低温")||event=="TEMP"->BatteryHistoryMetric.TEMP to BatteryHistoryMetric.MOS
                event.contains("过流")||event.contains("电流")||event.contains("充入停止")->BatteryHistoryMetric.CURRENT to BatteryHistoryMetric.POWER
                event.contains("计数")->BatteryHistoryMetric.IN to BatteryHistoryMetric.OUT
                event.contains("单体")->BatteryHistoryMetric.MIN to BatteryHistoryMetric.MAX
                else->BatteryHistoryMetric.VOLTAGE to BatteryHistoryMetric.CURRENT
            }
            return EventFocus(at,label,SharedEvidence.eventId(pack,at,event),pair.first,pair.second)
        }
    }
}
internal data class EventEvidence(val before:BatteryLogPoint?,val exact:BatteryLogPoint?,val after:BatteryLogPoint?,val adjacent:Boolean,
    /** Counter endpoints across an explicit reconnect; never a continuous current integral. */
    val counterGap:CounterReconciliation.Delta?=null){
    val counterIn:Double? get()=if(adjacent)counter(before?.cumIn,exact?.cumIn) else null
    val counterOut:Double? get()=if(adjacent)counter(before?.cumOut,exact?.cumOut) else null
    private fun counter(a:Double?,b:Double?)=if(a!=null&&b!=null&&a.isFinite()&&b.isFinite()&&b>=a)b-a else null
}
internal class EventEvidenceBuilder(private val at:Long){
    private var before:BatteryLogPoint?=null
    private var exact:BatteryLogPoint?=null
    private var after:BatteryLogPoint?=null
    private var adjacent=false
    private var gap:CounterReconciliation.Delta?=null
    fun accept(sample:CanonicalLogSample){
        val p=sample.point
        when{
            p.at<at->before=p
            p.at==at->{
                exact=p;adjacent=!sample.breakBefore&&before?.let{at-it.at in 1..2500L}==true
                gap=if(!sample.counterBreak&&p.event=="连接/恢复")before?.let{a->
                    CounterReconciliation.between(a.at,p.at,a.cumIn,a.cumOut,p.cumIn,p.cumOut)
                }else null
            }
            after==null->after=p
        }
    }
    fun result()=EventEvidence(before,exact,after,adjacent,gap)
}
